package dev.e2e.examples;

import com.fasterxml.jackson.databind.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Selected native acceptance must fail on unsupported nodes, including inside nested launchers. */
@Tag("desktop")
class DesktopReportTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test @CaseId("DESKTOP-FIXTURE-REPORT")
    void nativeBusinessPassAndAssertionFailureProduceRealResultsAndHtml() throws Exception {
        Path results = Path.of(System.getProperty("e2e.results.directory", "build/allure-results"))
                .resolve("examples-fixtures/desktop").resolve(UUID.randomUUID().toString()).toAbsolutePath();
        String previous = System.getProperty("e2e.results.directory");
        var summary = new SummaryGeneratingListener();
        System.setProperty("e2e.results.directory", results.toString());
        try {
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(ReportCases.class)).build(), summary);
        } finally {
            if (previous == null) System.clearProperty("e2e.results.directory");
            else System.setProperty("e2e.results.directory", previous);
        }
        Files.createDirectories(results);
        try (var log = new java.io.PrintWriter(Files.newBufferedWriter(results.resolve("fixture-failures.txt")))) {
            summary.getSummary().printFailuresTo(log);
        }
        assertEquals(1, summary.getSummary().getTestsSucceededCount(), "Native acceptance requires a real Windows pass; inspect fixture-failures.txt");
        assertEquals(1, summary.getSummary().getTestsFailedCount());
        assertEquals(0, summary.getSummary().getTestsAbortedCount(), "Selected Desktop never skips");
        var cases = new ArrayList<JsonNode>();
        var shards = new LinkedHashSet<Path>();
        try (var files = Files.walk(results)) {
            for (Path file : files.filter(p -> p.toString().endsWith("-result.json")).toList()) {
                var result = JSON.readTree(file.toFile());
                for (var source : result.findValues("source"))
                    assertTrue(Files.isRegularFile(file.getParent().resolve(source.asText())), source.asText());
                cases.add(result);
                shards.add(file.getParent());
            }
        }
        assertEquals(2, cases.size());
        assertEquals("passed", byId(cases, "DESKTOP-REPORT-PASS").path("status").asText());
        var failed = byId(cases, "DESKTOP-REPORT-FAIL");
        assertEquals("failed", failed.path("status").asText());
        assertTrue(failed.path("statusDetails").path("message").asText().contains("intentional native result mismatch"));
        for (var result : cases) {
            assertFalse(result.path("steps").isEmpty());
            boolean desktopTarget = false;
            for (var label : result.path("labels"))
                if (label.path("name").asText().equals("target") && label.path("value").asText().equals("DESKTOP")) desktopTarget = true;
            assertTrue(desktopTarget, "Native result must retain its selected target label");
        }
        Path cli = Path.of(Objects.requireNonNull(System.getProperty("e2e.allure.cli.home"), "Configure the pinned Allure CLI 2.34.1"));
        Path report = Path.of("build/desktop-report-acceptance/html").toAbsolutePath();
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"), "io.qameta.allure.CommandLine",
                "generate", "--clean", "--output", report.toString()));
        shards.forEach(path -> command.add(path.toString()));
        Path generationLog = results.resolve("html-generation.log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(generationLog.toFile());
        builder.environment().put("APP_HOME", cli.toString());
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Allure HTML generation timed out");
        }
        assertEquals(0, process.exitValue(), () -> "Inspect " + generationLog);
        assertTrue(Files.readString(report.resolve("index.html")).contains("Allure"));
        var statistics = JSON.readTree(report.resolve("widgets/summary.json").toFile()).path("statistic");
        assertEquals(2, statistics.path("total").asInt());
        assertEquals(1, statistics.path("passed").asInt());
        assertEquals(1, statistics.path("failed").asInt());
    }
    private static JsonNode byId(List<JsonNode> cases, String id) {
        return cases.stream().filter(result -> {
            for (var label : result.path("labels"))
                if (label.path("name").asText().equals("caseId") && label.path("value").asText().equals(id)) return true;
            return false;
        }).findFirst().orElseThrow(() -> new AssertionError("Missing result " + id));
    }
    public static class ReportCases {
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(Map.of("run.target", "desktop")).build();
        @Test @CaseId("DESKTOP-REPORT-PASS")
        void savesNativeBusinessState(CaseContext context) throws Exception { save(context); }
        @Test @CaseId("DESKTOP-REPORT-FAIL")
        void nativeAssertionFailureIsFailed(CaseContext context) throws Exception {
            var fixture = save(context);
            assertEquals("Saved:Grace", fixture.result().value(), "intentional native result mismatch");
        }
        private static WindowsFixtureWindow save(CaseContext context) throws Exception {
            var fixture = WindowsFixtureWindow.launch(context);
            context.step("save customer in native fixture", () -> fixture.saveCustomer("Ada"));
            return fixture;
        }
    }
}
