package dev.e2e.web;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import com.microsoft.playwright.Route;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Actual browser + env-injected process acceptance; excluded only with the explicit web-browser tag. */
@Tag("web-browser")
class WebPrivacyAcceptanceTest {
    @TempDir Path output;
    @Test void sensitiveScopeRedactsProducerLogsBeforeWritingAndNeverRecordsUnsafeMedia() throws Exception {
        String secret = "browser-secret-" + UUID.randomUUID();
        Path archive = output.resolve("archive");
        Path log = output.resolve("junit.log");
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-De2e.results.directory=" + archive, "-De2e.sensitive.environment=TICKET14_WEB_PASSWORD",
            "-De2e.web.browser=" + System.getProperty("e2e.web.browser", "chromium")));
        String executable = System.getProperty("e2e.acceptance.browserExecutable");
        if (executable != null) command.add("-De2e.acceptance.browserExecutable=" + executable);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), Worker.class.getName()));
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("TICKET14_WEB_PASSWORD", secret);
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Sensitive browser fixture timed out"); }
        assertEquals(0, process.exitValue(), Files.readString(log));
        assertFalse(Files.readString(log).contains(secret));
        List<Path> files;
        try (var walk = Files.walk(archive)) { files = walk.filter(Files::isRegularFile).toList(); }
        assertTrue(files.stream().anyMatch(path -> path.getFileName().toString().equals("console.txt")), "useful producer diagnostics remain");
        for (Path file : files) {
            assertFalse(Files.readString(file).contains(secret), file.toString());
            assertFalse(file.toString().matches(".*\\.(png|zip|webm)$"), "unsafe media must never be materialized");
        }
    }
    public static class Worker {
        public static void main(String[] args) {
            var summary = new SummaryGeneratingListener();
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(SensitiveCase.class)).build(), summary);
            summary.getSummary().printFailuresTo(new PrintWriter(System.out, true));
            if (summary.getSummary().getTestsFailedCount() != 1 || !SensitiveCase.closed) System.exit(2);
        }
    }
    public static class SensitiveCase {
        static boolean closed;
        @RegisterExtension E2eExtension extension = E2eExtension.builder().overrides(settings()).build();
        static Map<String,Object> settings() {
            var values = new HashMap<String,Object>();
            values.put("evidence.policy", "always"); values.put("web.video", true); values.put("web.trace", true);
            String executable = System.getProperty("e2e.acceptance.browserExecutable");
            if (executable != null) values.put("web.options", Map.of("launch", Map.of("executablePath", Path.of(executable))));
            return values;
        }
        @Test @CaseId("SENSITIVE-WEB") void failure(CaseContext context) {
            String secret = System.getenv("TICKET14_WEB_PASSWORD");
            var web = context.session(WebSession.class);
            web.browserContext().route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html")
                .setBody("<h1>" + secret + "</h1>")));
            var page = web.page();
            page.navigate("https://fixture.e2e.test/?token=" + secret);
            page.evaluate("secret => console.log('credential '+secret)", secret);
            assertFalse(web.consoleMessages().toString().contains(secret), "producer buffers already redact known values");
            context.scope().registerLifecycle(new CaseLifecycle() {
                public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink sink) {
                    assertTrue(page.isClosed());
                    // Playwright 1.61 can expose a Video handle without a recording. A finalized
                    // recording would have a path here, even if framework publication were broken.
                    var video = page.video();
                    if (video != null) {
                        var unrecorded = assertThrows(com.microsoft.playwright.PlaywrightException.class, video::path);
                        assertTrue(unrecorded.getMessage().contains("Video recording has not been started"), unrecorded.getMessage());
                    }
                    assertTrue(web.tracePath().isEmpty()); assertTrue(web.videoPaths().isEmpty());
                    closed = true;
                }
            });
            throw new AssertionError("original credential assertion " + secret);
        }
    }
}
