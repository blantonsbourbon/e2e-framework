package dev.e2e.allure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.e2e.core.*;
import dev.e2e.junit.*;
import io.qameta.allure.Allure;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class AllureIntegrationTest {
    @TempDir Path output;
    static Path evidence;
    static final ObjectMapper JSON = new ObjectMapper();

    @Test void oneRealJunitInvocationContainsRuntimeStepsTagsAndPostCloseEvidence() throws Exception {
        evidence = Files.writeString(output.resolve("video.txt"), "finalized after close");
        var results = run(Success.class, "linux-1");
        assertEquals(1, results.size());
        var result = results.get(0);
        assertEquals("passed", result.path("status").asText());
        assertEquals("CHECKOUT-1", label(result, "caseId"));
        assertEquals("linux-1", label(result, "shard"));
        assertEquals("linux-node", label(result, "node"));
        assertEquals("junit", label(result, "source"));
        assertEquals("contract", label(result, "tag"));
        assertEquals("business step", result.path("steps").get(0).path("name").asText());
        assertTrue(result.path("parameters").toString().contains("customer-a"));
        assertFalse(result.toString().contains("NEVER-SERIALIZE"));
        var attachment = result.path("attachments").get(0);
        try (var files = Files.walk(output.resolve("results"))) {
            var actual = files.filter(p -> p.getFileName().toString().equals(attachment.path("source").asText())).findFirst().orElseThrow();
            assertEquals("finalized after close", Files.readString(actual));
        }
        try (var files = Files.list(output.resolve("results"))) {
            assertEquals(0, files.filter(p -> p.getFileName().toString().endsWith("-result.json")).count());
        }
        assertEquals("finished step evidence", result.path("steps").get(0).path("attachments").get(0).path("name").asText());
    }

    @ExtendWith(E2eExtension.class)
    public static class Success {
        @Test @CaseId("CHECKOUT-1") @Tag("contract") void checkout(CaseContext context) throws Exception {
            Allure.parameter("customer", "customer-a");
            Allure.parameter("password", "NEVER-SERIALIZE");
            String[] stepId = new String[1];
            context.step("business step", () -> {
                stepId[0] = Allure.getLifecycle().getCurrentTestCaseOrStep().orElseThrow();
                Allure.step("nested runtime step", step -> { step.parameter("password", "NEVER-SERIALIZE-STEP"); });
            });
            context.evidence(new EvidenceDescription("finished step evidence", "text/plain", "txt", evidence, stepId[0], Map.of()));
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink sink) throws Exception {
                    sink.attach(new EvidenceDescription("video", "text/plain", "txt", evidence, null, Map.of()));
                }
            });
        }
    }

    @Test void mapsActualJunitFailuresAndCleanupDiagnosticsWithoutDuplicatingCases() throws Exception {
        var results = run(Statuses.class, "statuses", 1, 6, 1);
        assertEquals(8, results.size());
        var statuses = new HashMap<String,String>();
        for (var result : results) statuses.put(result.path("name").asText(), result.path("status").asText());
        assertEquals(Map.of("success()", "passed", "assertion()", "failed", "driver()", "broken",
            "protocol()", "broken", "cleanup(CaseContext)", "broken", "assumption()", "skipped",
            "diagnostics(CaseContext)", "failed", "initialization()", "broken"), statuses);
        var diagnostic = results.stream().filter(result -> result.path("name").asText().startsWith("diagnostics")).findFirst().orElseThrow();
        assertEquals("primary assertion", diagnostic.path("statusDetails").path("message").asText());
        assertEquals("Evidence and cleanup diagnostics", diagnostic.path("attachments").get(0).path("name").asText());
        assertTrue(results.stream().anyMatch(result -> label(result, "failurePhase").equals("INITIALIZATION")));
    }
    @ExtendWith(E2eExtension.class)
    public static class Statuses {
        @BeforeEach void initialize(TestInfo info) {
            if (info.getTestMethod().orElseThrow().getName().equals("initialization")) throw new EnvironmentException("startup failed");
        }
        @Test void success() {}
        @Test void assertion() { throw new AssertionError("assertion failed"); }
        @Test void driver() { throw new DriverOperationException("driver failed"); }
        @Test void protocol() { throw new DriverProtocolException("protocol failed"); }
        @Test void initialization() { fail("must never execute"); }
        @Test void assumption() { Assumptions.abort("explicit assumption"); }
        @Test void cleanup(CaseContext context) { registerBrokenCleanup(context); }
        @Test void diagnostics(CaseContext context) { registerBrokenCleanup(context); throw new AssertionError("primary assertion"); }
        void registerBrokenCleanup(CaseContext context) {
            context.scope().registerResource(new ResourceRegistration("broken close", Ownership.FRAMEWORK_OWNED,
                budget -> { throw new IllegalStateException("close diagnostic"); }));
        }
    }
    @Test void laterCompletionSinkFailureRemainsBrokenInTheOfficialResult() throws Exception {
        var result = run(CompletionFailure.class, "completion", 0, 1, 0).get(0);
        assertEquals("broken", result.path("status").asText());
        assertTrue(result.path("statusDetails").path("trace").asText().contains("sink unavailable"));
    }
    public static class CompletionFailure {
        @org.junit.jupiter.api.extension.RegisterExtension
        static final E2eExtension e2e = E2eExtension.builder().listener(new CaseListener() {
            @Override public void completed(CaseResult result) { throw new IllegalStateException("sink unavailable"); }
        }).build();
        @Test void successBeforeCompletion() {}
    }
    @Test void invalidConfigurationStillHasStableIdentityAndBrokenInitializationResult() throws Exception {
        System.setProperty("e2e.web.browser", "INVALID");
        try {
            var result = run(Success.class, "invalid", 0, 1, 0).get(0);
            assertEquals("broken", result.path("status").asText());
            assertEquals("CHECKOUT-1", label(result, "caseId"));
            assertEquals("INITIALIZATION", label(result, "failurePhase"));
        } finally { System.clearProperty("e2e.web.browser"); }
    }
    @Test void parameterHistorySurvivesRunsAndShardsButSeparatesBrowserDimensions() throws Exception {
        var first = run(Parameters.class, "linux-1", 2, 0, 0);
        var second = run(Parameters.class, "linux-2", 2, 0, 0);
        assertEquals(4, second.size());
        var original = new HashMap<String,String>();
        first.forEach(result -> original.put(label(result, "parameterKey"), result.path("historyId").asText()));
        assertEquals(2, new HashSet<>(original.values()).size());
        for (var result : second) assertEquals(original.get(label(result, "parameterKey")), result.path("historyId").asText());
        assertEquals(4, second.stream().map(result -> result.path("uuid").asText()).distinct().count());
        System.setProperty("e2e.web.browser", "firefox");
        try {
            var third = run(Parameters.class, "linux-firefox", 2, 0, 0);
            assertEquals(6, third.size());
            for (var result : third) if (label(result, "browser").equals("FIREFOX"))
                assertNotEquals(original.get(label(result, "parameterKey")), result.path("historyId").asText());
        } finally { System.clearProperty("e2e.web.browser"); }
        validateLinks();
    }
    @ExtendWith(E2eExtension.class)
    public static class Parameters {
        @org.junit.jupiter.params.ParameterizedTest(name="{0}") @CaseId("PARAMETERS-1")
        @org.junit.jupiter.params.provider.ValueSource(strings={"customer-a", "customer-b"})
        void customers(String key, CaseContext context) throws Exception {
            context.step("customer " + key, () -> Allure.parameter("customer", key));
        }
    }
    @Test void measuredRuntimeFactsSurviveCleanupAndVersionChangesDoNotSplitStableHistory() throws Exception {
        RuntimeVersions.browserVersion = "130.4.2";
        var first = run(RuntimeVersions.class, "version-first").get(0);
        assertEquals("130.4.2", label(first, "runtime.browser.version"));
        assertEquals("1.61.0", label(first, "runtime.playwright.version"));
        assertEquals(System.getProperty("os.version"), label(first, "runtime.os.version"));
        RuntimeVersions.browserVersion = "131.1.0";
        var results = run(RuntimeVersions.class, "version-second");
        var second = results.stream().filter(result -> label(result, "shard").equals("version-second")).findFirst().orElseThrow();
        assertEquals("131.1.0", label(second, "runtime.browser.version"));
        assertEquals(first.path("historyId"), second.path("historyId"));
        assertNotEquals(first.path("uuid"), second.path("uuid"));
    }
    @ExtendWith(E2eExtension.class)
    public static class RuntimeVersions {
        static String browserVersion;
        @Test @CaseId("RUNTIME-VERSIONS") void observed(CaseContext context) {
            // A report-neutral adapter uses the same Core boundary; native adapters have their own acceptance.
            context.scope().recordRuntimeFact("browser.version", browserVersion);
            context.scope().recordRuntimeFact("playwright.version", "1.61.0");
            context.scope().registerResource(new ResourceRegistration("runtime fixture", Ownership.FRAMEWORK_OWNED,
                budget -> assertEquals(browserVersion, context.scope().runtimeFacts().get("browser.version"))));
        }
    }
    @Test void containersKeepOnlyChildrenPresentInEachConfiguredResultsDirectory() throws Exception {
        SplitDirectories.base = output.resolve("results");
        var results = run(SplitDirectories.class, "split", 2, 0, 0);
        assertEquals(2, results.size());
        try (var files = Files.walk(output.resolve("results"))) {
            assertEquals(2, files.filter(path -> path.toString().endsWith("-result.json")).map(Path::getParent).distinct().count());
        }
        try (var files = Files.walk(output.resolve("results"))) {
            var names = files.filter(Files::isRegularFile).map(path -> path.getFileName().toString()).toList();
            assertEquals(names.size(), new HashSet<>(names).size(), "Merged shard filenames must never collide");
        }
        validateLinks();
    }
    public static class SplitDirectories {
        static Path base;
        @org.junit.jupiter.api.extension.RegisterExtension
        final E2eExtension e2e = E2eExtension.builder()
            .overrides(Map.of("results.directory", base.resolve(UUID.randomUUID().toString()))).build();
        @Test void first(CaseContext context) { assertNotNull(context); }
        @Test void second(CaseContext context) { assertNotNull(context); }
    }
    @Test void concurrentCasesRetainTheirOwnStepsAndAttachmentBytes() throws Exception {
        Parallel.barrier = new java.util.concurrent.CyclicBarrier(2);
        var results = run(Parallel.class, "parallel", 2, 0, 0);
        assertEquals(2, results.size());
        for (var result : results) {
            String key = label(result, "parameterKey");
            assertEquals("step " + key, result.path("steps").get(0).path("name").asText());
            String source = result.path("attachments").get(0).path("source").asText();
            try (var files = Files.walk(output.resolve("results"))) {
                var file = files.filter(path -> path.getFileName().toString().equals(source)).findFirst().orElseThrow();
                assertEquals(key, Files.readString(file));
            }
        }
        validateLinks();
    }
    @ExtendWith(E2eExtension.class)
    @org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT)
    public static class Parallel {
        static java.util.concurrent.CyclicBarrier barrier;
        @org.junit.jupiter.params.ParameterizedTest(name="{0}") @CaseId("PARALLEL-1")
        @org.junit.jupiter.params.provider.ValueSource(strings={"first", "second"})
        void isolated(String key, CaseContext context) throws Exception {
            barrier.await(5, TimeUnit.SECONDS);
            var file = Files.createTempFile(context.config().get(ConfigKeys.RESULTS_DIRECTORY).getParent(), key, ".txt");
            try {
                Files.writeString(file, key);
                context.step("step " + key, () -> Allure.parameter("customer", key));
                context.evidence(new EvidenceDescription("case evidence", "text/plain", "txt", file, null, Map.of()));
            } finally { Files.deleteIfExists(file); }
        }
    }
    @Test void pinnedAllureCliGeneratesHtmlFromTheActualAdapterResults() throws Exception {
        evidence = Files.writeString(output.resolve("video.txt"), "finalized after close");
        run(Success.class, "html");
        String home = System.getProperty("e2e.allure.cli.home");
        assertNotNull(home, "Run :allure:test to resolve the pinned CLI, or set e2e.allure.cli.home for offline verification");
        Path cli = Path.of(home);
        Path report = Path.of("build/allure-integration-report").toAbsolutePath();
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"),
            "io.qameta.allure.CommandLine", "generate", "--clean", "--output", report.toString()));
        try (var files = Files.walk(output.resolve("results"))) {
            files.filter(p -> p.toString().endsWith("-result.json")).map(Path::getParent).distinct()
                .forEach(directory -> command.add(directory.toString()));
        }
        Path log = output.resolve("generate.log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("APP_HOME", cli.toString());
        var process = builder.start();
        if (!process.waitFor(90, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Allure HTML generation timed out"); }
        assertEquals(0, process.exitValue(), Files.readString(log));
        assertTrue(Files.readString(report.resolve("index.html")).contains("Allure"));
        var summary = JSON.readTree(report.resolve("widgets/summary.json").toFile());
        assertEquals(1, summary.path("statistic").path("passed").asInt());
        assertEquals(1, summary.path("statistic").path("total").asInt());
        validateLinks();
    }
    void validateLinks() throws Exception {
        try (var files = Files.walk(output.resolve("results"))) {
            for (var file : files.filter(p -> p.toString().endsWith("-result.json") || p.toString().endsWith("-container.json")).toList()) {
                var node = JSON.readTree(file.toFile());
                for (var source : node.findValues("source")) assertTrue(Files.isRegularFile(file.getParent().resolve(source.asText())), source.asText());
                for (var child : node.path("children")) assertTrue(Files.isRegularFile(file.getParent().resolve(child.asText() + "-result.json")), child.asText());
            }
        }
    }
    List<JsonNode> run(Class<?> fixture, String shard) throws Exception { return run(fixture, shard, 1, 0, 0); }
    List<JsonNode> run(Class<?> fixture, String shard, long passed, long failed, long skipped) throws Exception {
        var previous = new HashMap<String,String>();
        Map.of("e2e.results.directory", output.resolve("results").toString(), "e2e.sensitive.parameters", "password",
            "e2e.allure.shard", shard, "e2e.allure.node", "linux-node", "e2e.allure.source", "junit").forEach((key, value) -> {
                previous.put(key, System.getProperty(key)); System.setProperty(key, value);
            });
        try {
            var summary = new SummaryGeneratingListener();
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(fixture))
                .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
                .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2").build(), summary);
            assertEquals(passed, summary.getSummary().getTestsSucceededCount(), summary.getSummary().getFailures().toString());
            assertEquals(failed, summary.getSummary().getTestsFailedCount());
            assertEquals(skipped, summary.getSummary().getTestsAbortedCount());
        } finally {
            previous.forEach((key, value) -> { if (value == null) System.clearProperty(key); else System.setProperty(key, value); });
        }
        try (var files = Files.walk(output.resolve("results"))) {
            var results = new ArrayList<JsonNode>();
            for (var file : files.filter(p -> p.toString().endsWith("-result.json")).toList()) results.add(JSON.readTree(file.toFile()));
            return results;
        }
    }
    static String label(JsonNode result, String name) {
        for (var label : result.path("labels")) if (label.path("name").asText().equals(name)) return label.path("value").asText();
        return "";
    }
}
