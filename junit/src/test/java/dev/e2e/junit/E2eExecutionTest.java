package dev.e2e.junit;

import dev.e2e.junit.fixtures.EmptyCases;
import dev.e2e.junit.fixtures.RerunCases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link E2eExecution}: whole-case reruns preserve every attempt
 * with stable identity (A15) and a zero-test selection fails loudly by
 * default (A17).
 */
class E2eExecutionTest {

    private String previousMaxReruns;
    private String previousAllowEmpty;

    @BeforeEach
    void setUp() {
        RerunCases.reset();
        previousMaxReruns = System.getProperty("e2e.execution.max-reruns");
        previousAllowEmpty = System.getProperty("e2e.execution.allow-empty");
        System.clearProperty("e2e.execution.max-reruns");
        System.clearProperty("e2e.execution.allow-empty");
    }

    @AfterEach
    void tearDown() {
        restore("e2e.execution.max-reruns", previousMaxReruns);
        restore("e2e.execution.allow-empty", previousAllowEmpty);
        RerunCases.reset();
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static org.junit.platform.launcher.LauncherDiscoveryRequest request(
            Class<?>... classes) {
        return LauncherDiscoveryRequestBuilder.request()
                .selectors(java.util.Arrays.stream(classes)
                        .map(DiscoverySelectors::selectClass).toList())
                .configurationParameter(
                        "junit.jupiter.extensions.autodetection.enabled", "true")
                .build();
    }

    private static List<CaseResult> forCase(E2eExecution.Run run, String caseId) {
        return run.results().stream().filter(r -> r.caseId().equals(caseId)).toList();
    }

    // ---- A15: rerun attempts ----

    @Test
    void noRerunsWithoutOptIn() {
        // Default max-reruns=0: exactly one attempt per case even through
        // the execution layer — nothing retries implicitly.
        E2eExecution.Run run = E2eExecution.run(request(RerunCases.class));

        List<CaseResult> flaky = forCase(run, "flakyThenPassing");
        assertEquals(1, flaky.size());
        assertEquals(1, flaky.get(0).attempt());
        assertEquals(CaseResult.Outcome.FAILED, flaky.get(0).outcome());
        assertEquals(1, RerunCases.FLAKY_ATTEMPTS.get());
    }

    @Test
    void plainLauncherNeverReruns() {
        // The rerun strategy lives ONLY in E2eExecution: a bare
        // Launcher.execute (what FixtureRunner uses) performs a single pass.
        FixtureRunner.Run run = FixtureRunner.run(RerunCases.class);
        assertEquals(1, forCaseResults(run.results(), "flakyThenPassing").size());
        assertEquals(1, RerunCases.FLAKY_ATTEMPTS.get());
    }

    private static List<CaseResult> forCaseResults(List<CaseResult> results,
                                                   String caseId) {
        return results.stream().filter(r -> r.caseId().equals(caseId)).toList();
    }

    @Test
    void flakyCaseRerunsOnceAndPasses() {
        System.setProperty("e2e.execution.max-reruns", "1");
        E2eExecution.Run run = E2eExecution.run(request(RerunCases.class));

        List<CaseResult> flaky = forCase(run, "flakyThenPassing");
        assertEquals(2, flaky.size(), "expected 2 attempts: " + flaky);
        assertEquals(1, flaky.get(0).attempt());
        assertEquals(CaseResult.Outcome.FAILED, flaky.get(0).outcome());
        assertTrue(flaky.get(0).failure() != null,
                "original failure must be preserved on attempt 1");
        assertEquals(2, flaky.get(1).attempt());
        assertEquals(CaseResult.Outcome.PASSED, flaky.get(1).outcome());
        // Stable identity across attempts.
        assertEquals(flaky.get(0).caseId(), flaky.get(1).caseId());
        assertEquals(flaky.get(0).paramKey(), flaky.get(1).paramKey());
        assertEquals(flaky.get(0).uniqueId(), flaky.get(1).uniqueId());

        // The permanently failing case consumed its whole budget: 2 attempts.
        List<CaseResult> always = forCase(run, "alwaysFails");
        assertEquals(2, always.size());
        assertEquals(1, always.get(0).attempt());
        assertEquals(2, always.get(1).attempt());
        assertEquals(CaseResult.Outcome.FAILED, always.get(1).outcome());
        assertEquals(2, run.maxAttempts());
        assertEquals(2, RerunCases.ALWAYS_ATTEMPTS.get());
    }

    @Test
    void rerunBudgetIsBounded() {
        System.setProperty("e2e.execution.max-reruns", "2");
        E2eExecution.Run run = E2eExecution.run(
                request(RerunCases.class));
        // alwaysFails: initial + 2 reruns = 3 attempts, all failed.
        List<CaseResult> always = forCase(run, "alwaysFails");
        assertEquals(3, always.size());
        assertEquals(List.of(1, 2, 3),
                always.stream().map(CaseResult::attempt).toList());
        assertEquals(3, run.maxAttempts());
    }

    @Test
    void parameterizedInvocationsKeepParamKeyAcrossAttempts() {
        System.setProperty("e2e.execution.max-reruns", "1");
        E2eExecution.Run run = E2eExecution.run(request(RerunCases.class));

        List<CaseResult> params = run.results().stream()
                .filter(r -> "rerun.param".equals(r.caseId())).toList();
        // 2 invocations x 2 attempts.
        assertEquals(4, params.size(), "results: " + params);
        for (String key : new String[]{"alpha", "beta"}) {
            List<CaseResult> attempts = params.stream()
                    .filter(r -> key.equals(r.paramKey())).toList();
            assertEquals(2, attempts.size(), "paramKey " + key);
            assertEquals(1, attempts.get(0).attempt());
            assertEquals(CaseResult.Outcome.FAILED, attempts.get(0).outcome());
            assertEquals(2, attempts.get(1).attempt());
            assertEquals(CaseResult.Outcome.PASSED, attempts.get(1).outcome());
            assertEquals(attempts.get(0).uniqueId(), attempts.get(1).uniqueId());
        }
    }

    @Test
    void originalFailureIsLinkedNotMasked() {
        System.setProperty("e2e.execution.max-reruns", "1");
        E2eExecution.Run run = E2eExecution.run(request(RerunCases.class));
        CaseResult first = forCase(run, "alwaysFails").get(0);
        CaseResult second = forCase(run, "alwaysFails").get(1);
        // Each attempt carries its OWN failure — the rerun does not replace
        // or suppress the original.
        assertTrue(first.failure() instanceof AssertionError);
        assertTrue(second.failure() instanceof AssertionError);
        assertEquals(first.failure().getMessage(),
                second.failure().getMessage());
        assertEquals(first.logicalCaseId(), second.logicalCaseId());
    }

    // ---- A17: zero selected cases ----

    @Test
    void zeroSelectedCasesFailsLoudlyByDefault() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> E2eExecution.run(request(EmptyCases.class)));
        assertTrue(error.getMessage().contains("zero"),
                "unexpected message: " + error.getMessage());
    }

    @Test
    void zeroSelectionAllowedWhenExplicitlyEnabled() {
        System.setProperty("e2e.execution.allow-empty", "true");
        E2eExecution.Run run = E2eExecution.run(request(EmptyCases.class));
        assertEquals(0, run.results().size());
        assertEquals(1, run.maxAttempts());
    }
}
