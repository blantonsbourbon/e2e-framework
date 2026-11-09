package dev.e2e.web;

import com.microsoft.playwright.*;
import dev.e2e.core.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Case-owned native Playwright session. All native handles, locators, callbacks, diagnostics and
 * cleanup must stay on the creating worker thread. Never retain them in cross-case objects.
 */
public final class WebSession implements CaseLifecycle {
    private final CaseScope scope;
    private final Privacy privacy;
    private Playwright playwright;
    private com.microsoft.playwright.Browser browser;
    private BrowserContext context;
    private Page page;
    private Path artifactDirectory;
    private Path tracePath;
    private Path videoRecordingDirectory;
    private boolean tracing;
    private boolean publishVideo;
    private final List<Video> videos = new ArrayList<>();
    private final List<Path> videoPaths = new ArrayList<>();
    private final List<String> consoleMessages = new ArrayList<>();
    private final List<String> pageErrors = new ArrayList<>();

    private WebSession(CaseScope scope) { this.scope = scope; this.privacy = Privacy.from(scope.config()); }

    /** Explicit factory alternative to the automatically discovered {@link WebSessionProvider}. */
    public static WebSession open(CaseScope scope) {
        Objects.requireNonNull(scope).checkActive();
        var session = new WebSession(scope);
        scope.registerLifecycle(session); // Partial startup must participate in diagnostics.
        session.initialize();
        return session;
    }
    private void initialize() {
        var settings = new WebConfiguration(scope);
        settings.preflight();
        recordSdkVersion(scope);
        var driverBudget = scope.caseBudget().nested(scope.config().get(ConfigKeys.DRIVER_TIMEOUT));
        try {
            // Browser provisioning is an explicit build/node preparation step, never test startup.
            playwright = Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
            register("web.playwright", playwright::close);
            scope.checkActive();
            BrowserType type = switch (settings.engine) {
                case CHROMIUM -> playwright.chromium();
                case FIREFOX -> playwright.firefox();
                case WEBKIT -> playwright.webkit();
            };
            settings.launch.setTimeout(millis(driverBudget, "browser launch"));
            browser = type.launch(settings.launch);
            register("web.browser", browser::close);
            scope.recordRuntimeFact("browser.version", browser.version());
            scope.checkActive();
            if (settings.storageState != null) settings.context.setStorageState(Files.readString(settings.storageState));
            boolean traceEnabled = !privacy.sensitive() && scope.config().get(ConfigKeys.WEB_TRACE) && captureEnabled() && scope.config().get(ConfigKeys.EVIDENCE_LOGS);
            boolean videoEnabled = !privacy.sensitive() && scope.config().get(ConfigKeys.WEB_VIDEO) && captureEnabled() && scope.config().get(ConfigKeys.EVIDENCE_SCREENSHOTS);
            if (traceEnabled || videoEnabled) {
                artifactDirectory = scope.config().get(ConfigKeys.RESULTS_DIRECTORY).resolve("web-artifacts").resolve(scope.executionId().toString());
                Files.createDirectories(artifactDirectory);
            }
            if (videoEnabled) {
                // Until outcome policy is known, raw recordings stay outside archived results.
                videoRecordingDirectory = Files.createTempDirectory("e2e-web-video-" + scope.executionId() + "-");
                settings.context.setRecordVideoDir(videoRecordingDirectory);
            }
            context = browser.newContext(settings.context);
            register("web.context", context::close);
            scope.checkActive();
            updateTimeout();
            if (captureEnabled() && scope.config().get(ConfigKeys.EVIDENCE_LOGS)) {
                // Context events also cover a popup's first scripts, before its Page event is delivered.
                context.onConsoleMessage(message -> record(consoleMessages, source(message.page()) + message.type() + ": " + message.text()));
                context.onWebError(error -> record(pageErrors, source(error.page()) + error.error()));
            }
            if (traceEnabled) {
                context.tracing().start(new Tracing.StartOptions().setScreenshots(scope.config().get(ConfigKeys.EVIDENCE_SCREENSHOTS))
                    .setSnapshots(scope.config().get(ConfigKeys.EVIDENCE_SNAPSHOTS)).setSources(false));
                tracing = true;
            }
            context.onPage(this::observe);
            page = context.newPage();
            register("web.page", () -> { if (!page.isClosed()) page.close(); });
            scope.checkActive();
            driverBudget.requireRemaining("web initialization");
        } catch (PlaywrightException failure) {
            throw new EnvironmentException("Playwright browser initialization failed. " + settings.installInstructions(), failure,
                "WEB_STARTUP", Map.of("browser", settings.engine.name()));
        } catch (IOException failure) {
            throw new EnvironmentException("Cannot read storage state or prepare Web artifact directory", failure);
        }
    }
    static void recordSdkVersion(CaseScope scope) {
        scope.checkOwner();
        // Identity comes from the loaded SDK's manifest, not our dependency/configuration pin.
        String version = Playwright.class.getPackage().getImplementationVersion();
        if (version != null && !version.isBlank()) scope.recordRuntimeFact("playwright.version", version);
    }
    private void register(String name, Runnable close) {
        scope.registerResource(new ResourceRegistration(name, Ownership.FRAMEWORK_OWNED, budget -> {
            scope.checkOwner();
            budget.requireRemaining(name + " close");
            // Playwright 1.61 exposes no timeout on these close methods. Never call them on a timer thread.
            close.run();
            budget.requireRemaining(name + " close");
        }));
    }
    private void observe(Page opened) {
        scope.checkOwner();
        // A non-null Playwright Video does not prove recording was enabled for this context.
        if (videoRecordingDirectory != null) {
            Video video = opened.video();
            if (video != null) videos.add(video);
        }
    }
    private String source(Page opened) {
        scope.checkOwner();
        return opened == null ? "" : "[" + opened.url() + "] ";
    }
    private void record(List<String> target, String message) {
        scope.checkOwner();
        // Bounded in-memory diagnostics; publishing and sensitive-data filtering belong to evidence policy.
        if (target.size() == 256) target.remove(0);
        message = privacy.redact(message);
        target.add(message.substring(0, Math.min(message.length(), 4096)));
    }
    private static double millis(TimeoutBudget budget, String operation) {
        return Math.max(0.001, budget.requireRemaining(operation).toNanos() / 1_000_000.0);
    }
    private void updateTimeout() {
        scope.checkActive();
        context.setDefaultTimeout(millis(scope.actionBudget(), "web action"));
        context.setDefaultNavigationTimeout(millis(scope.actionBudget(), "web navigation"));
    }
    /** Native page; reacquire before actions to refresh the current remaining default timeout. */
    public Page page() { updateTimeout(); return page; }
    /** Native context for popups, routing, cookies and additional case-local pages. */
    public BrowserContext browserContext() { updateTimeout(); return context; }
    public com.microsoft.playwright.Browser browser() { scope.checkActive(); return browser; }
    /** Use in native Playwright action timeout options to preserve the current case deadline. */
    public double actionTimeoutMillis() { return millis(scope.actionBudget(), "web action"); }
    /** Use in native Playwright assertion options; assertion defaults remain native Playwright defaults. */
    public double assertionTimeoutMillis() { return millis(scope.assertionBudget(), "web assertion"); }

    /** Already acquired handles, including during partial initialization and cleanup; never opens resources. */
    public Optional<Page> existingPage() { scope.checkOwner(); return Optional.ofNullable(page); }
    public Optional<BrowserContext> existingContext() { scope.checkOwner(); return Optional.ofNullable(context); }
    public Optional<com.microsoft.playwright.Browser> existingBrowser() { scope.checkOwner(); return Optional.ofNullable(browser); }
    public Optional<Path> artifactDirectory() { scope.checkOwner(); return Optional.ofNullable(artifactDirectory); }
    public Optional<Path> tracePath() { scope.checkOwner(); return Optional.ofNullable(tracePath); }
    /** Finalized, policy-approved videos; available after cleanup on the owner thread. */
    public List<Path> videoPaths() { scope.checkOwner(); return List.copyOf(videoPaths); }
    public List<String> consoleMessages() { scope.checkOwner(); return List.copyOf(consoleMessages); }
    public List<String> pageErrors() { scope.checkOwner(); return List.copyOf(pageErrors); }

    private boolean captureEnabled() {
        return scope.config().get(ConfigKeys.EVIDENCE_POLICY) != EvidencePolicy.NONE;
    }
    private Path artifact(String file) throws IOException {
        if (artifactDirectory == null) {
            artifactDirectory = scope.config().get(ConfigKeys.RESULTS_DIRECTORY).resolve("web-artifacts").resolve(scope.executionId().toString());
        }
        Files.createDirectories(artifactDirectory);
        return artifactDirectory.resolve(file);
    }
    private void publish(EvidenceSink evidence, String name, String mediaType, String extension, Path path) throws Exception {
        evidence.attach(new EvidenceDescription(name, mediaType, extension, path, null, Map.of("platform", "web")));
    }

    /** Capture each policy-approved item independently, before native resources close. */
    @Override public void beforeCleanup(CaseScope owner, Throwable failure, TimeoutBudget budget, EvidenceSink evidence) {
        scope.checkOwner();
        EvidencePolicy policy = scope.config().get(ConfigKeys.EVIDENCE_POLICY);
        boolean publish = policy == EvidencePolicy.ALWAYS || (policy == EvidencePolicy.FAILURE_ONLY && failure != null);
        publishVideo = publish;
        var failures = new ArrayList<Throwable>();
        if (publish && page != null) {
            if (scope.config().get(ConfigKeys.EVIDENCE_LOGS)) {
                EvidenceCapture.attempt(failures, budget, "web page URL", () -> publish(evidence, "Web page URL", "text/plain", "txt",
                    Files.writeString(artifact("page-url.txt"), privacy.redact(page.url()))));
                EvidenceCapture.attempt(failures, budget, "web console log", () -> publish(evidence, "Web console log", "text/plain", "txt",
                    Files.writeString(artifact("console.txt"), privacy.redact(String.join(System.lineSeparator(), consoleMessages)))));
                EvidenceCapture.attempt(failures, budget, "web page errors", () -> publish(evidence, "Web page errors", "text/plain", "txt",
                    Files.writeString(artifact("page-errors.txt"), privacy.redact(String.join(System.lineSeparator(), pageErrors)))));
            }
            if (!privacy.sensitive() && scope.config().get(ConfigKeys.EVIDENCE_SCREENSHOTS)) {
                EvidenceCapture.attempt(failures, budget, "web screenshot", () -> {
                    Path path = artifact("screenshot.png");
                    page.screenshot(new Page.ScreenshotOptions().setPath(path).setTimeout(millis(budget, "web screenshot")));
                    publish(evidence, "Web screenshot", "image/png", "png", path);
                });
            }
        }
        if (tracing) {
            EvidenceCapture.attempt(failures, budget, "web trace stop", () -> {
                // Without an output path Playwright discards a successful failure-only recording.
                Path destination = publish ? artifact("trace.zip") : null;
                context.tracing().stop(new Tracing.StopOptions().setPath(destination));
                tracing = false;
                tracePath = destination;
                if (destination != null) publish(evidence, "Web trace", "application/zip", "zip", destination);
            });
        }
        if (!failures.isEmpty()) {
            var diagnostic = new ResourceCleanupException("Web evidence capture failed", failures.get(0));
            failures.stream().skip(1).forEach(diagnostic::addSuppressed);
            throw diagnostic;
        }
    }
    /** Post-close seam for video finalized by native context closure. */
    @Override public void afterCleanup(CaseScope owner, TimeoutBudget budget, EvidenceSink evidence) {
        scope.checkOwner();
        var failures = new ArrayList<Throwable>();
        for (int index = 0; index < videos.size(); index++) {
            Video video = videos.get(index);
            String name = "Web video " + (index + 1);
            EvidenceCapture.attempt(failures, budget, name, () -> {
                if (publishVideo) {
                    // path() must run after context.close(), on the same owner as all native calls.
                    Path source = video.path();
                    Path path = artifact("video").resolve(source.getFileName());
                    Files.createDirectories(path.getParent());
                    Files.move(source, path);
                    publish(evidence, name, "video/webm", "webm", path);
                    videoPaths.add(path);
                } else {
                    // Successful failure-only recordings must not survive under archived results.
                    // The Playwright connection is already closed. Delete the finalized local file,
                    // rather than calling Video.delete(), which sends an RPC on that connection.
                    Files.deleteIfExists(video.path());
                }
            });
        }
        if (videoRecordingDirectory != null) {
            EvidenceCapture.attempt(failures, budget, "web video recording directory cleanup", () -> Files.deleteIfExists(videoRecordingDirectory));
        }
        if (!failures.isEmpty()) {
            var diagnostic = new ResourceCleanupException("Web video finalization failed", failures.get(0));
            failures.stream().skip(1).forEach(diagnostic::addSuppressed);
            throw diagnostic;
        }
    }
}
