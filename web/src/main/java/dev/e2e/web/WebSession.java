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
    private Playwright playwright;
    private com.microsoft.playwright.Browser browser;
    private BrowserContext context;
    private Page page;
    private Path artifactDirectory;
    private Path tracePath;
    private boolean tracing;
    private final List<String> consoleMessages = new ArrayList<>();
    private final List<String> pageErrors = new ArrayList<>();

    private WebSession(CaseScope scope) { this.scope = scope; }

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
            scope.checkActive();
            if (settings.storageState != null) settings.context.setStorageState(Files.readString(settings.storageState));
            if (scope.config().get(ConfigKeys.WEB_TRACE) || scope.config().get(ConfigKeys.WEB_VIDEO)) {
                artifactDirectory = scope.config().get(ConfigKeys.RESULTS_DIRECTORY).resolve("web-artifacts").resolve(scope.executionId().toString());
                Files.createDirectories(artifactDirectory);
            }
            if (scope.config().get(ConfigKeys.WEB_VIDEO)) settings.context.setRecordVideoDir(artifactDirectory.resolve("video"));
            context = browser.newContext(settings.context);
            register("web.context", context::close);
            scope.checkActive();
            updateTimeout();
            if (scope.config().get(ConfigKeys.WEB_TRACE)) {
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
        opened.onConsoleMessage(message -> append(consoleMessages, message.type() + ": " + message.text()));
        opened.onPageError(message -> append(pageErrors, message));
    }
    private static void append(List<String> target, String message) {
        // Bounded in-memory diagnostics; publishing and sensitive-data filtering belong to evidence policy.
        if (target.size() == 256) target.remove(0);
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
    public List<String> consoleMessages() { scope.checkOwner(); return List.copyOf(consoleMessages); }
    public List<String> pageErrors() { scope.checkOwner(); return List.copyOf(pageErrors); }

    /** Finalizes trace before the native context closes; later evidence adapters can attach this file. */
    @Override public void beforeCleanup(CaseScope owner, Throwable failure, TimeoutBudget budget, EvidenceSink evidence) {
        scope.checkOwner();
        if (tracing) {
            budget.requireRemaining("web trace stop");
            Path destination = artifactDirectory.resolve("trace.zip");
            context.tracing().stop(new Tracing.StopOptions().setPath(destination));
            tracing = false;
            tracePath = destination;
            budget.requireRemaining("web trace stop");
        }
    }
    /** Kept as an owner-thread post-close seam for finalized native video and evidence adapters. */
    @Override public void afterCleanup(CaseScope owner, TimeoutBudget budget, EvidenceSink evidence) {
        scope.checkOwner();
    }
}
