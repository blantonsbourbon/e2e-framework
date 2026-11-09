package dev.e2e.examples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Route;
import dev.e2e.core.*;
import dev.e2e.junit.*;
import dev.e2e.web.WebSession;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Real Java -> JUnit -> Web -> Allure acceptance. Intentional failures run only in nested launchers. */
class WebReportTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String URL = "https://fixture.e2e.test/checkout";
    private static final String HTML = """
        <!doctype html><title>Local checkout</title>
        <label>Name <input aria-label="Name"></label>
        <button onclick="document.querySelector('output').textContent='Receipt for '+document.querySelector('input').value; console.log('receipt saved')">Save</button>
        <output></output>
        """;

    @Test @Tag("browser")
    void selectedBrowserPassingAndFailingCasesProduceEvidenceAndHtml() throws Exception {
        Path results = execute(WebCases.class, "browser", 1, 1);
        var cases = readResults(results);
        assertEquals(2, cases.size());
        var passed = caseWith(cases, "WEB-CHECKOUT-PASS");
        var failed = caseWith(cases, "WEB-CHECKOUT-FAIL");
        for (var result : cases) assertBrowserLabel(result);
        assertEquals("passed", passed.path("status").asText());
        assertEquals("failed", failed.path("status").asText());
        assertTrue(failed.path("statusDetails").path("message").asText().contains("intentional receipt mismatch"));
        Path screenshot = attachment(results, failed, "Web screenshot");
        assertArrayEquals(new byte[]{(byte)137, 80, 78, 71, 13, 10, 26, 10}, Arrays.copyOf(Files.readAllBytes(screenshot), 8));
        assertEquals(URL, Files.readString(attachment(results, failed, "Web page URL")));
        assertTrue(Files.readString(attachment(results, failed, "Web console log")).contains("receipt saved"));
        assertTrue(Files.readString(attachment(results, failed, "Web page errors")).contains("fixture page error"));
        try (var trace = new ZipFile(attachment(results, failed, "Web trace").toFile())) {
            var entry = trace.stream().filter(item -> item.getName().endsWith(".trace")).findFirst().orElseThrow();
            String events = new String(trace.getInputStream(entry).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(events.isBlank());
            for (String event : events.lines().toList()) assertNotNull(JSON.readTree(event));
        }
        assertTrue(passed.path("attachments").isEmpty(), "Default policy only publishes failure evidence");
        generateHtml(results, "browser", 1, 1);
    }

    @Test @Tag("browser")
    void disabledEvidenceLeavesNoRawScreenshotTraceOrVideo() throws Exception {
        Path results = execute(NoEvidence.class, "no-evidence", 0, 1);
        var result = caseWith(readResults(results), "WEB-NO-EVIDENCE");
        assertEquals("failed", result.path("status").asText());
        assertEquals("intentional private fixture failure", result.path("statusDetails").path("message").asText());
        assertTrue(result.path("attachments").isEmpty());
        assertFalse(Files.exists(results.resolve("web-artifacts")), "Disabled evidence must not leave sensitive raw media in archived results");
    }

    @Test @Tag("browser")
    void videosFinalizeAfterContextCloseAndSuccessfulFailureOnlyMediaIsRemoved() throws Exception {
        Path results = execute(VideoCases.class, "video-policy", 1, 1);
        var cases = readResults(results);
        var passed = caseWith(cases, "WEB-VIDEO-PASS");
        var failed = caseWith(cases, "WEB-VIDEO-FAIL");
        assertTrue(passed.path("attachments").isEmpty());
        assertWebm(attachment(results, failed, "Web video 1"));
        // Only the failed case may retain raw recording files inside the archived results.
        try (var files = Files.walk(results.resolve("web-artifacts"))) {
            assertEquals(1, files.filter(path -> path.toString().endsWith(".webm")).count());
        }
    }

    @Test @Tag("browser")
    void alwaysPolicyAttachesFinalizedVideosFromPrimaryAndPopupWithTheirLogs() throws Exception {
        Path results = execute(PopupVideoCase.class, "popup-video", 1, 0);
        var result = caseWith(readResults(results), "WEB-POPUP-VIDEO");
        assertBrowserLabel(result);
        assertWebm(attachment(results, result, "Web video 1"));
        assertWebm(attachment(results, result, "Web video 2"));
        String console = Files.readString(attachment(results, result, "Web console log"));
        assertTrue(console.contains("primary video page"));
        assertTrue(console.contains("popup initial console"));
        assertTrue(Files.readString(attachment(results, result, "Web page errors")).contains("popup initial error"));
    }

    @Test @Tag("browser")
    void sensitiveMediaSwitchesPreventRawVideoAndTraceRecording() throws Exception {
        Path results = execute(NoSensitiveMedia.class, "no-sensitive-media", 0, 1);
        var result = caseWith(readResults(results), "WEB-NO-SENSITIVE-MEDIA");
        assertEquals("failed", result.path("status").asText());
        assertEquals("intentional media-disabled failure", result.path("statusDetails").path("message").asText());
        assertTrue(result.path("attachments").isEmpty());
        assertFalse(Files.exists(results.resolve("web-artifacts")));
    }

    @Test void realAllureReportsPassedAndFailedJunitCasesWithoutBrowserDependencies() throws Exception {
        Path results = execute(ReportCases.class, "junit", 1, 1);
        var cases = readResults(results);
        assertEquals(2, cases.size());
        assertEquals("passed", caseWith(cases, "REPORT-PASS").path("status").asText());
        assertEquals("failed", caseWith(cases, "REPORT-FAIL").path("status").asText());
        generateHtml(results, "junit", 1, 1);
    }

    @Test void selectedMissingBrowserIsBrokenWithActionableCause() throws Exception {
        Path results = execute(MissingBrowser.class, "missing-browser", 0, 1);
        var result = caseWith(readResults(results), "WEB-MISSING-BROWSER");
        assertEquals("broken", result.path("status").asText());
        assertTrue(result.path("statusDetails").path("message").asText().contains("CLI install chromium"));
    }

    public static class WebCases {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(browserOptions()).build();
        @Test @CaseId("WEB-CHECKOUT-PASS") void submitsReceipt(CaseContext context) throws Exception {
            checkout(context);
        }
        @Test @CaseId("WEB-CHECKOUT-FAIL") void retainsFailureEvidence(CaseContext context) throws Exception {
            checkout(context);
            // Trigger a real page-error event, then pump the native event queue before the assertion.
            context.session(WebSession.class).page().evaluate("() => { setTimeout(() => { throw new Error('fixture page error'); }, 0); }");
            context.session(WebSession.class).page().waitForCondition(() -> !context.session(WebSession.class).pageErrors().isEmpty());
            assertEquals("Receipt for Grace", context.session(WebSession.class).page().locator("output").textContent(), "intentional receipt mismatch");
        }
        private static void checkout(CaseContext context) throws Exception {
            context.step("submit local checkout", () -> {
                var page = context.session(WebSession.class).page();
                page.route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(HTML)));
                page.navigate(URL);
                page.getByLabel("Name").fill("Ada");
                page.getByText("Save").click();
                assertThat(page.locator("output")).hasText("Receipt for Ada");
            });
        }
    }
    public static class NoEvidence {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(noEvidenceOptions()).build();
        static Map<String,Object> noEvidenceOptions() {
            var values = browserOptions();
            values.put("evidence.policy", "none");
            values.put("web.trace", true);
            values.put("web.video", true);
            return values;
        }
        @Test @CaseId("WEB-NO-EVIDENCE") void sensitiveFailure(CaseContext context) {
            context.session(WebSession.class).page().setContent("<h1>Private fixture</h1><script>console.log('private fixture')</script>");
            fail("intentional private fixture failure");
        }
    }
    public static class NoSensitiveMedia {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(options()).build();
        static Map<String,Object> options() {
            var values = browserOptions();
            values.putAll(Map.of("evidence.policy", "always", "evidence.screenshots", false,
                "evidence.snapshots", false, "evidence.logs", false, "web.video", true, "web.trace", true));
            return values;
        }
        @Test @CaseId("WEB-NO-SENSITIVE-MEDIA") void sensitiveFailure(CaseContext context) {
            context.session(WebSession.class).page().setContent("<h1>Private fixture</h1>");
            fail("intentional media-disabled failure");
        }
    }
    public static class VideoCases {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(videoOptions("failure_only")).build();
        @Test @CaseId("WEB-VIDEO-PASS") void passingRecordingIsDiscarded(CaseContext context) { videoPage(context); }
        @Test @CaseId("WEB-VIDEO-FAIL") void failedRecordingAttachesAfterClose(CaseContext context) {
            videoPage(context);
            fail("intentional video fixture failure");
        }
    }
    public static class PopupVideoCase {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(videoOptions("always")).build();
        @Test @CaseId("WEB-POPUP-VIDEO") void bothPagesFinishVideos(CaseContext context) {
            var web = context.session(WebSession.class);
            var page = web.page();
            web.browserContext().route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("""
                <h1>Popup video</h1><script>console.log('popup initial console');
                setTimeout(() => { throw new Error('popup initial error'); }, 0);</script>
                """)));
            page.setContent("<button onclick=\"window.open('https://fixture.e2e.test/popup')\">Open popup</button><script>console.log('primary video page')</script>");
            var popup = page.waitForPopup(() -> page.getByText("Open popup").click());
            assertThat(popup.locator("h1")).hasText("Popup video");
            page.waitForCondition(() -> web.pageErrors().stream().anyMatch(text -> text.contains("popup initial error")),
                new com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(web.assertionTimeoutMillis()));
            Thread owner = Thread.currentThread();
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink evidence) {
                    assertSame(owner, Thread.currentThread());
                    assertTrue(page.isClosed());
                    assertTrue(popup.isClosed());
                    assertEquals(2, web.videoPaths().size(), "Videos publish only after all pages and their context close");
                }
            });
        }
    }
    private static Map<String,Object> videoOptions(String policy) {
        var values = browserOptions();
        values.putAll(Map.of("web.video", true, "web.trace", false, "evidence.policy", policy));
        return values;
    }
    private static void videoPage(CaseContext context) {
        var web = context.session(WebSession.class);
        web.page().setContent("<h1>Video evidence</h1>");
        assertThat(web.page().locator("h1")).hasText("Video evidence");
    }
    public static class ReportCases {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().build();
        @Test @CaseId("REPORT-PASS") void passes(CaseContext context) throws Exception { context.step("report step", () -> assertEquals(4, 2 + 2)); }
        @Test @CaseId("REPORT-FAIL") void fails() { fail("intentional report failure"); }
    }
    public static class MissingBrowser {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(Map.of(
            "web.browser", "chromium", "web.options", Map.of("launch", Map.of("executablePath", "/definitely-missing-e2e-chromium")))).build();
        @Test @CaseId("WEB-MISSING-BROWSER") void selectedBrowserCannotSkip(CaseContext context) { context.session(WebSession.class); }
    }
    private static Map<String,Object> browserOptions() {
        var values = new HashMap<String,Object>();
        values.put("web.browser", System.getProperty("e2e.web.browser", "chromium"));
        String executable = System.getProperty("e2e.acceptance.browserExecutable");
        if (executable != null) values.put("web.options", Map.of("launch", Map.of("executablePath", executable)));
        return values;
    }
    private static void assertBrowserLabel(JsonNode result) {
        String expected = System.getProperty("e2e.web.browser", "chromium").toUpperCase(Locale.ROOT);
        for (var label : result.path("labels")) {
            if (label.path("name").asText().equals("browser")) {
                assertEquals(expected, label.path("value").asText());
                return;
            }
        }
        fail("Missing browser identity in Allure result");
    }
    private static void assertWebm(Path path) throws Exception {
        byte[] bytes = Files.readAllBytes(path);
        assertTrue(bytes.length > 4);
        assertArrayEquals(new byte[]{0x1a, 0x45, (byte)0xdf, (byte)0xa3}, Arrays.copyOf(bytes, 4), "Finalized WebM must have an EBML header");
    }
    private static Path execute(Class<?> fixture, String name, long passed, long failed) throws Exception {
        Path output = Path.of(System.getProperty("e2e.results.directory", "build/allure-results"))
            .resolve("examples-fixtures").resolve(name).resolve(UUID.randomUUID().toString()).toAbsolutePath();
        String previous = System.getProperty("e2e.results.directory");
        System.setProperty("e2e.results.directory", output.toString());
        var summary = new SummaryGeneratingListener();
        try {
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(fixture)).build(), summary);
        } finally {
            if (previous == null) System.clearProperty("e2e.results.directory"); else System.setProperty("e2e.results.directory", previous);
        }
        Files.createDirectories(output);
        Path failureLog = output.resolve("fixture-failures.txt");
        try (var writer = new java.io.PrintWriter(Files.newBufferedWriter(failureLog))) {
            summary.getSummary().printFailuresTo(writer);
        }
        assertEquals(passed, summary.getSummary().getTestsSucceededCount(), () -> "Unexpected fixture outcome; inspect " + failureLog);
        assertEquals(failed, summary.getSummary().getTestsFailedCount());
        assertEquals(0, summary.getSummary().getTestsAbortedCount(), "Selected browser cases must fail, never skip");
        return output;
    }
    private static List<JsonNode> readResults(Path root) throws Exception {
        var results = new ArrayList<JsonNode>();
        try (var files = Files.walk(root)) {
            for (Path path : files.filter(p -> p.toString().endsWith("-result.json")).toList()) {
                var result = JSON.readTree(path.toFile());
                for (var source : result.findValues("source")) assertTrue(Files.isRegularFile(path.getParent().resolve(source.asText())), source.asText());
                results.add(result);
            }
        }
        return results;
    }
    private static JsonNode caseWith(List<JsonNode> results, String id) {
        return results.stream().filter(result -> {
            for (var label : result.path("labels")) if (label.path("name").asText().equals("caseId") && label.path("value").asText().equals(id)) return true;
            return false;
        }).findFirst().orElseThrow(() -> new AssertionError("Missing result for " + id));
    }
    private static Path attachment(Path root, JsonNode result, String name) throws Exception {
        for (var attachment : result.path("attachments")) {
            if (attachment.path("name").asText().equals(name)) {
                try (var files = Files.walk(root)) {
                    return files.filter(p -> p.getFileName().toString().equals(attachment.path("source").asText())).findFirst().orElseThrow();
                }
            }
        }
        throw new AssertionError("Missing attachment: " + name);
    }
    private static void generateHtml(Path results, String name, int passed, int failed) throws Exception {
        String cliHome = System.getProperty("e2e.allure.cli.home");
        assertNotNull(cliHome, "Use :examples:test or set e2e.allure.cli.home to the pinned Allure 2.34.1 distribution");
        Path cli = Path.of(cliHome);
        Path report = Path.of("build/web-report-acceptance", name + "-html").toAbsolutePath();
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
            cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"), "io.qameta.allure.CommandLine",
            "generate", "--clean", "--output", report.toString()));
        try (var files = Files.walk(results)) {
            files.filter(p -> p.toString().endsWith("-result.json")).map(Path::getParent).distinct().forEach(p -> command.add(p.toString()));
        }
        Path log = results.resolve("html-generation.log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("APP_HOME", cli.toString());
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Allure HTML generation timed out"); }
        assertEquals(0, process.exitValue(), Files.readString(log));
        assertTrue(Files.readString(report.resolve("index.html")).contains("Allure"));
        var statistic = JSON.readTree(report.resolve("widgets/summary.json").toFile()).path("statistic");
        assertEquals(passed, statistic.path("passed").asInt());
        assertEquals(failed, statistic.path("failed").asInt());
        assertEquals(passed + failed, statistic.path("total").asInt());
    }
}
