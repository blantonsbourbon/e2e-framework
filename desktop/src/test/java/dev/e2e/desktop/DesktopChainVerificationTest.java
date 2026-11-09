package dev.e2e.desktop;

import dev.e2e.allure.E2eAllure;
import dev.e2e.desktop.fixtures.DesktopChainCases;
import dev.e2e.desktop.fixtures.DesktopUnsupportedCases;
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
 * Ticket #11 verification: runs the consumer-facing desktop fixture cases
 * ({@code dev.e2e.desktop.fixtures.*}) through the REAL JUnit Platform with
 * the full consumer wiring — service-loaded {@code E2eExtension},
 * {@code DesktopExtension}, {@code AllureE2eExtension}, the official Allure
 * JUnit adapter and the Allure platform listener — against
 * {@link FakeDesktopEnvironment}'s fake agent-desktop binary.
 *
 * <p>Assertions cover both the case outcomes ({@link CaseResult}s) and the
 * RAW Allure {@code *-result.json} files: statuses, business steps and
 * attachment references. On Linux this verifies the complete framework path
 * (session → mutex → preflight → locator → actions → assertions → Allure);
 * real Windows UIA verification is deferred (see ticket #11 / fixture docs).
 */
class DesktopChainVerificationTest {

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

    // ================================================================ A5–A7 chain

    @Test
    void desktopChainCasesPassAndProduceAllureResults() {
        Run run = runClasses(resultsDir, DesktopChainCases.class);

        assertEquals(0, run.summary().getTestsFailedCount(),
                "desktop chain cases must pass: " + failures(run.summary()));
        assertEquals(0, run.summary().getTestsAbortedCount());
        assertEquals(9, run.summary().getTestsSucceededCount(),
                "expected 9 desktop chain cases");

        // Every case completed PASSED through the framework result channel.
        assertEquals(9, run.results().size());
        for (CaseResult r : run.results()) {
            assertEquals(CaseResult.Outcome.PASSED, r.outcome(),
                    "case " + r.caseId() + " outcome");
            assertNull(r.phase(), "case " + r.caseId() + " failure phase");
        }

        // Raw Allure results: one *-result.json per case, status passed,
        // business steps present, attachments resolvable.
        List<Path> resultFiles = resultFiles(resultsDir);
        assertEquals(9, resultFiles.size(),
                "expected 9 allure result files in " + resultsDir);
        for (Path file : resultFiles) {
            Map<String, Object> json;
            try {
                json = Json.parseObject(Files.readString(file));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            assertEquals("passed", Json.str(json, "status"),
                    "allure status in " + file.getFileName());
            Object steps = json.get("steps");
            assertTrue(steps instanceof List && !((List<?>) steps).isEmpty(),
                    "case " + file.getFileName() + " has no steps");
            assertAttachmentsPresent(json, resultsDir, file.getFileName());
        }

        // The core-chain case specifically carries the named business steps
        // and the UIA snapshot attachment.
        Map<String, Object> chain = resultJson(resultsDir,
                "coreChainLaunchLocateSetTextClickAssert");
        List<String> stepNames = stepNames(chain);
        for (String expected : List.of("launch-fixture-app", "scope-main-window",
                "enter-name", "click-save", "verify-result")) {
            assertTrue(stepNames.contains(expected),
                    "missing step '" + expected + "' in " + stepNames);
        }
        assertTrue(JsonText.of(chain).contains("uia-snapshot.txt"),
                "core chain should attach the UIA snapshot");
    }

    // ================================================================ A13 unsupported selection

    @Test
    void desktopSelectionOnUnsupportedEnvironmentFailsNotSkips() {
        Path unsupportedDir = newResultsDir("unsupported");
        Run run = runClasses(unsupportedDir, DesktopUnsupportedCases.class);

        // Both cases FAIL during init — JUnit reports failures, not skips.
        assertEquals(2, run.summary().getTestsFailedCount(),
                "unsupported desktop selections must fail: " + run.summary());
        assertEquals(0, run.summary().getTestsSucceededCount());
        assertEquals(0, run.summary().getTestsSkippedCount(),
                "desktop selection must never skip green");

        for (CaseResult r : run.results()) {
            assertEquals(CaseResult.Outcome.FAILED, r.outcome(),
                    "case " + r.caseId() + " must fail");
            assertEquals(CaseResult.FailurePhase.INIT, r.phase(),
                    "case " + r.caseId() + " must fail in INIT phase");
        }

        // The failures are attributable in Allure as broken results.
        List<Path> files = resultFiles(unsupportedDir);
        assertEquals(2, files.size());
        for (Path file : files) {
            Map<String, Object> json = resultJson(file);
            assertEquals("broken", Json.str(json, "status"),
                    "unsupported-selection allure status in " + file);
        }
    }

    // ================================================================ helpers

    private static Path newResultsDir(String name) {
        try {
            return Files.createDirectories(tempDir.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> resultFiles(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith("-result.json"))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, Object> resultJson(Path dir, String caseId) {
        return resultFiles(dir).stream()
                .map(DesktopChainVerificationTest::resultJson)
                .filter(j -> {
                    // Allure "name" is the JUnit display name, e.g.
                    // "coreChainLaunchLocateSetTextClickAssert(CaseContext)".
                    String n = Json.str(j, "name");
                    return n != null && (n.equals(caseId)
                            || n.startsWith(caseId + "(")
                            || caseId.equals(fullName(j)));
                })
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "no allure result for case " + caseId));
    }

    private static Map<String, Object> resultJson(Path file) {
        try {
            return Json.parseObject(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String fullName(Map<String, Object> json) {
        // Allure "name" is the method name; fullName carries class+method.
        Object fn = json.get("fullName");
        return fn == null ? "" : String.valueOf(fn);
    }

    private static List<String> stepNames(Map<String, Object> json) {
        List<String> names = new ArrayList<>();
        collectStepNames(json.get("steps"), names);
        return names;
    }

    @SuppressWarnings("unchecked")
    private static void collectStepNames(Object steps, List<String> out) {
        if (!(steps instanceof List)) {
            return;
        }
        for (Object s : (List<Object>) steps) {
            if (s instanceof Map<?, ?> m) {
                Object name = m.get("name");
                if (name != null) {
                    out.add(String.valueOf(name));
                }
                collectStepNames(m.get("steps"), out);
            }
        }
    }

    /** Every attachment source referenced by the result must exist on disk. */
    private static void assertAttachmentsPresent(Map<String, Object> json,
                                                 Path dir, Path fileName) {
        List<Object> attachments = attachmentsOf(json);
        for (Object a : attachments) {
            if (!(a instanceof Map<?, ?> m)) {
                continue;
            }
            Object source = m.get("source");
            if (source == null) {
                continue;
            }
            Path p = dir.resolve(String.valueOf(source));
            assertTrue(Files.exists(p),
                    "attachment '" + source + "' of " + fileName
                            + " missing at " + p);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> attachmentsOf(Map<String, Object> json) {
        List<Object> out = new ArrayList<>();
        collectAttachments(json.get("attachments"), out);
        collectStepAttachments(json.get("steps"), out);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void collectAttachments(Object attachments, List<Object> out) {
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
