package dev.e2e.junit;

import dev.e2e.core.error.ErrorKind;
import dev.e2e.junit.fixtures.AbortingCases;
import dev.e2e.junit.fixtures.DesktopCases;
import dev.e2e.junit.fixtures.EvidenceHookCases;
import dev.e2e.junit.fixtures.FailingCases;
import dev.e2e.junit.fixtures.LifecycleCases;
import dev.e2e.junit.fixtures.ParameterizedCases;
import dev.e2e.junit.fixtures.PassingCases;
import dev.e2e.junit.fixtures.Recorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs fixture classes through the real JUnit Platform + {@link E2eExtension}
 * and asserts on the emitted {@link CaseResult}s and platform summary.
 */
class E2eExtensionLifecycleTest {

    @BeforeEach
    void reset() {
        Recorder.reset();
        FailureEvidenceHooks.clear();
        DesktopSupport.reset();
    }

    @AfterEach
    void cleanupStatics() {
        FailureEvidenceHooks.clear();
        DesktopSupport.reset();
    }

    // ---- happy path / injection / config freeze ----

    @Test
    void passingCasesProducePassedResults() {
        FixtureRunner.Run run = FixtureRunner.run(PassingCases.class);
        Optional<CaseResult> found = run.results().stream()
                .filter(r -> r.caseId().equals("checkout.flow")).findFirst();
        assertTrue(found.isPresent(), "expected checkout.flow result");
        CaseResult configured = found.get();
        assertEquals(CaseResult.Outcome.PASSED, configured.outcome());
        assertNull(configured.errorKind());
        assertNull(configured.paramKey());
        assertEquals("checkout.flow", configured.logicalCaseId());
        assertNotNull(configured.startedAt());
        assertTrue(!configured.finishedAt().isBefore(configured.startedAt()));

        // every fixture method produced a PASSED result
        assertEquals(7, run.results().size());
        assertTrue(run.results().stream().allMatch(
                r -> r.outcome() == CaseResult.Outcome.PASSED));
        assertEquals(0, run.summary().getTestsFailedCount());
    }

    @Test
    void configOverridesAreFrozenIntoSnapshot() {
        FixtureRunner.Run run = FixtureRunner.runMethod(PassingCases.class,
                "configuredPass");
        assertEquals(0, run.summary().getTestsFailedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.PASSED, result.outcome());
        // the fixture asserted base.url/browser.name inside the frozen config
    }

    @Test
    void lazySessionIsMemoizedAndLedgerRegistered() {
        FixtureRunner.Run run = FixtureRunner.runMethod(PassingCases.class,
                "lazyWebSession");
        assertEquals(0, run.summary().getTestsFailedCount());
        assertTrue(Recorder.CLOSED_RESOURCES.contains("web"),
                "web session should be closed by bounded cleanup");
    }

    // ---- failure classification ----

    @Test
    void assertionFailureIsClassifiedAssertion() {
        FixtureRunner.Run run = FixtureRunner.runMethod(FailingCases.class,
                "assertionFails");
        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(ErrorKind.ASSERTION, result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
        assertNotNull(result.failure());
    }

    @Test
    void environmentErrorIsClassifiedEnvironment() {
        FixtureRunner.Run run = FixtureRunner.runMethod(FailingCases.class,
                "environmentErrorInBody");
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(ErrorKind.ENVIRONMENT, result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
    }

    @Test
    void unclassifiedFailureHasNullKindButKeepsThrowable() {
        FixtureRunner.Run run = FixtureRunner.runMethod(FailingCases.class,
                "unknownRuntimeFailure");
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertNull(result.errorKind());
        assertTrue(result.failure() instanceof IllegalStateException);
    }

    // ---- init failures ----

    @Test
    void invalidConfigFailsAsConfigErrorDuringInit() {
        Recorder.reset();
        FixtureRunner.Run run = FixtureRunner.runMethod(FailingCases.class,
                "invalidConfigFailsInit");
        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(ErrorKind.CONFIG, result.errorKind());
        assertEquals(CaseResult.FailurePhase.INIT, result.phase());
        assertTrue(result.failure() instanceof dev.e2e.core.error.ConfigError);
        assertTrue(!Recorder.BODY_RAN, "test body must not run after init failure");
    }

    @Test
    void malformedOverrideFailsAsConfigErrorDuringInit() {
        FixtureRunner.Run run = FixtureRunner.runMethod(FailingCases.class,
                "malformedOverrideFailsInit");
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(ErrorKind.CONFIG, result.errorKind());
        assertEquals(CaseResult.FailurePhase.INIT, result.phase());
    }

    // ---- evidence-capture failure never masks the primary failure ----

    @Test
    void evidenceHookFailureIsRecordedAsDiagnosticOnly() {
        FixtureRunner.Run run = FixtureRunner.runMethod(EvidenceHookCases.class,
                "throwingEvidenceHookDoesNotMaskPrimary");
        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(ErrorKind.ASSERTION, result.errorKind(),
                "primary failure must keep its classification");
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
        assertTrue(result.failure() instanceof AssertionError);
        assertEquals(1, result.diagnostics().size(),
                "hook failure must surface as a diagnostic: " + result.diagnostics());
        assertTrue(result.diagnostics().get(0) instanceof IllegalStateException
                        && result.diagnostics().get(0).getMessage()
                        .contains("screenshot exploded"),
                "unexpected diagnostic: " + result.diagnostics());
        // Cleanup still ran on the failure path.
        assertTrue(Recorder.CLOSED_RESOURCES.contains("res-ev"));
    }

    @Test
    void allEvidenceHooksRunDespiteIntermediateFailure() {
        Recorder.reset();
        FixtureRunner.Run run = FixtureRunner.runMethod(EvidenceHookCases.class,
                "multipleHooksAllRunAndFailuresAggregate");
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(ErrorKind.ASSERTION, result.errorKind());
        assertTrue(Recorder.EVENTS.contains("evidence:ok"),
                "a later hook must still run after an earlier one threw: "
                        + Recorder.EVENTS);
        assertEquals(1, result.diagnostics().size());
        assertTrue(result.diagnostics().get(0).getMessage()
                .contains("hook two exploded"));
    }

    // ---- cleanup on every path ----

    @Test
    void cleanupRunsOnSuccess() {
        FixtureRunner.Run run = FixtureRunner.runMethod(PassingCases.class,
                "resourceClosedOnSuccess");
        assertEquals(0, run.summary().getTestsFailedCount());
        assertTrue(Recorder.CLOSED_RESOURCES.contains("res-1"));
    }

    @Test
    void cleanupRunsOnFailure() {
        FixtureRunner.Run run2 = FixtureRunner.runMethod(FailingCases.class,
                "primaryFailurePlusCleanupFailure");
        CaseResult result = FixtureRunner.only(run2.results());
        assertEquals(ErrorKind.ASSERTION, result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
        assertTrue(Recorder.CLOSED_RESOURCES.contains("bad-close-2"),
                "framework-owned resource must be closed even on failure");
        assertEquals(1, result.diagnostics().size(),
                "cleanup failure must be recorded as diagnostic, not mask primary");
        assertTrue(result.diagnostics().get(0)
                instanceof dev.e2e.core.error.ResourceCleanupError);
    }

    @Test
    void cleanupOnlyFailureIsReportedAsCleanupPhase() {
        FixtureRunner.Run run = FixtureRunner.runMethod(FailingCases.class,
                "cleanupOnlyFailure");
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(ErrorKind.RESOURCE_CLEANUP, result.errorKind());
        assertEquals(CaseResult.FailurePhase.CLEANUP, result.phase());
    }

    @Test
    void cleanupRunsOnAssumptionSkip() {
        Recorder.reset();
        FixtureRunner.Run run = FixtureRunner.runMethod(AbortingCases.class,
                "skippedByAssumption");
        assertEquals(0, run.summary().getTestsFailedCount());
        assertEquals(1, run.summary().getTestsAbortedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.SKIPPED, result.outcome());
        assertTrue(Recorder.CLOSED_RESOURCES.contains("res-abort"),
                "cleanup must run on assumption-skip");
    }

    // ---- lifecycle ordering ----

    @Test
    void lifecycleOrderIsInitBodyEvidenceCleanupResult() {
        Recorder.reset();
        List<String> order = new java.util.concurrent.CopyOnWriteArrayList<>();
        // result listener appends "result" — registered around the run
        CaseResultListener resultMarker = r -> order.add("result:" + r.caseId());
        CaseResults.addListener(resultMarker);
        try {
            FixtureRunner.Run run = FixtureRunner.runMethod(LifecycleCases.class,
                    "failingCaseLifecycle");
            assertEquals(1, run.summary().getTestsFailedCount());
        } finally {
            CaseResults.removeListener(resultMarker);
        }
        // evidence hook records "evidence"; closeable records "cleanup:res-lc";
        // body records "body:..."; init happens before body (implicit: scope
        // existed for the hook/ledger to work)
        int body = Recorder.EVENTS.indexOf("body:failingCaseLifecycle");
        int evidence = Recorder.EVENTS.indexOf("evidence");
        int cleanup = Recorder.EVENTS.indexOf("cleanup:res-lc");
        assertTrue(body >= 0 && evidence > body, "evidence must follow body: "
                + Recorder.EVENTS);
        assertTrue(cleanup > evidence, "cleanup must follow evidence: "
                + Recorder.EVENTS);
        assertTrue(order.size() == 1 && order.get(0).endsWith("failingCaseLifecycle"),
                "result must complete after cleanup: " + order);
    }

    // ---- case identity: explicit id + parameterized ----

    @Test
    void explicitCaseIdIsUsed() {
        FixtureRunner.Run run = FixtureRunner.run(PassingCases.class);
        assertTrue(run.results().stream().anyMatch(r -> r.caseId().equals("checkout.flow")));
    }

    @Test
    void parameterizedInvocationsShareCaseIdWithDistinctParamKeys() {
        FixtureRunner.Run run = FixtureRunner.run(ParameterizedCases.class);
        assertEquals(0, run.summary().getTestsFailedCount());
        assertEquals(3, run.results().size());
        for (CaseResult r : run.results()) {
            assertEquals("math.add", r.caseId());
            assertNotNull(r.paramKey(), "parameterized invocation needs param key");
            assertTrue(r.logicalCaseId().startsWith("math.add["));
        }
        assertEquals(3, run.results().stream().map(CaseResult::paramKey).distinct().count());
    }

    // ---- desktop selection ----

    @Test
    void desktopRequiredOnUnsupportedOsFailsNotSkips() {
        assumeLinux();
        FixtureRunner.Run run = FixtureRunner.run(DesktopCases.class);
        // webOnly passes; both desktop selections fail as ENVIRONMENT/INIT
        assertEquals(1, run.summary().getTestsSucceededCount());
        assertEquals(2, run.summary().getTestsFailedCount());
        assertEquals(0, run.summary().getTestsSkippedCount()
                + run.summary().getTestsAbortedCount());
        for (String id : new String[]{"desktopRequiredByAnnotation", "desktopRequiredByTag"}) {
            CaseResult r = FixtureRunner.find(run.results(), id).orElseThrow();
            assertEquals(CaseResult.Outcome.FAILED, r.outcome(), id);
            assertEquals(ErrorKind.ENVIRONMENT, r.errorKind(), id);
            assertEquals(CaseResult.FailurePhase.INIT, r.phase(), id);
        }
        assertTrue(!Recorder.BODY_RAN, "desktop body must not run when unsupported");
    }

    @Test
    void desktopRequiredPassesWhenProbeSupportsIt() {
        DesktopSupport.install(config -> { }); // pretend supported
        try {
            FixtureRunner.Run run = FixtureRunner.runMethod(DesktopCases.class,
                    "desktopRequiredByAnnotation");
            CaseResult r = FixtureRunner.only(run.results());
            assertEquals(CaseResult.Outcome.PASSED, r.outcome());
            assertTrue(Recorder.BODY_RAN);
        } finally {
            DesktopSupport.reset();
        }
    }

    // ---- selection conventions ----

    @Test
    void methodSelectionRunsOnlyThatCase() {
        FixtureRunner.Run run = FixtureRunner.runMethod(PassingCases.class,
                "plainPass");
        assertEquals(1, run.results().size());
        assertEquals("plainPass", FixtureRunner.only(run.results()).caseId());
    }

    @Test
    void tagFilteringSelectsViaStandardJUnit() {
        assumeLinux(); // desktop-tagged case fails ENVIRONMENT off Windows
        org.junit.platform.launcher.LauncherDiscoveryRequest request =
                org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request()
                        .selectors(selectClassTag())
                        .filters(org.junit.platform.launcher.TagFilter.includeTags("desktop"))
                        .build();
        FixtureRunner.Run run = FixtureRunner.runWith(request);
        // only the @Tag("desktop") method is selected
        assertEquals(1, run.results().size());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals("desktopRequiredByTag", result.caseId());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(ErrorKind.ENVIRONMENT, result.errorKind());
    }

    private static org.junit.platform.engine.DiscoverySelector selectClassTag() {
        return org.junit.platform.engine.discovery.DiscoverySelectors.selectClass(
                dev.e2e.junit.fixtures.DesktopCases.class);
    }

    private static void assumeLinux() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                !System.getProperty("os.name", "").toLowerCase().contains("windows"),
                "desktop-unsupported assertions are meaningful off Windows");
    }

    // ---- auto-detection & disabled ----

    @Test
    void extensionAutoDetectsViaServicesFile() {
        org.junit.platform.launcher.LauncherDiscoveryRequest request =
                org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request()
                        .selectors(org.junit.platform.engine.discovery.DiscoverySelectors
                                .selectClass(dev.e2e.junit.fixtures.AutoDetectedCases.class))
                        .configurationParameter(
                                "junit.jupiter.extensions.autodetection.enabled", "true")
                        .build();
        FixtureRunner.Run run = FixtureRunner.runWith(request);
        assertEquals(0, run.summary().getTestsFailedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.PASSED, result.outcome());
        assertEquals("autodetected", result.caseId());
    }

    @Test
    void withoutAutoDetectionContextInjectionIsUnavailable() {
        // No @ExtendWith and autodetection disabled: the CaseContext parameter
        // cannot be resolved, so the case fails — proving registration matters.
        FixtureRunner.Run run = FixtureRunner.run(
                dev.e2e.junit.fixtures.AutoDetectedCases.class);
        assertEquals(1, run.summary().getTestsFailedCount());
        assertEquals(0, run.results().size(),
                "no extension → no case result should be emitted");
    }

    @Test
    void disabledCaseIsReportedSkipped() {
        FixtureRunner.Run run = FixtureRunner.run(
                dev.e2e.junit.fixtures.DisabledCases.class);
        assertEquals(0, run.summary().getTestsFailedCount());
        assertEquals(1, run.summary().getTestsSkippedCount());
        Optional<CaseResult> disabled = run.results().stream()
                .filter(r -> r.caseId().equals("disabledCase")).findFirst();
        assertTrue(disabled.isPresent(), "disabled case should emit SKIPPED result");
        assertEquals(CaseResult.Outcome.SKIPPED, disabled.get().outcome());
    }
}
