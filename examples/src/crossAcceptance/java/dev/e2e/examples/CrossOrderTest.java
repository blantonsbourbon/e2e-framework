package dev.e2e.examples;

import com.fasterxml.jackson.databind.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Real mixed acceptance. Only the outer launcher is discovered; nested faults are intentional. */
@Tag("cross-acceptance")
class CrossOrderTest {
    @Test @CaseId("CROSS-ORDER-REPORT")
    void webOrderReachesNativeUiInOneCaseWithFailureEvidenceAndHtml() throws Exception {
        Path results = Path.of(System.getProperty("e2e.results.directory", "build/allure-results"))
                .resolve("examples-fixtures/cross-order").resolve(UUID.randomUUID().toString()).toAbsolutePath();
        String previous = System.getProperty("e2e.results.directory");
        var summary = new SummaryGeneratingListener();
        System.setProperty("e2e.results.directory", results.toString());
        try {
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(OrderCases.class)).build(), summary);
        } finally {
            if (previous == null) System.clearProperty("e2e.results.directory");
            else System.setProperty("e2e.results.directory", previous);
        }
        Files.createDirectories(results);
        try (var log = new java.io.PrintWriter(Files.newBufferedWriter(results.resolve("fixture-failures.txt")))) {
            summary.getSummary().printFailuresTo(log);
        }
        assertEquals(1, summary.getSummary().getTestsSucceededCount(),
                "Requires a real Windows + browser pass; inspect " + results.resolve("fixture-failures.txt"));
        assertEquals(2, summary.getSummary().getTestsFailedCount());
        assertEquals(0, summary.getSummary().getTestsSkippedCount());
        assertEquals(0, summary.getSummary().getTestsAbortedCount(), "Selected cross-end cases must fail on unsupported nodes");
        var cases = new HashMap<String,JsonNode>();
        var shards = new LinkedHashSet<Path>();
        try (var files = Files.walk(results)) {
            for (var file : files.filter(p -> p.toString().endsWith("-result.json")).toList()) {
                var result = new ObjectMapper().readTree(file.toFile());
                assertEquals("CROSS-ORDER-IMPORT", label(result, "caseId"));
                assertEquals("CROSS_PLATFORM", label(result, "target"));
                String key = label(result, "parameterKey");
                assertNull(cases.put(key, result), "One logical result per stable parameter");
                var steps = result.path("steps");
                assertEquals(OrderWebPage.WEB_STEP, steps.get(0).path("name").asText());
                assertEquals(key.equals("web-failure") ? 1 : 2, steps.size());
                if (steps.size() == 2) assertEquals(OrderWebPage.DESKTOP_STEP, steps.get(1).path("name").asText());
                if (key.equals("order-001")) {
                    assertEquals("passed", result.path("status").asText());
                } else {
                    assertEquals("failed", result.path("status").asText());
                    assertEquals("failed", steps.get(key.equals("web-failure") ? 0 : 1).path("status").asText());
                    assertTrue(result.path("statusDetails").path("message").asText().contains("intentional " + key));
                    assertTrue(attachmentNames(result).contains("Web page URL"), "Real Web diagnostics stay in this invocation");
                    if (key.equals("desktop-failure"))
                        assertTrue(attachmentNames(result).contains("Desktop UIA snapshot"), "Real native diagnostics are required");
                }
                for (var source : result.findValues("source"))
                    assertTrue(Files.isRegularFile(file.getParent().resolve(source.asText())), source.asText());
                shards.add(file.getParent());
            }
        }
        assertEquals(Set.of("order-001", "web-failure", "desktop-failure"), cases.keySet());
        assertEquals(3, cases.values().stream().map(r -> r.path("historyId").asText()).distinct().count());
        generateHtml(results, shards);
    }

    private static Set<String> attachmentNames(JsonNode result) {
        var names = new HashSet<String>();
        for (var attachment : result.path("attachments")) names.add(attachment.path("name").asText());
        for (var step : result.path("steps")) names.addAll(attachmentNames(step));
        return names;
    }
    private static String label(JsonNode result, String name) {
        for (var label : result.path("labels"))
            if (name.equals(label.path("name").asText())) return label.path("value").asText();
        return "";
    }
    private static void generateHtml(Path results, Set<Path> shards) throws Exception {
        Path cli = Path.of(Objects.requireNonNull(System.getProperty("e2e.allure.cli.home"), "Configure pinned Allure CLI 2.34.1"));
        Path report = Path.of("build/cross-report-acceptance/html").toAbsolutePath();
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                cli.resolve("lib") + java.io.File.separator + "*" + java.io.File.pathSeparator + cli.resolve("lib/config"), "io.qameta.allure.CommandLine",
                "generate", "--clean", "--output", report.toString()));
        shards.forEach(shard -> command.add(shard.toString()));
        Path log = results.resolve("html-generation.log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("APP_HOME", cli.toString());
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Allure HTML generation timed out");
        }
        assertEquals(0, process.exitValue(), () -> "Inspect " + log);
        assertTrue(Files.readString(report.resolve("index.html")).contains("Allure"));
        var statistics = new ObjectMapper().readTree(report.resolve("widgets/summary.json").toFile()).path("statistic");
        assertEquals(3, statistics.path("total").asInt());
        assertEquals(1, statistics.path("passed").asInt());
        assertEquals(2, statistics.path("failed").asInt());
    }

    /** Consumer case: select order-001 for the success scenario; other keys exercise real UI failures. */
    public static class OrderCases {
        @TempDir Path temporary;
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder().overrides(options()).build();
        private static Map<String,Object> options() {
            var options = OrderWebPage.browserOptions();
            options.put("run.target", "cross_platform");
            return options;
        }
        @ParameterizedTest(name = "{0}") @CaseId("CROSS-ORDER-IMPORT")
        @ValueSource(strings = {"order-001", "web-failure", "desktop-failure"})
        void transfersTheBrowserDownloadToNativeUi(String key, CaseContext context) throws Exception {
            // Providers preflight before this method, so the Desktop lease already covers the Web step.
            OrderWebPage.BusinessOrder[] generated = new OrderWebPage.BusinessOrder[1];
            context.step(OrderWebPage.WEB_STEP, () -> {
                generated[0] = OrderWebPage.generate(context, temporary.resolve("order.json"), "ORDER-001", "Ada");
                assertEquals("ORDER-001", generated[0].orderId());
                assertEquals("Ada", generated[0].customer());
                if (key.equals("web-failure")) fail("intentional web-failure after real browser export");
            });
            context.step(OrderWebPage.DESKTOP_STEP, () -> {
                var order = generated[0];
                var fixture = WindowsFixtureWindow.launch(context);
                fixture.importOrder(order.file(), order.orderId(), order.customer());
                fixture.result().expectValue("Imported:ORDER-001:Ada");
                if (key.equals("desktop-failure"))
                    assertEquals("Imported:ORDER-001:Grace", fixture.result().value(), "intentional desktop-failure after real native import");
            });
        }
    }
}
