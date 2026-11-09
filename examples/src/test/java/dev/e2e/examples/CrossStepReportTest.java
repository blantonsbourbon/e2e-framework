package dev.e2e.examples;

import com.fasterxml.jackson.databind.*;
import dev.e2e.core.*;
import dev.e2e.junit.*;
import dev.e2e.web.WebSession;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Reporting-only lifecycle fixtures: these do not run or certify either native UI. */
class CrossStepReportTest {
    @TempDir Path temporary;
    @Test void orderedStepsAndFailuresRemainInOneCasePerStableParameter() throws Exception {
        Path results = temporary.resolve("results");
        String previous = System.getProperty("e2e.results.directory");
        var summary = new SummaryGeneratingListener();
        System.setProperty("e2e.results.directory", results.toString());
        try {
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(LifecycleCases.class)).build(), summary);
        } finally {
            if (previous == null) System.clearProperty("e2e.results.directory");
            else System.setProperty("e2e.results.directory", previous);
        }
        assertEquals(1, summary.getSummary().getTestsSucceededCount());
        assertEquals(2, summary.getSummary().getTestsFailedCount());
        assertEquals(0, summary.getSummary().getTestsSkippedCount());
        assertEquals(0, summary.getSummary().getTestsAbortedCount());
        var cases = new ArrayList<JsonNode>();
        try (var files = Files.walk(results)) {
            for (var file : files.filter(p -> p.toString().endsWith("-result.json")).toList()) {
                var result = new ObjectMapper().readTree(file.toFile());
                cases.add(result);
                assertEquals("ORDER-STEP-LIFECYCLE", label(result, "caseId"));
                String key = label(result, "parameterKey");
                var steps = result.path("steps");
                assertEquals(OrderWebPage.WEB_STEP, steps.get(0).path("name").asText());
                assertEquals(key.equals("web-failure") ? 1 : 2, steps.size());
                if (steps.size() == 2) assertEquals(OrderWebPage.DESKTOP_STEP, steps.get(1).path("name").asText());
                assertTrue(result.path("attachments").isEmpty());
                if (key.equals("pass")) {
                    assertEquals("passed", result.path("status").asText());
                } else {
                    assertEquals("failed", result.path("status").asText());
                    int failedIndex = key.equals("web-failure") ? 0 : 1;
                    assertEquals("failed", steps.get(failedIndex).path("status").asText());
                    var attachments = steps.get(failedIndex).path("attachments");
                    assertEquals(1, attachments.size());
                    assertEquals("lifecycle diagnostic " + key, Files.readString(file.getParent()
                            .resolve(attachments.get(0).path("source").asText())));
                    if (failedIndex == 1) assertTrue(steps.get(0).path("attachments").isEmpty());
                }
                for (var source : result.findValues("source"))
                    assertTrue(Files.isRegularFile(file.getParent().resolve(source.asText())));
            }
        }
        assertEquals(3, cases.size(), "One result per invocation, never one per end");
        assertEquals(Set.of("pass", "web-failure", "desktop-failure"),
                new HashSet<>(cases.stream().map(r -> label(r, "parameterKey")).toList()));
        assertEquals(3, cases.stream().map(r -> r.path("historyId").asText()).distinct().count());
    }
    private static String label(JsonNode result, String name) {
        for (var label : result.path("labels"))
            if (name.equals(label.path("name").asText())) return label.path("value").asText();
        return "";
    }
    public static class LifecycleCases {
        private String failedStep;
        @TempDir Path temporary;
        @RegisterExtension final E2eExtension e2e = E2eExtension.builder()
                .overrides(Map.of("run.target", "web"))
                .listener(new CaseListener() {
                    @Override public void finished(StepDescription step, Throwable failure) {
                        if (failure != null) failedStep = step.id();
                    }
                }).build();
        @ParameterizedTest(name = "{0}") @CaseId("ORDER-STEP-LIFECYCLE")
        @ValueSource(strings = {"pass", "web-failure", "desktop-failure"})
        void reportingOnly(String key, CaseContext context) throws Exception {
            assertTrue(context.scope().find(WebSession.class).isEmpty(), "No browser in lifecycle fixture");
            Path diagnostic = Files.writeString(temporary.resolve("diagnostic.txt"), "lifecycle diagnostic " + key);
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void beforeCleanup(CaseScope scope, Throwable failure,
                                                     TimeoutBudget budget, EvidenceSink sink) throws Exception {
                    if (failure != null) sink.attach(new EvidenceDescription("lifecycle diagnostic", "text/plain",
                            "txt", diagnostic, failedStep, Map.of()));
                }
            });
            context.step(OrderWebPage.WEB_STEP, () -> {
                if (key.equals("web-failure")) fail("intentional Web-step lifecycle failure");
            });
            context.step(OrderWebPage.DESKTOP_STEP, () -> {
                if (key.equals("desktop-failure")) fail("intentional Desktop-step lifecycle failure");
            });
        }
    }
}
