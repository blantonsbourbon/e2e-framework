package dev.e2e.allure;

import dev.e2e.allure.AllureResultFiles.ResultFile;
import dev.e2e.allure.fixtures.AllureCases;
import dev.e2e.core.secret.Secrets;
import io.qameta.allure.internal.shadowed.jackson.databind.JsonNode;
import io.qameta.allure.internal.shadowed.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ticket #14 acceptance sweep, verified against raw Allure result files:
 *
 * <ul>
 *   <li><b>A15</b> — rerun attempts appear as separate results sharing
 *       case.id/historyId, distinguishable by {@code case.attempt};</li>
 *   <li><b>A16</b> — a seeded fake secret is absent from every raw JSON and
 *       attachment; the sensitive-screenshot policy actually drops
 *       screenshot/snapshot artifacts;</li>
 *   <li><b>A14</b> — {@link AllureMerger} merges simulated node shards with
 *       source labels and attachment references intact, and refuses
 *       duplicates/missing payloads;</li>
 *   <li><b>A17</b> — covered by {@code E2eExecutionTest} (junit module) and
 *       the CI script under {@code ci/}.</li>
 * </ul>
 */
class AllureHardeningVerificationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final byte[] SECRET_BYTES =
            AllureCases.FAKE_SECRET.getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path tempDir;

    private String previousAllureResultsDir;
    private String previousE2eResultsDir;
    private String previousMaxReruns;
    private String previousSensitiveShots;
    private String previousNodeName;

    @BeforeEach
    void setUp() {
        E2eAllure.resetForTesting();
        AllureCases.resetFlaky();
        Secrets.clear();
        previousAllureResultsDir = System.getProperty(E2eAllure.RESULTS_DIRECTORY_PROPERTY);
        previousE2eResultsDir = System.getProperty("e2e.results.allure-directory");
        previousMaxReruns = System.getProperty("e2e.execution.max-reruns");
        previousSensitiveShots = System.getProperty("e2e.attachments.sensitive-screenshots");
        previousNodeName = System.getProperty("e2e.node.name");
        System.clearProperty(E2eAllure.RESULTS_DIRECTORY_PROPERTY);
        System.clearProperty("e2e.results.allure-directory");
        System.clearProperty("e2e.execution.max-reruns");
        System.clearProperty("e2e.attachments.sensitive-screenshots");
        System.clearProperty("e2e.node.name");
    }

    @AfterEach
    void tearDown() {
        restore(E2eAllure.RESULTS_DIRECTORY_PROPERTY, previousAllureResultsDir);
        restore("e2e.results.allure-directory", previousE2eResultsDir);
        restore("e2e.execution.max-reruns", previousMaxReruns);
        restore("e2e.attachments.sensitive-screenshots", previousSensitiveShots);
        restore("e2e.node.name", previousNodeName);
        E2eAllure.resetForTesting();
        Secrets.clear();
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private Path newResultsDir() {
        try {
            return Files.createDirectories(tempDir.resolve("results-" + System.nanoTime()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ================= A16: secrets =================

    @Test
    void seededSecretAbsentFromAllRawArtifacts() throws Exception {
        Path dir = newResultsDir();
        AllureFixtureRunner.Run run = AllureFixtureRunner.runMethod(dir,
                AllureCases.class, "sensitiveDataIsMasked");
        // The case must actually fail so failure paths were exercised.
        assertEquals(1, run.summary().getTestsFailedCount());

        // Scan EVERY file the run produced — result JSONs, container JSONs,
        // attachment payloads — for the seeded secret.
        try (var stream = Files.walk(dir)) {
            List<Path> files = stream.filter(Files::isRegularFile).toList();
            assertFalse(files.isEmpty(), "no result files produced");
            for (Path file : files) {
                byte[] content = Files.readAllBytes(file);
                assertFalse(contains(content, SECRET_BYTES),
                        "secret leaked into " + file);
            }
        }

        ResultFile result = AllureResultFiles.only(dir, "sensitiveDataIsMasked")
                .orElseThrow();
        String json = result.json().toString();
        assertTrue(json.contains("***"), "expected masked values in " + json);

        // Every referenced attachment (case- and step-level) exists and is
        // masked; the sensitive binary evidence is dropped entirely.
        Map<String, String> sources = new java.util.HashMap<>();
        collectAttachmentSources(result.json(), sources);
        assertTrue(sources.keySet().stream().anyMatch(s -> s.endsWith("creds.txt")),
                "case-level creds.txt missing: " + sources.keySet());
        assertTrue(sources.keySet().stream().anyMatch(s -> s.endsWith("step-creds.txt")),
                "step-level creds attachment missing: " + sources.keySet());
        assertFalse(sources.keySet().stream().anyMatch(s -> s.contains("opaque.bin")),
                "sensitive evidence must not be attached: " + sources.keySet());
        for (Map.Entry<String, String> e : sources.entrySet()) {
            String body = Files.readString(dir.resolve(e.getValue()),
                    StandardCharsets.UTF_8);
            assertFalse(body.contains(AllureCases.FAKE_SECRET),
                    "secret in attachment " + e.getKey() + ": " + body);
        }
        AllureResultFiles.assertAttachmentsPresent(result);

        // Case-level failure details (written by the official adapter) are
        // masked by SecretMaskingResultsWriter.
        assertTrue(result.json().path("statusDetails").path("message").asText()
                        .contains("***")
                || !result.json().path("statusDetails").path("message").asText()
                        .contains(AllureCases.FAKE_SECRET),
                "statusDetails still carry the secret: "
                        + result.json().path("statusDetails"));
    }

    @Test
    void sensitiveScreenshotPolicyEnabledByDefault() {
        Path dir = newResultsDir();
        AllureFixtureRunner.runMethod(dir, AllureCases.class,
                "sensitiveArtifactsRespectPolicy");
        ResultFile result = AllureResultFiles.only(dir,
                "sensitiveArtifactsRespectPolicy").orElseThrow();
        String attachments = result.json().path("attachments").toString();
        assertTrue(attachments.contains("shot.png"), attachments);
        assertTrue(attachments.contains("uia-tree.json"), attachments);
        assertTrue(attachments.contains("plain-note.txt"), attachments);
    }

    @Test
    void sensitiveScreenshotPolicyDropsArtifactsWhenDisabled() {
        System.setProperty("e2e.attachments.sensitive-screenshots", "false");
        Path dir = newResultsDir();
        AllureFixtureRunner.runMethod(dir, AllureCases.class,
                "sensitiveArtifactsRespectPolicy");
        ResultFile result = AllureResultFiles.only(dir,
                "sensitiveArtifactsRespectPolicy").orElseThrow();
        String attachments = result.json().path("attachments").toString();
        assertFalse(attachments.contains("shot.png"),
                "screenshot must be dropped: " + attachments);
        assertFalse(attachments.contains("uia-tree.json"),
                "UIA snapshot must be dropped: " + attachments);
        assertTrue(attachments.contains("plain-note.txt"),
                "non-sensitive evidence must remain: " + attachments);
        AllureResultFiles.assertAttachmentsPresent(result);
    }

    // ================= A15: rerun attempts in Allure =================

    @Test
    void rerunAttemptsAreSeparateDistinguishableResults() {
        System.setProperty("e2e.execution.max-reruns", "1");
        Path dir = newResultsDir();
        AllureFixtureRunner.Run run = AllureFixtureRunner.runMethod(dir,
                AllureCases.class, "flakyPassesOnRerun");

        // Two CaseResults: attempt 1 failed, attempt 2 passed.
        List<dev.e2e.junit.CaseResult> caseResults = run.results().stream()
                .filter(r -> r.caseId().equals("flakyPassesOnRerun")).toList();
        assertEquals(2, caseResults.size(), "expected 2 attempts: " + caseResults);
        assertEquals(1, caseResults.get(0).attempt());
        assertEquals(dev.e2e.junit.CaseResult.Outcome.FAILED,
                caseResults.get(0).outcome());
        assertEquals(2, caseResults.get(1).attempt());
        assertEquals(dev.e2e.junit.CaseResult.Outcome.PASSED,
                caseResults.get(1).outcome());

        // Two separate Allure result files sharing the stable historyId.
        List<ResultFile> files = AllureResultFiles.named(dir, "flakyPassesOnRerun");
        assertEquals(2, files.size(), "expected 2 Allure results: " + files);
        String historyId = null;
        for (ResultFile f : files) {
            JsonNode json = f.json();
            if (historyId == null) {
                historyId = json.path("historyId").asText();
            } else {
                assertEquals(historyId, json.path("historyId").asText(),
                        "attempts must share the stable historyId");
            }
            assertEquals("flakyPassesOnRerun", labelValue(json, "case.id"));
        }
        List<String> statuses = files.stream()
                .map(f -> f.json().path("status").asText()).sorted().toList();
        assertEquals(List.of("failed", "passed"), statuses);
        List<String> attempts = files.stream()
                .map(f -> parameterValue(f.json(), "case.attempt")).sorted().toList();
        assertEquals(List.of("1", "2"), attempts);
        for (ResultFile f : files) {
            AllureResultFiles.assertAttachmentsPresent(f);
        }
    }

    // ================= A14: shard merge =================

    @Test
    void mergerCombinesSimulatedNodeShards() throws Exception {
        Path shardWin = newShard("win-shard", "win-node", "uuid-win-1");
        Path shardLinux = newShard("linux-shard", "linux-node", "uuid-linux-1");
        Path out = tempDir.resolve("merged");

        AllureMerger.MergeResult stats = AllureMerger.merge(out,
                List.of(shardWin, shardLinux));

        assertEquals(2, stats.testResults());
        assertEquals(2, stats.shards().size());

        List<Path> results = Files.list(out)
                .filter(p -> p.getFileName().toString().endsWith("-result.json"))
                .toList();
        assertEquals(2, results.size());

        Map<String, String> nodeByCase = new java.util.HashMap<>();
        for (Path resultFile : results) {
            JsonNode json = MAPPER.readTree(Files.readString(resultFile));
            String node = null;
            String caseId = null;
            for (JsonNode label : json.path("labels")) {
                if ("e2e.node".equals(label.path("name").asText())) {
                    node = label.path("value").asText();
                }
                if ("case.id".equals(label.path("name").asText())) {
                    caseId = label.path("value").asText();
                }
            }
            assertTrue(node != null, "e2e.node label lost in merge: " + json);
            nodeByCase.put(caseId, node);
            // historyId preserved verbatim.
            assertTrue(json.path("historyId").asText().contains("@"));

            // Every attachment reference resolves inside the merged dir and
            // keeps its shard namespace.
            for (JsonNode att : json.path("attachments")) {
                String source = att.path("source").asText();
                assertTrue(source.startsWith("win-shard/")
                                || source.startsWith("linux-shard/"),
                        "unexpected attachment source: " + source);
                assertTrue(Files.isRegularFile(out.resolve(source)),
                        "merged attachment missing: " + source);
            }
        }
        assertEquals("win-node", nodeByCase.get("shard.case.win"));
        assertEquals("linux-node", nodeByCase.get("shard.case.linux"));

        // Same-named attachment payloads in both shards must NOT collide.
        assertTrue(Files.exists(out.resolve("win-shard/shot.png")));
        assertTrue(Files.exists(out.resolve("linux-shard/shot.png")));
    }

    @Test
    void mergerRejectsDuplicateUuids() throws Exception {
        Path shardA = newShard("shard-a", "node-a", "same-uuid");
        Path shardB = newShard("shard-b", "node-b", "same-uuid");
        Path out = tempDir.resolve("merged-dup");
        assertThrows(IllegalStateException.class,
                () -> AllureMerger.merge(out, List.of(shardA, shardB)));
    }

    @Test
    void mergerRejectsMissingAttachmentReference() throws Exception {
        Path shard = Files.createDirectories(tempDir.resolve("broken-shard"));
        Files.writeString(shard.resolve("u1-result.json"), """
                {"uuid":"u1","historyId":"h","name":"x","status":"passed",
                 "labels":[],"links":[],"parameters":[],"steps":[],
                 "attachments":[{"name":"a.png","source":"missing.png","type":"image/png"}]}
                """);
        Path out = tempDir.resolve("merged-missing");
        assertThrows(IllegalStateException.class,
                () -> AllureMerger.merge(out, List.of(shard)));
    }

    @Test
    void mergerMergesRealRunShardsPreservingNodeLabels() throws Exception {
        // Two simulated CI nodes: same JVM, different e2e.node.name — exactly
        // what separate shard directories on different nodes look like.
        Path shardWin = newResultsDir();
        System.setProperty("e2e.node.name", "ci-windows");
        AllureFixtureRunner.runMethod(shardWin, AllureCases.class,
                "passingWithStepsAndEvidence");

        Path shardLinux = newResultsDir();
        System.setProperty("e2e.node.name", "ci-linux");
        AllureFixtureRunner.runMethod(shardLinux, AllureCases.class,
                "assertionFailure");

        Path out = tempDir.resolve("merged-real");
        AllureMerger.MergeResult stats = AllureMerger.merge(out,
                List.of(shardWin, shardLinux));
        assertEquals(2, stats.testResults());
        assertTrue(stats.attachments() > 0, "expected attachments merged");

        Map<String, String> nodes = new java.util.HashMap<>();
        try (var stream = Files.list(out)) {
            for (Path f : stream.filter(p -> p.getFileName().toString()
                    .endsWith("-result.json")).toList()) {
                JsonNode json = MAPPER.readTree(Files.readString(f));
                String caseId = labelValue(json, "case.id");
                nodes.put(caseId, labelValue(json, "e2e.node"));
                for (JsonNode att : json.path("attachments")) {
                    String source = att.path("source").asText();
                    assertTrue(Files.isRegularFile(out.resolve(source)),
                            "broken attachment ref " + source + " in " + f);
                }
            }
        }
        assertEquals("ci-windows", nodes.get("passingWithStepsAndEvidence"));
        assertEquals("ci-linux", nodes.get("assertionFailure"));

        // The merged directory is a valid Allure results dir: generate HTML.
        generateHtml(out, tempDir.resolve("merged-report"));
    }

    // ================= helpers =================

    /** Recursively collects {@code attachments[].source} → file path pairs. */
    private static void collectAttachmentSources(JsonNode node,
                                                 Map<String, String> out) {
        if (node.isObject()) {
            JsonNode attachments = node.get("attachments");
            if (attachments != null && attachments.isArray()) {
                for (JsonNode att : attachments) {
                    String name = att.path("name").asText();
                    String source = att.path("source").asText();
                    if (!source.isBlank()) {
                        out.put(name, source);
                    }
                }
            }
            node.fields().forEachRemaining(e -> collectAttachmentSources(e.getValue(), out));
        } else if (node.isArray()) {
            node.forEach(element -> collectAttachmentSources(element, out));
        }
    }

    /** Builds a minimal but valid shard dir with one result + attachments. */
    private Path newShard(String dirName, String nodeName, String uuid)
            throws IOException {
        Path shard = Files.createDirectories(tempDir.resolve(dirName));
        // Both shards deliberately use the SAME attachment file name to prove
        // the merger namespaces payloads per shard.
        Files.writeString(shard.resolve("shot.png"), "png-" + nodeName);
        String caseId = "shard.case." + (nodeName.startsWith("win") ? "win" : "linux");
        String json = """
                {"uuid":"%s","historyId":"%s@local/chromium","name":"%s",
                 "status":"passed","stage":"finished",
                 "labels":[{"name":"case.id","value":"%s"},
                           {"name":"e2e.node","value":"%s"},
                           {"name":"e2e.shard","value":"shard-%s"}],
                 "links":[],"parameters":[],"steps":[],
                 "attachments":[{"name":"shot","source":"shot.png","type":"image/png"}]}
                """.formatted(uuid, caseId, caseId, caseId, nodeName, nodeName);
        Files.writeString(shard.resolve(uuid + "-result.json"), json);
        return shard;
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static String labelValue(JsonNode json, String name) {
        for (JsonNode l : json.path("labels")) {
            if (name.equals(l.path("name").asText())) {
                return l.path("value").asText();
            }
        }
        return null;
    }

    private static String parameterValue(JsonNode node, String name) {
        for (JsonNode p : node.path("parameters")) {
            if (name.equals(p.path("name").asText())) {
                return p.path("value").asText();
            }
        }
        return null;
    }

    /** Generates the HTML report from a results dir with the pinned CLI. */
    private static void generateHtml(Path resultsDir, Path reportDir)
            throws Exception {
        String cliHome = System.getProperty("e2e.allure.cli.home", "");
        Path allureBin = findAllureBin(Path.of(cliHome));
        assertTrue(Files.exists(allureBin),
                "Allure CLI not found under " + cliHome);
        ProcessBuilder pb = new ProcessBuilder(
                "sh", allureBin.toString(), "generate",
                resultsDir.toString(), "-o", reportDir.toString(), "--clean");
        pb.redirectErrorStream(true);
        pb.environment().remove("JAVA_HOME");
        Process process = pb.start();
        String output = new String(process.getInputStream().readAllBytes());
        int exit = process.waitFor();
        assertEquals(0, exit, "allure generate on merged results failed:\n" + output);
        assertTrue(Files.exists(reportDir.resolve("index.html")),
                "merged report index.html missing");
    }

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
