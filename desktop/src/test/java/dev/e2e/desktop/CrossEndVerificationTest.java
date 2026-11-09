package dev.e2e.desktop;

import dev.e2e.allure.E2eAllure;
import dev.e2e.desktop.fixtures.CrossEndCases;
import dev.e2e.desktop.json.Json;
import dev.e2e.junit.CaseResult;
import dev.e2e.junit.CaseResultListener;
import dev.e2e.junit.CaseResults;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ticket #12 (acceptance A8) verification: runs the cross-end fixture cases
 * ({@code dev.e2e.desktop.fixtures.CrossEndCases}) through the REAL JUnit
 * Platform with the full consumer wiring — service-loaded
 * {@code E2eExtension}, {@code WebExtension} (real Chromium),
 * {@code DesktopExtension} (fake agent-desktop), {@code AllureE2eExtension}
 * and the official Allure JUnit adapter.
 *
 * <p>Assertions cover case outcomes AND the RAW Allure {@code
 * *-result.json} files: one logical case per method, ordered Web→Desktop
 * steps on the passing case, and failure evidence attached to the correct
 * step/case for both failure directions. On Linux this verifies the
 * complete mixed-end path; real Windows UIA verification is deferred
 * (ticket #11 pattern).
 */
class CrossEndVerificationTest {

    @TempDir
    static Path tempDir;

    private static Path resultsDir;

    @BeforeAll
    static void installFakeDesktop() throws IOException {
        FakeDesktopEnvironment.install();
        resultsDir = Files.createDirectories(
                tempDir.resolve("allure-results"));
    }

    @AfterAll
    static void uninstallFakeDesktop() {
        E2eAllure.resetForTesting();
        FakeDesktopEnvironment.uninstall();
    }

    private record Run(TestExecutionSummary summary, List<CaseResult> results) {
    }

    private static Run runClasses(Path allureDir, Class<?>... classes) {
        E2eAllure.useResultsDirectory(allureDir);
        E2eAllure.install();

        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(Stream.of(classes)
                        .map(DiscoverySelectors::selectClass).toList())
                .configurationParameter(
                        "junit.jupiter.extensions.autodetection.enabled", "true")
                .build();

        List<CaseResult> results = new CopyOnWriteArrayList<>();
        CaseResultListener listener = results::add;
        CaseResults.addListener(listener);
        try {
            Launcher launcher = LauncherFactory.create();
            SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
            launcher.execute(request, summaryListener);
            return new Run(summaryListener.getSummary(), List.copyOf(results));
        } finally {
            CaseResults.removeListener(listener);
        }
    }

    // ================================================================ A8

    @Test
    void crossEndChainPassesAndProducesSingleOrderedAllureCase() {
        Run run = runClasses(resultsDir, CrossEndCases.class);

        assertEquals(1, run.summary().getTestsSucceededCount(),
                "exactly the happy-path case must pass: " + failures(run.summary()));
        assertEquals(2, run.summary().getTestsFailedCount(),
                "the two deliberate failure variants must fail: "
                        + run.summary());
        assertEquals(0, run.summary().getTestsAbortedCount());
        assertEquals(0, run.summary().getTestsSkippedCount());

        // Framework result channel: one CaseResult per attempt.
        assertEquals(3, run.results().size());
        for (CaseResult r : run.results()) {
            switch (r.caseId()) {
                case "crossend.web-to-desktop" -> {
                    assertEquals(CaseResult.Outcome.PASSED, r.outcome(),
                            "happy path outcome");
                    assertNull(r.phase());
                }
                case "crossend.web-half-failure",
                     "crossend.desktop-half-failure" -> {
                    assertEquals(CaseResult.Outcome.FAILED, r.outcome(),
                            "failure variant " + r.caseId() + " outcome");
                    assertEquals(CaseResult.FailurePhase.BODY, r.phase(),
                            "failure variant " + r.caseId() + " phase");
                }
                default -> fail("unexpected case id " + r.caseId());
            }
        }

        // Raw Allure: exactly one *-result.json per case.
        List<Path> files = resultFiles(resultsDir);
        assertEquals(3, files.size(),
                "expected 3 allure result files in " + resultsDir);

        // ---- passing case: ONE logical case, ordered web→desktop steps ----
        Map<String, Object> pass = resultJson(resultsDir,
                "webGeneratesDataDesktopConsumesAndDisplays");
        assertEquals("passed", Json.str(pass, "status"));
        List<String> stepNames = topLevelStepNames(pass);
        assertEquals(List.of(
                "web-create-business-record",
                "desktop-launch-fixture-app",
                "desktop-consume-web-data",
                "desktop-verify-displayed-value"),
                stepNames, "mixed case must keep ordered web→desktop steps");
        // The web-generated business value really flowed: the desktop step
        // parameters/evidence reference the same chain (verified functionally
        // by the case body; here we additionally require the desktop verify
        // step to be present and passed).
        assertStepStatus(pass, "desktop-verify-displayed-value", "passed");

        // ---- web-half failure: evidence on the WEB step, no desktop ----
        Map<String, Object> webFail = resultJson(resultsDir,
                "webHalfFailureAttachesEvidenceToWebStep");
        assertEquals("failed", Json.str(webFail, "status"),
                "web assertion failure must report 'failed', not 'broken'");
        Map<String, Object> webStep = findStep(webFail,
                "web-verify-record-page");
        assertNotNull(webStep, "web failure step missing");
        assertEquals("failed", Json.str(webStep, "status"));
        assertStepAttachments(webStep, "web-step-evidence.txt");
        // Web failure-evidence hook artifacts exist at case level.
        assertCaseAttachments(webFail, "failure-screenshot.png",
                "failure-page-url.txt", "failure-console.log");
        // No desktop step ever ran and no desktop session evidence exists.
        assertNull(findStep(webFail, "desktop-launch-fixture-app"),
                "desktop steps must not run after a web-half failure");
        assertFalse(JsonText.of(webFail).contains("desktop-actions.log"),
                "no desktop session → no desktop failure evidence");

        // ---- desktop-half failure: evidence on the DESKTOP step ----
        Map<String, Object> deskFail = resultJson(resultsDir,
                "desktopHalfFailureAttachesEvidenceToDesktopStep");
        assertEquals("failed", Json.str(deskFail, "status"));
        // The web half passed BEFORE the desktop failure.
        assertStepStatus(deskFail, "web-create-business-record", "passed");
        assertStepStatus(deskFail, "desktop-consume-web-data", "passed");
        Map<String, Object> deskStep = findStep(deskFail,
                "desktop-verify-displayed-value");
        assertNotNull(deskStep, "desktop failure step missing");
        assertEquals("failed", Json.str(deskStep, "status"));
        assertStepAttachments(deskStep, "desktop-step-evidence.txt");
        // Desktop failure-evidence hook artifacts exist at case level.
        assertCaseAttachments(deskFail, "desktop-actions.log",
                "desktop-stderr.log");
        assertAttachmentsPresent(deskFail, resultsDir);
        assertAttachmentsPresent(webFail, resultsDir);
        assertAttachmentsPresent(pass, resultsDir);
    }

    // ================================================================ helpers

    private static List<Path> resultFiles(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith("-result.json"))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, Object> resultJson(Path dir, String methodName) {
        return resultFiles(dir).stream()
                .map(CrossEndVerificationTest::resultJson)
                .filter(j -> {
                    String n = Json.str(j, "name");
                    return n != null && (n.equals(methodName)
                            || n.startsWith(methodName + "("));
                })
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "no allure result for case " + methodName));
    }

    private static Map<String, Object> resultJson(Path file) {
        try {
            return Json.parseObject(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Top-level step names in document order. */
    private static List<String> topLevelStepNames(Map<String, Object> json) {
        List<String> names = new ArrayList<>();
        Object steps = json.get("steps");
        if (steps instanceof List<?> list) {
            for (Object s : list) {
                if (s instanceof Map<?, ?> m && m.get("name") != null) {
                    names.add(String.valueOf(m.get("name")));
                }
            }
        }
        return names;
    }

    /** Depth-first search for a step by name; returns its map or null. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> findStep(Map<String, Object> json,
                                                String name) {
        return findStepIn(json.get("steps"), name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findStepIn(Object steps, String name) {
        if (!(steps instanceof List)) {
            return null;
        }
        for (Object s : (List<Object>) steps) {
            if (s instanceof Map<?, ?> m) {
                if (name.equals(String.valueOf(m.get("name")))) {
                    return (Map<String, Object>) m;
                }
                Map<String, Object> nested = findStepIn(m.get("steps"), name);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static void assertStepStatus(Map<String, Object> json,
                                         String stepName, String status) {
        Map<String, Object> step = findStep(json, stepName);
        assertNotNull(step, "missing step '" + stepName + "'");
        assertEquals(status, Json.str(step, "status"),
                "step '" + stepName + "' status");
    }

    /** Attachment names directly on a step result. */
    private static void assertStepAttachments(Map<String, Object> step,
                                              String... expectedNames) {
        List<String> names = new ArrayList<>();
        Object attachments = step.get("attachments");
        if (attachments instanceof List<?> list) {
            for (Object a : list) {
                if (a instanceof Map<?, ?> m && m.get("name") != null) {
                    names.add(String.valueOf(m.get("name")));
                }
            }
        }
        for (String expected : expectedNames) {
            assertTrue(names.contains(expected),
                    "step attachments " + names + " missing '" + expected + "'");
        }
    }

    /** Attachment names on the test-case result itself. */
    private static void assertCaseAttachments(Map<String, Object> json,
                                              String... expectedNames) {
        List<String> names = new ArrayList<>();
        Object attachments = json.get("attachments");
        if (attachments instanceof List<?> list) {
            for (Object a : list) {
                if (a instanceof Map<?, ?> m && m.get("name") != null) {
                    names.add(String.valueOf(m.get("name")));
                }
            }
        }
        for (String expected : expectedNames) {
            assertTrue(names.contains(expected),
                    "case attachments " + names + " missing '" + expected + "'");
        }
    }

    /** Every attachment source referenced anywhere must exist on disk. */
    private static void assertAttachmentsPresent(Map<String, Object> json,
                                                 Path dir) {
        List<Object> attachments = new ArrayList<>();
        collectAttachments(json.get("attachments"), attachments);
        collectStepAttachments(json.get("steps"), attachments);
        for (Object a : attachments) {
            if (!(a instanceof Map<?, ?> m)) {
                continue;
            }
            Object source = m.get("source");
            if (source == null) {
                continue;
            }
            assertTrue(Files.exists(dir.resolve(String.valueOf(source))),
                    "attachment '" + source + "' missing under " + dir);
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectAttachments(Object attachments,
                                           List<Object> out) {
        if (attachments instanceof List) {
            out.addAll((List<Object>) attachments);
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectStepAttachments(Object steps, List<Object> out) {
        if (!(steps instanceof List)) {
            return;
        }
        for (Object s : (List<Object>) steps) {
            if (s instanceof Map<?, ?> m) {
                collectAttachments(m.get("attachments"), out);
                collectStepAttachments(m.get("steps"), out);
            }
        }
    }

    private static String failures(TestExecutionSummary summary) {
        StringBuilder sb = new StringBuilder();
        summary.getFailures().forEach(f -> sb.append(f.getTestIdentifier()
                .getDisplayName()).append(": ").append(f.getException())
                .append('\n'));
        return sb.toString();
    }

    /** Tiny JSON text helper for substring checks on nested structures. */
    private static final class JsonText {
        private final String text;

        private JsonText(String text) {
            this.text = text;
        }

        static String of(Map<String, Object> json) {
            StringBuilder sb = new StringBuilder();
            append(sb, json);
            return sb.toString();
        }

        private static void append(StringBuilder sb, Object v) {
            if (v instanceof Map<?, ?> m) {
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    append(sb, e.getKey());
                    append(sb, e.getValue());
                }
            } else if (v instanceof List<?> l) {
                for (Object o : l) {
                    append(sb, o);
                }
            } else {
                sb.append(v).append('\n');
            }
        }
    }
}
