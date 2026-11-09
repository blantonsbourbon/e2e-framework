package dev.e2e.examples;

import io.qameta.allure.internal.shadowed.jackson.databind.JsonNode;
import io.qameta.allure.internal.shadowed.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the Web end-to-end slice after {@code webSliceTest} has run the
 * {@code dev.e2e.examples.slice} fixture cases in real browsers
 * (ticket #6 + #7 acceptance A2/A3/A4).
 *
 * <p>Assertions run against the <em>raw</em> Allure result files the official
 * adapter wrote under {@code build/web-slice/allure-results/<run-uuid>/} —
 * statuses, case identity, parameters, historyIds and attachment references —
 * and then generate the HTML report with the pinned Allure commandline
 * (same approach as the {@code allure} module's own tests) and assert the
 * report carries every case.
 *
 * <p>Expected result inventory (12 files with the default 3-engine matrix):
 * <ul>
 *   <li>2 slice cases — one passing, one deliberate failure with evidence</li>
 *   <li>5 interaction cases (iframe/popup/upload/download/conditional-wait),
 *       each with a readable {@code trace.zip} attachment</li>
 *   <li>1 browser-matrix case parameterized over the enabled engines
 *       (default chromium+firefox+webkit) — engine identity in
 *       case.param/historyId</li>
 *   <li>2 parallel cases proving per-context isolation and non-crossing
 *       attachments</li>
 * </ul>
 *
 * <p>Task wiring (see {@code examples/build.gradle}): {@code test} depends on
 * {@code webSliceTest}, so {@code ./gradlew build} always produces fresh
 * slice results before this test inspects them. The deliberate-failure case
 * is tolerated by {@code webSliceTest}'s {@code ignoreFailures}; this test is
 * what turns a missing/incorrect report into a build failure.
 */
class WebSliceReportVerificationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String PASSING_CASE = "examples.web.form-round-trip";
    private static final String FAILING_CASE = "examples.web.deliberate-failure";
    private static final String MATRIX_CASE = "examples.web.browser-matrix-smoke";
    private static final String PARALLEL_ALPHA = "examples.web.parallel.alpha";
    private static final String PARALLEL_BETA = "examples.web.parallel.beta";

    private static final List<String> INTERACTION_CASES = List.of(
            "examples.web.interaction.iframe",
            "examples.web.interaction.popup",
            "examples.web.interaction.upload",
            "examples.web.interaction.download",
            "examples.web.interaction.conditional-wait");

    private static int expectedTotalResults() {
        return 2 + INTERACTION_CASES.size() + enabledEngines().size() + 2;
    }

    // Gradle Test workingDir is the examples project dir.
    private static final Path RESULTS_BASE = Path.of("build/web-slice/allure-results");
    private static final Path REPORT_DIR = Path.of("build/web-slice/allure-report");

    @Test
    void sliceResultsContainAllCasesWithEvidence() throws Exception {
        Path shardDir = onlyShardDirectory();
        List<Path> resultFiles = resultFiles(shardDir);
        assertEquals(expectedTotalResults(), resultFiles.size(),
                "expected exactly " + expectedTotalResults()
                        + " slice result files in " + shardDir
                        + ", found " + resultFiles.stream()
                        .map(p -> p.getFileName().toString()).toList());

        // ---- original slice cases ----
        JsonNode passing = resultNamed(resultFiles, PASSING_CASE);
        assertEquals("passed", passing.path("status").asText(),
                "passing case status: " + passing.path("status"));
        assertFalse(attachmentNames(passing).stream()
                        .anyMatch(n -> n.startsWith("failure-")),
                "passing case must not carry failure evidence: "
                        + attachmentNames(passing));

        JsonNode failing = resultNamed(resultFiles, FAILING_CASE);
        assertEquals("failed", failing.path("status").asText(),
                "deliberate-failure case status: " + failing.path("status"));
        assertTrue(failing.path("statusDetails").path("trace").asText()
                        .contains("AssertionError")
                        || failing.path("statusDetails").path("message").asText()
                        .contains("saved:mallory"),
                "failing case must retain the assertion error: "
                        + failing.path("statusDetails"));

        // Failure evidence captured by WebFailureEvidence while the browser
        // session was still alive: screenshot, page URL, console/page-error
        // log — and, because the case enables web.trace, a trace.zip.
        List<String> failingAttachments = attachmentNames(failing);
        assertTrue(failingAttachments.contains("failure-screenshot.png"),
                "missing screenshot attachment: " + failingAttachments);
        assertTrue(failingAttachments.contains("failure-page-url.txt"),
                "missing page-URL attachment: " + failingAttachments);
        assertTrue(failingAttachments.contains("failure-console.log"),
                "missing console-log attachment: " + failingAttachments);
        assertTrue(failingAttachments.contains("trace.zip"),
                "missing trace.zip attachment on failing case: "
                        + failingAttachments);

        for (JsonNode attachment : failing.path("attachments")) {
            Path source = shardDir.resolve(attachment.path("source").asText());
            assertTrue(Files.isRegularFile(source),
                    "attachment file missing: " + source);
        }
        byte[] png = Files.readAllBytes(attachmentSource(shardDir, failing,
                "failure-screenshot.png"));
        assertTrue(png.length > 8
                        && (png[0] & 0xFF) == 0x89 && png[1] == 0x50,
                "failure-screenshot.png is not a PNG");
        String consoleLog = Files.readString(attachmentSource(shardDir, failing,
                "failure-console.log"));
        assertTrue(consoleLog.contains("fixture index ready"),
                "console log missing fixture message: " + consoleLog);
        // The /errors fixture must surface both a console.error and an
        // uncaught page error in the captured log.
        assertTrue(consoleLog.contains("fixture page error"),
                "console log missing console.error entry: " + consoleLog);
        assertTrue(consoleLog.contains("fixture boom"),
                "console log missing page-error entry: " + consoleLog);
        String pageUrl = Files.readString(attachmentSource(shardDir, failing,
                "failure-page-url.txt"));
        assertTrue(pageUrl.contains("/errors"),
                "page URL attachment should point at /errors: " + pageUrl);
        // trace.zip must be a real zip archive readable from the report.
        assertZip(shardDir, failing, "trace.zip");

        // ---- interaction cases: all passed, each with trace.zip ----
        for (String caseId : INTERACTION_CASES) {
            JsonNode result = resultNamed(resultFiles, caseId);
            assertEquals("passed", result.path("status").asText(),
                    caseId + " status: " + result.path("status"));
            List<String> names = attachmentNames(result);
            assertTrue(names.contains("trace.zip"),
                    caseId + " missing trace.zip attachment: " + names);
            assertZip(shardDir, result, "trace.zip");
            for (JsonNode attachment : result.path("attachments")) {
                Path source = shardDir.resolve(attachment.path("source").asText());
                assertTrue(Files.isRegularFile(source),
                        caseId + " attachment file missing: " + source);
            }
        }
        // The download case also records optional video (web.video=true).
        JsonNode download = resultNamed(resultFiles,
                "examples.web.interaction.download");
        List<String> downloadAttachments = attachmentNames(download);
        assertTrue(downloadAttachments.contains("video.webm"),
                "download case missing video.webm attachment: "
                        + downloadAttachments);
        byte[] webm = Files.readAllBytes(attachmentSource(shardDir, download,
                "video.webm"));
        assertTrue(webm.length > 4
                        && (webm[0] & 0xFF) == 0x1A
                        && (webm[1] & 0xFF) == 0x45
                        && (webm[2] & 0xFF) == 0xDF
                        && (webm[3] & 0xFF) == 0xA3,
                "video.webm is not a WebM/EBML file");

        // ---- browser matrix: one passed result per enabled engine ----
        List<JsonNode> matrix = resultsNamed(resultFiles, MATRIX_CASE);
        List<String> expectedEngines = enabledEngines();
        assertEquals(expectedEngines.size(), matrix.size(),
                "expected one matrix result per enabled engine "
                        + expectedEngines + ", found " + matrix.size());
        Set<String> seenParams = new LinkedHashSet<>();
        Set<String> seenHistoryIds = new LinkedHashSet<>();
        for (JsonNode result : matrix) {
            assertEquals("passed", result.path("status").asText(),
                    "matrix[" + paramValue(result) + "] status: "
                            + result.path("status"));
            String engine = paramValue(result);
            assertTrue(expectedEngines.contains(engine),
                    "unexpected matrix engine param: " + engine);
            seenParams.add(engine);
            // Engine identity must be present in historyId via the
            // caseId[engine] display identity.
            String historyId = result.path("historyId").asText();
            assertTrue(historyId.contains("[" + engine + "]"),
                    "historyId missing engine identity: " + historyId);
            seenHistoryIds.add(historyId);
            // Explicit browser label/parameter added by the case body.
            assertTrue(labelValues(result, "browser").contains(engine),
                    "matrix result missing browser label for " + engine);
        }
        assertEquals(new LinkedHashSet<>(expectedEngines), seenParams,
                "matrix did not cover every enabled engine: " + seenParams);
        assertEquals(expectedEngines.size(), seenHistoryIds.size(),
                "matrix historyIds must be distinct per engine: "
                        + seenHistoryIds);

        // ---- parallel isolation: distinct evidence, no cross-talk ----
        JsonNode alpha = resultNamed(resultFiles, PARALLEL_ALPHA);
        JsonNode beta = resultNamed(resultFiles, PARALLEL_BETA);
        assertEquals("passed", alpha.path("status").asText());
        assertEquals("passed", beta.path("status").asText());
        assertTrue(attachmentNames(alpha).contains("parallel-marker-alpha.txt"),
                "alpha result missing its marker attachment: "
                        + attachmentNames(alpha));
        assertTrue(attachmentNames(beta).contains("parallel-marker-beta.txt"),
                "beta result missing its marker attachment: "
                        + attachmentNames(beta));
        // Attachments must not cross: each result carries only its own marker.
        assertFalse(attachmentNames(alpha).contains("parallel-marker-beta.txt"),
                "alpha result carries beta's attachment — cross-talk!");
        assertFalse(attachmentNames(beta).contains("parallel-marker-alpha.txt"),
                "beta result carries alpha's attachment — cross-talk!");
        String alphaMarker = Files.readString(attachmentSource(shardDir, alpha,
                "parallel-marker-alpha.txt"));
        assertTrue(alphaMarker.contains("case=alpha")
                        && alphaMarker.contains("pm.alpha=value-alpha"),
                "alpha marker content wrong: " + alphaMarker);
        String betaMarker = Files.readString(attachmentSource(shardDir, beta,
                "parallel-marker-beta.txt"));
        assertTrue(betaMarker.contains("case=beta")
                        && betaMarker.contains("pm.beta=value-beta"),
                "beta marker content wrong: " + betaMarker);
    }

    @Test
    void sliceResultsGenerateHtmlReportContainingAllCases() throws Exception {
        Path shardDir = onlyShardDirectory();
        Path allureBin = findAllureBin(Path.of(
                System.getProperty("e2e.allure.cli.home", "")));
        assertTrue(Files.isExecutable(allureBin) || Files.exists(allureBin),
                "Allure CLI not found under "
                        + System.getProperty("e2e.allure.cli.home")
                        + " — run :allure:prepareAllureCli");

        Files.createDirectories(REPORT_DIR.getParent());
        ProcessBuilder pb = new ProcessBuilder(
                "sh", allureBin.toString(), "generate",
                shardDir.toString(), "-o", REPORT_DIR.toString(),
                "--clean");
        pb.redirectErrorStream(true);
        // Let the CLI script resolve `java` from PATH.
        pb.environment().remove("JAVA_HOME");
        Process process = pb.start();
        String output = new String(process.getInputStream().readAllBytes());
        int exit = process.waitFor();
        assertEquals(0, exit, "allure generate failed:\n" + output);

        assertTrue(Files.isRegularFile(REPORT_DIR.resolve("index.html")),
                "HTML report index.html missing in " + REPORT_DIR);
        Path testCasesDir = REPORT_DIR.resolve("data").resolve("test-cases");
        assertTrue(Files.isDirectory(testCasesDir),
                "report test-cases dir missing: " + testCasesDir);
        List<Path> caseFiles;
        try (Stream<Path> s = Files.list(testCasesDir)) {
            caseFiles = s.filter(p -> p.getFileName().toString()
                    .endsWith(".json")).toList();
        }
        // Every shard result becomes a report test-case entry.
        assertEquals(expectedTotalResults(), caseFiles.size(),
                "report should contain all " + expectedTotalResults()
                        + " slice cases, found " + caseFiles.size());
        // The generated report must carry every case identity (the stable
        // case.id flows into historyId/labels/parameters of each test-case
        // JSON).
        String all = caseFiles.stream()
                .map(WebSliceReportVerificationTest::readQuietly)
                .reduce("", (a, b) -> a + "\n" + b);
        for (String caseId : List.of(PASSING_CASE, FAILING_CASE, MATRIX_CASE,
                PARALLEL_ALPHA, PARALLEL_BETA)) {
            assertTrue(all.contains(caseId),
                    "report test-case data missing " + caseId);
        }
        for (String caseId : INTERACTION_CASES) {
            assertTrue(all.contains(caseId),
                    "report test-case data missing " + caseId);
        }
        assertTrue(Files.isRegularFile(
                REPORT_DIR.resolve("widgets").resolve("summary.json")),
                "report summary widget missing");
    }

    // ---- raw result helpers ----

    /** The single run-uuid shard directory under the results base. */
    private static Path onlyShardDirectory() throws IOException {
        assertTrue(Files.isDirectory(RESULTS_BASE),
                "slice results dir missing: " + RESULTS_BASE.toAbsolutePath()
                        + " — did webSliceTest run?");
        List<Path> shards;
        try (Stream<Path> s = Files.list(RESULTS_BASE)) {
            shards = s.filter(Files::isDirectory).toList();
        }
        assertEquals(1, shards.size(),
                "expected exactly 1 run shard under " + RESULTS_BASE
                        + ", found " + shards);
        return shards.get(0);
    }

    private static List<Path> resultFiles(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString()
                    .endsWith("-result.json")).sorted().toList();
        }
    }

    private static JsonNode resultNamed(List<Path> files, String caseId)
            throws IOException {
        List<JsonNode> matches = resultsNamed(files, caseId);
        assertEquals(1, matches.size(),
                "expected exactly 1 Allure result for case '" + caseId + "'");
        return matches.get(0);
    }

    private static List<JsonNode> resultsNamed(List<Path> files, String caseId)
            throws IOException {
        List<JsonNode> matches = new ArrayList<>();
        for (Path file : files) {
            JsonNode json = MAPPER.readTree(file.toFile());
            for (JsonNode label : json.path("labels")) {
                if ("case.id".equals(label.path("name").asText())
                        && caseId.equals(label.path("value").asText())) {
                    matches.add(json);
                }
            }
        }
        return matches;
    }

    private static List<String> attachmentNames(JsonNode result) {
        List<String> names = new ArrayList<>();
        for (JsonNode a : result.path("attachments")) {
            names.add(a.path("name").asText());
        }
        return names;
    }

    /** Resolves the on-disk source file of the attachment with {@code name}. */
    private static Path attachmentSource(Path dir, JsonNode result, String name) {
        for (JsonNode a : result.path("attachments")) {
            if (name.equals(a.path("name").asText())) {
                return dir.resolve(a.path("source").asText());
            }
        }
        throw new AssertionError("attachment '" + name + "' not found in "
                + result.path("attachments"));
    }

    /** Asserts the named attachment exists on disk and is a zip (PK) file. */
    private static void assertZip(Path dir, JsonNode result, String name)
            throws IOException {
        Path source = attachmentSource(dir, result, name);
        byte[] bytes = Files.readAllBytes(source);
        assertTrue(bytes.length > 4
                        && bytes[0] == 'P' && bytes[1] == 'K',
                name + " is not a zip archive: " + source);
    }

    /** The {@code case.param} parameter value (engine name) of a result. */
    private static String paramValue(JsonNode result) {
        for (JsonNode p : result.path("parameters")) {
            if ("case.param".equals(p.path("name").asText())) {
                return p.path("value").asText();
            }
        }
        return null;
    }

    private static List<String> labelValues(JsonNode result, String name) {
        List<String> values = new ArrayList<>();
        for (JsonNode l : result.path("labels")) {
            if (name.equals(l.path("name").asText())) {
                values.add(l.path("value").asText());
            }
        }
        return values;
    }

    /**
     * The enabled matrix engines, resolved exactly like the slice task:
     * {@code e2e.web.matrix.browsers} system property (set by Gradle on both
     * tasks), then {@code E2E_WEB_MATRIX_BROWSERS}, then all three.
     */
    private static List<String> enabledEngines() {
        String configured = System.getProperty("e2e.web.matrix.browsers");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("E2E_WEB_MATRIX_BROWSERS");
        }
        if (configured == null || configured.isBlank()) {
            configured = "chromium,firefox,webkit";
        }
        return Arrays.stream(configured.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .toList();
    }

    private static String readQuietly(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Locates {@code bin/allure} inside the extracted CLI distribution. */
    private static Path findAllureBin(Path cliHome) {
        Path direct = cliHome.resolve("bin").resolve("allure");
        if (Files.exists(direct)) {
            return direct;
        }
        try (var s = Files.walk(cliHome, 3)) {
            return s.filter(p -> p.getFileName().toString().equals("allure")
                            && p.getParent().getFileName().toString().equals("bin"))
                    .findFirst().orElse(direct);
        } catch (IOException e) {
            return direct;
        }
    }
}
