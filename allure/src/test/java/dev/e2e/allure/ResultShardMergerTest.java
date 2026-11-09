package dev.e2e.allure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.qameta.allure.FileSystemResultsWriter;
import io.qameta.allure.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ResultShardMergerTest {
    @TempDir Path directory;
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void mergesClosedNodeShardsAndDeduplicatesReimportWithoutLosingFixtureEvidence() throws Exception {
        Path linux = Files.createDirectory(directory.resolve("linux"));
        Path windows = Files.createDirectory(directory.resolve("windows"));
        String first = writeResult(linux, "linux", "chromium", "checkout-linux", Status.FAILED);
        String second = writeResult(windows, "windows", "chromium", "checkout-windows", Status.PASSED);
        Files.writeString(linux.resolve("shared.txt"), "shared fixture bytes");
        Files.writeString(windows.resolve("shared.txt"), "shared fixture bytes");
        writeContainer(linux, first, "shared.txt");
        writeContainer(windows, second, "shared.txt");
        Path merged = directory.resolve("merged");

        var result = ResultShardMerger.merge(List.of(linux, windows, linux), merged);

        assertEquals(2, result.resultCount());
        assertEquals(2, result.containerCount());
        assertEquals(1, result.attachmentCount());
        assertEquals(merged.toAbsolutePath(), result.outputDirectory());
        assertEquals("shared fixture bytes", Files.readString(merged.resolve("shared.txt")));
        assertEquals(Set.of("linux", "windows"), records(merged, "-result.json").stream()
            .map(record -> label(record, "node")).collect(java.util.stream.Collectors.toSet()));
        for (JsonNode record : records(merged, "-result.json")) {
            assertEquals("ci/" + label(record, "node"), label(record, "source"));
            assertEquals("https://ci.example/source", record.path("links").get(0).path("url").asText());
        }
        for (JsonNode record : records(merged, "-container.json")) {
            String source = record.path("befores").get(0).path("steps").get(0).path("steps").get(0)
                .path("attachments").get(0).path("source").asText();
            assertEquals("shared fixture bytes", Files.readString(merged.resolve(source)));
            assertTrue(Files.exists(merged.resolve(record.path("children").get(0).asText() + "-result.json")));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest(name="{0}")
    @org.junit.jupiter.params.provider.ValueSource(strings={"result conflict", "attachment conflict", "missing attachment",
        "traversal", "absolute", "windows drive", "windows traversal", "UNC", "dangling child", "invalid uuid",
        "type collision", "escaping symlink", "input symlink", "malformed json", "output inside shard",
        "container conflict", "cyclic children", "nested symlink", "directory attachment", "file directory collision", "duplicate json keys"})
    void rejectsInvalidInputBeforePublishingAnything(String fault) throws Exception {
        Path first = Files.createDirectory(directory.resolve("first"));
        Path second = Files.createDirectory(directory.resolve("second"));
        String uuid = writeResult(first, "linux", "chromium", "case", Status.PASSED);
        Path resultFile = first.resolve(uuid + "-result.json");
        String source = "attachment.txt";
        Files.writeString(first.resolve(source), "first bytes");
        writeContainer(first, uuid, source);
        Path output = directory.resolve("merged");
        switch (fault) {
            case "result conflict" -> {
                var record = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(resultFile.toFile());
                record.put("status", "failed");
                JSON.writeValue(second.resolve("copy-result.json").toFile(), record);
            }
            case "attachment conflict" -> {
                String other = writeResult(second, "windows", "chromium", "other", Status.PASSED);
                Files.writeString(second.resolve(source), "different bytes");
                writeContainer(second, other, source);
            }
            case "missing attachment" -> Files.delete(first.resolve(source));
            case "traversal", "absolute", "windows drive", "windows traversal", "UNC" -> {
                Files.writeString(directory.resolve("outside.txt"), "outside bytes");
                String unsafe = switch (fault) {
                    case "traversal" -> "../outside.txt";
                    case "absolute" -> directory.resolve("outside.txt").toString();
                    case "windows drive" -> "C:/outside.txt";
                    case "windows traversal" -> "..\\outside.txt";
                    default -> "\\\\server\\outside.txt";
                };
                writeContainer(second, uuid, unsafe);
            }
            case "dangling child" -> {
                Files.writeString(second.resolve(source), "first bytes");
                writeContainer(second, UUID.randomUUID().toString(), source);
            }
            case "invalid uuid" -> {
                var record = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(resultFile.toFile());
                record.put("uuid", "../escape");
                JSON.writeValue(resultFile.toFile(), record);
            }
            case "type collision" -> new FileSystemResultsWriter(second).write(new TestResultContainer().setUuid(uuid));
            case "escaping symlink" -> {
                Files.delete(first.resolve(source));
                symbolicLink(first.resolve(source), Files.writeString(directory.resolve("outside.txt"), "outside"));
            }
            case "input symlink" -> {
                Files.move(resultFile, directory.resolve("original-result.json"));
                symbolicLink(resultFile, directory.resolve("original-result.json"));
            }
            case "malformed json" -> Files.writeString(resultFile, "{broken");
            case "duplicate json keys" -> Files.writeString(resultFile, "{\"uuid\":\"" + uuid + "\",\"uuid\":\"" + UUID.randomUUID() + "\"}");
            case "container conflict" -> {
                Path container;
                try (var files = Files.list(first)) {
                    container = files.filter(path -> path.toString().endsWith("-container.json")).findFirst().orElseThrow();
                }
                var record = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(container.toFile());
                record.put("name", "conflicting fixture");
                JSON.writeValue(second.resolve("copy-container.json").toFile(), record);
            }
            case "cyclic children" -> {
                String left = UUID.randomUUID().toString(), right = UUID.randomUUID().toString();
                var writer = new FileSystemResultsWriter(second);
                writer.write(new TestResultContainer().setUuid(left).setChildren(List.of(right)));
                writer.write(new TestResultContainer().setUuid(right).setChildren(List.of(left)));
            }
            case "nested symlink" -> {
                symbolicLink(second.resolve("nested"), first);
                writeContainer(second, uuid, "nested/attachment.txt");
            }
            case "directory attachment" -> {
                Files.delete(first.resolve(source));
                Files.createDirectory(first.resolve(source));
            }
            case "file directory collision" -> {
                Files.createDirectory(second.resolve(source));
                Files.writeString(second.resolve(source).resolve("child.txt"), "child bytes");
                writeContainer(second, uuid, source + "/child.txt");
            }
            case "output inside shard" -> output = first.resolve("merged");
            default -> fail("Unknown fault");
        }
        Path target = output;
        assertThrows(java.io.IOException.class, () -> ResultShardMerger.merge(List.of(first, second), target));
        assertFalse(Files.exists(target), "Invalid shards must never publish a partial merged directory");
        try (var files = Files.list(directory)) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().contains(".merging-")));
        }
    }

    @Test void mergesOfficialJunitAdapterShardsWithTheirNodeLabelsAndRuntimeEvidence() throws Exception {
        Map<String, String> previous = new HashMap<>();
        for (String property : List.of("e2e.results.directory", "e2e.allure.shard", "e2e.allure.node", "e2e.allure.source"))
            previous.put(property, System.getProperty(property));
        Path raw = directory.resolve("raw");
        try {
            System.setProperty("e2e.results.directory", raw.toString());
            for (String node : List.of("linux-node", "windows-node")) {
                System.setProperty("e2e.allure.shard", node);
                System.setProperty("e2e.allure.node", node);
                System.setProperty("e2e.allure.source", "ci/" + node);
                var summary = new org.junit.platform.launcher.listeners.SummaryGeneratingListener();
                org.junit.platform.launcher.core.LauncherFactory.create().execute(
                    org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request()
                        .selectors(org.junit.platform.engine.discovery.DiscoverySelectors.selectClass(ReportedCase.class)).build(), summary);
                assertEquals(1, summary.getSummary().getTestsSucceededCount(), summary.getSummary().getFailures().toString());
            }
        } finally {
            previous.forEach((key, value) -> { if (value == null) System.clearProperty(key); else System.setProperty(key, value); });
        }
        List<Path> shards;
        try (var files = Files.walk(raw)) {
            shards = files.filter(path -> path.toString().endsWith("-result.json")).map(Path::getParent).distinct().toList();
        }
        Path merged = directory.resolve("merged");
        assertEquals(2, ResultShardMerger.merge(shards, merged).resultCount());
        for (JsonNode result : records(merged, "-result.json")) {
            assertEquals("ci/" + label(result, "node"), label(result, "source"));
            JsonNode outer = null;
            for (JsonNode step : result.path("steps")) if (step.path("name").asText().equals("outer")) outer = step;
            assertNotNull(outer);
            String source = outer.path("steps").get(0).path("attachments").get(0).path("source").asText();
            assertEquals("runtime bytes", Files.readString(merged.resolve(source)));
        }
    }

    @org.junit.jupiter.api.extension.ExtendWith(dev.e2e.junit.E2eExtension.class)
    public static class ReportedCase {
        @org.junit.jupiter.api.BeforeEach void prepare() {
            io.qameta.allure.Allure.step("fixture step", () -> io.qameta.allure.Allure.addAttachment("fixture", "fixture bytes"));
        }
        @Test @dev.e2e.junit.CaseId("MERGED-JUNIT") void execute() {
            io.qameta.allure.Allure.step("outer", () -> io.qameta.allure.Allure.step("nested", () ->
                io.qameta.allure.Allure.addAttachment("runtime", "runtime bytes")));
        }
    }

    @Test void cliPublishesValidatedResultsAndRealHtmlKeepsRetriesBrowserCasesAndReferences() throws Exception {
        Path linux = Files.createDirectory(directory.resolve("linux"));
        Path windows = Files.createDirectory(directory.resolve("windows"));
        String failed = writeResult(linux, "linux", "chromium", "linux-chromium", Status.FAILED);
        String recovered = writeResult(linux, "linux", "chromium", "linux-chromium", Status.PASSED);
        String firefox = writeResult(linux, "linux", "firefox", "linux-firefox", Status.PASSED);
        String desktop = writeResult(windows, "windows", "none", "windows-desktop", Status.PASSED);
        var later = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(linux.resolve(recovered + "-result.json").toFile());
        later.put("start", 300L).put("stop", 400L);
        later.putObject("custom").put("source", "../not-an-attachment");
        JSON.writeValue(linux.resolve(recovered + "-result.json").toFile(), later);
        Files.copy(linux.resolve(failed + "-result.json"), windows.resolve("reimport-result.json"));
        for (Path shard : List.of(linux, windows)) {
            Files.writeString(shard.resolve("shared.txt"), "shared fixture bytes");
            Files.writeString(shard.resolve("environment.properties"), "node=not-common");
            Files.writeString(shard.resolve("executor.json"), "{not common metadata}");
            Files.createDirectory(shard.resolve("history"));
            Files.writeString(shard.resolve("history/history.json"), "{per-shard history}");
        }
        for (String child : List.of(failed, recovered, firefox)) writeContainer(linux, child, "shared.txt");
        writeContainer(windows, desktop, "shared.txt");
        Path merged = directory.resolve("merged");
        Path mergeLog = directory.resolve("merge.log");
        var mergeCommand = new ArrayList<>(List.of(javaExecutable(), "-cp", System.getProperty("java.class.path"),
            "dev.e2e.allure.ResultShardMerger", merged.toString(), linux.toString(), windows.toString()));
        runProcess(mergeCommand, mergeLog, null);
        assertEquals(4, records(merged, "-result.json").size());
        assertTrue(Files.readString(mergeLog).contains("Merged 4 results"));
        assertFalse(Files.exists(merged.resolve("environment.properties")));
        assertFalse(Files.exists(merged.resolve("executor.json")));
        assertFalse(Files.exists(merged.resolve("history")));
        assertEquals("../not-an-attachment", JSON.readTree(merged.resolve(recovered + "-result.json").toFile())
            .path("custom").path("source").asText());

        String home = System.getProperty("e2e.allure.cli.home");
        assertNotNull(home, "Run :allure:test or set e2e.allure.cli.home to the pinned CLI distribution");
        Path cli = Path.of(home);
        Path report = Path.of("build/allure-merged-report").toAbsolutePath();
        runProcess(List.of(javaExecutable(), "-cp", cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"),
            "io.qameta.allure.CommandLine", "generate", "--clean", "--output", report.toString(), merged.toString()),
            directory.resolve("allure.log"), cli);
        assertTrue(Files.exists(report.resolve("index.html")));
        JsonNode summary = JSON.readTree(report.resolve("widgets/summary.json").toFile());
        assertEquals(3, summary.path("statistic").path("total").asInt(), "A retry shares one logical history; browsers/platforms remain distinct");
        assertEquals(3, summary.path("statistic").path("passed").asInt());
        try (var files = Files.list(report.resolve("data/test-cases"))) {
            List<JsonNode> cases = new ArrayList<>();
            for (Path file : files.toList()) cases.add(JSON.readTree(file.toFile()));
            assertEquals(4, cases.size(), "The failed attempt remains available in HTML");
            assertTrue(cases.stream().anyMatch(value -> value.path("retriesCount").asInt() == 1));
            Set<String> nodes = new HashSet<>();
            int linkedAttachments = 0;
            for (JsonNode value : cases) {
                for (JsonNode label : value.path("labels")) if (label.path("name").asText().equals("node")) nodes.add(label.path("value").asText());
                linkedAttachments += checkHtmlAttachments(value, report.resolve("data/attachments"));
            }
            assertEquals(Set.of("linux", "windows"), nodes);
            assertTrue(linkedAttachments >= 4, "Every case's nested fixture evidence is retained");
        }
    }

    @Test void preservesResultStepsAfterFixturesAndContainerChildGraph() throws Exception {
        Path shard = Files.createDirectory(directory.resolve("shard"));
        String uuid = writeResult(shard, "linux", "chromium", "case", Status.PASSED);
        Files.createDirectory(shard.resolve("evidence"));
        Files.writeString(shard.resolve("evidence/body.txt"), "body evidence");
        Files.writeString(shard.resolve("after.txt"), "cleanup evidence");
        var result = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(shard.resolve(uuid + "-result.json").toFile());
        result.putArray("steps").addObject().putArray("steps").addObject().putArray("attachments")
            .addObject().put("name", "body").put("source", "evidence/body.txt");
        JSON.writeValue(shard.resolve(uuid + "-result.json").toFile(), result);
        String inner = UUID.randomUUID().toString();
        var writer = new FileSystemResultsWriter(shard);
        writer.write(new TestResultContainer().setUuid(inner).setChildren(List.of(uuid))
            .setAfters(List.of(new FixtureResult().setAttachments(List.of(new Attachment().setSource("after.txt"))))));
        writer.write(new TestResultContainer().setUuid(UUID.randomUUID().toString()).setChildren(List.of(inner)));
        Path output = directory.resolve("merged");
        var merged = ResultShardMerger.merge(List.of(shard), output);
        assertEquals(1, merged.resultCount());
        assertEquals(2, merged.containerCount());
        assertEquals(2, merged.attachmentCount());
        assertEquals("body evidence", Files.readString(output.resolve("evidence/body.txt")));
        assertEquals("cleanup evidence", Files.readString(output.resolve("after.txt")));
    }

    @Test void neverOverwritesAnExistingDestination() throws Exception {
        Path shard = Files.createDirectory(directory.resolve("shard"));
        writeResult(shard, "linux", "chromium", "case", Status.PASSED);
        Path output = Files.createDirectory(directory.resolve("merged"));
        Files.writeString(output.resolve("keep.txt"), "previous report");
        assertThrows(java.io.IOException.class, () -> ResultShardMerger.merge(List.of(shard), output));
        assertEquals("previous report", Files.readString(output.resolve("keep.txt")));
    }

    private static int checkHtmlAttachments(JsonNode node, Path root) throws Exception {
        int found = 0;
        if (node.isObject()) {
            if (node.has("source") && node.has("type") && node.path("source").asText().endsWith(".txt")) {
                assertEquals("shared fixture bytes", Files.readString(root.resolve(node.path("source").asText())));
                found++;
            }
            for (JsonNode child : node) found += checkHtmlAttachments(child, root);
        } else if (node.isArray()) for (JsonNode child : node) found += checkHtmlAttachments(child, root);
        return found;
    }

    private static void symbolicLink(Path link, Path target) throws Exception {
        try { Files.createSymbolicLink(link, target); }
        catch (UnsupportedOperationException unsupported) {
            org.junit.jupiter.api.Assumptions.abort("This node does not support symbolic links");
        } catch (java.io.IOException failure) {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"))
                org.junit.jupiter.api.Assumptions.abort("This Windows node cannot create symbolic links");
            throw failure;
        }
    }

    private static String javaExecutable() { return Path.of(System.getProperty("java.home"), "bin", "java").toString(); }

    private static void runProcess(List<String> command, Path log, Path cli) throws Exception {
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        if (cli != null) builder.environment().put("APP_HOME", cli.toString());
        var process = builder.start();
        if (!process.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Report process timed out");
        }
        assertEquals(0, process.exitValue(), Files.readString(log));
    }

    private static String writeResult(Path shard, String node, String browser, String history, Status status) {
        String uuid = UUID.randomUUID().toString();
        new FileSystemResultsWriter(shard).write(new TestResult().setUuid(uuid).setName("checkout")
            .setHistoryId(history).setStatus(status).setStart(100L).setStop(200L)
            .setLabels(List.of(new Label().setName("node").setValue(node),
                new Label().setName("source").setValue("ci/" + node),
                new Label().setName("browser").setValue(browser)))
            .setLinks(List.of(new Link().setName("source").setUrl("https://ci.example/source"))));
        return uuid;
    }

    private static void writeContainer(Path shard, String child, String source) {
        new FileSystemResultsWriter(shard).write(new TestResultContainer().setUuid(UUID.randomUUID().toString())
            .setChildren(List.of(child)).setBefores(List.of(new FixtureResult().setName("prepare")
                .setSteps(List.of(new StepResult().setName("outer").setSteps(List.of(new StepResult().setName("nested")
                    .setAttachments(List.of(new Attachment().setName("fixture").setType("text/plain").setSource(source))))))))));
    }

    private static List<JsonNode> records(Path root, String suffix) throws Exception {
        try (var files = Files.list(root)) {
            List<JsonNode> result = new ArrayList<>();
            for (Path path : files.filter(path -> path.toString().endsWith(suffix)).toList())
                result.add(JSON.readTree(path.toFile()));
            return result;
        }
    }

    private static String label(JsonNode record, String name) {
        for (JsonNode label : record.path("labels")) if (name.equals(label.path("name").asText())) return label.path("value").asText();
        throw new AssertionError("Missing label " + name);
    }
}
