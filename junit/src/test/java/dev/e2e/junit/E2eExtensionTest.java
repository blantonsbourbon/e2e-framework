package dev.e2e.junit;

import dev.e2e.core.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.*;

class E2eExtensionTest {
    static final List<CaseResult> results = new ArrayList<>();
    static final List<String> events = new ArrayList<>();
    static int sessions;
    static final List<CaseResult> discoveredResults = new ArrayList<>();
    static final CaseListener REPORT = new CaseListener() {
        @Override public void started(StepDescription step) { events.add(step.name()); }
        @Override public void completed(CaseResult result) { results.add(result); }
    };
    @BeforeEach void reset() { results.clear(); events.clear(); sessions = 0; discoveredResults.clear(); }

    @Test void injectsIndependentSnapshotAndLazySessionThroughTheJunitEntrypoint() {
        var summary = run(Success.class);
        assertEquals(1, summary.getTestsSucceededCount());
        assertEquals(1, sessions);
        assertEquals(List.of("business step"), events);
        assertEquals("CASE-17", results.get(0).caseId());
        assertEquals(CaseStatus.PASSED, results.get(0).status());
    }
    public static class Success {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder()
            .overrides(Map.of("web.browser", "firefox")).listener(REPORT).build();
        @Test @CaseId("CASE-17") void example(CaseContext context) throws Exception {
            assertEquals(Browser.FIREFOX, context.config().get(ConfigKeys.WEB_BROWSER));
            assertEquals(0, sessions);
            context.step("business step", () -> {
                String first = context.session(String.class, scope -> { sessions++; return "isolated"; });
                assertSame(first, context.session(String.class, scope -> { fail("must reuse"); return ""; }));
            });
        }
    }
    @Test void cleansResourcesOnSuccessAssertionAndAssumptionPaths() {
        var summary = run(CleanupPaths.class);
        assertEquals(1, summary.getTestsSucceededCount());
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(1, summary.getTestsAbortedCount());
        assertEquals(0, sessions, "all opened resources must be released");
        assertEquals(Set.of(CaseStatus.PASSED, CaseStatus.FAILED, CaseStatus.SKIPPED),
            new HashSet<>(results.stream().map(CaseResult::status).toList()));
    }
    public static class CleanupPaths {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @BeforeEach void open(CaseContext context) {
            sessions++;
            context.scope().registerResource(new ResourceRegistration("fixture driver", Ownership.FRAMEWORK_OWNED, budget -> {
                assertTrue(budget.requireRemaining("close").toNanos() > 0);
                sessions--;
            }));
        }
        @Test void success() {}
        @Test void assertion() { fail("original assertion"); }
        @Test void assumption() { Assumptions.abort("precondition missing"); }
    }
    @Test void initializationFailureRetainsCaseIdentityAndCollectsEvidenceBeforeClose() {
        var summary = run(InitFailure.class);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(List.of("failure evidence", "close", "final attachment"), events);
        var result = results.get(0);
        assertEquals("INIT-1", result.caseId());
        assertEquals(CaseStatus.BROKEN, result.status());
        assertEquals(FailurePhase.INITIALIZATION, result.failurePhase());
        assertEquals("driver startup failed", result.failure().getMessage());
    }
    public static class InitFailure {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @BeforeEach void initialize(CaseContext context) {
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                    assertNotNull(failure);
                    events.add("failure evidence");
                }
                @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink sink) {
                    events.add("final attachment");
                }
            });
            context.scope().registerResource(new ResourceRegistration("partial driver", Ownership.FRAMEWORK_OWNED,
                budget -> events.add("close")));
            throw new EnvironmentException("driver startup failed");
        }
        @Test @CaseId("INIT-1") void neverRuns() { fail("body must not run"); }
    }
    @Test void discoversSessionProvidersWithoutCheckingUnselectedDesktopDependencies() {
        var summary = run(ProviderUse.class);
        assertEquals(1, summary.getTestsSucceededCount());
        assertEquals(1, sessions);
        assertEquals("CASE-17", results.get(0).caseId());
    }
    public static class ProviderUse {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @Test @CaseId("CASE-17") void lazy(CaseContext context) {
            assertEquals(0, sessions);
            assertEquals("provider session", context.session(String.class));
            assertEquals("provider session", context.session(String.class));
        }
    }
    public static class TextProvider implements SessionProvider<String> {
        @Override public Class<String> sessionType() { return String.class; }
        @Override public RunTarget target() { return RunTarget.WEB; }
        @Override public String create(CaseScope scope) { sessions++; return "provider session"; }
    }
    public static class UnsupportedDesktop implements SessionProvider<Integer> {
        @Override public Class<Integer> sessionType() { return Integer.class; }
        @Override public RunTarget target() { return RunTarget.DESKTOP; }
        @Override public void preflight(CaseScope scope) { throw new EnvironmentException("desktop unavailable"); }
        @Override public Integer create(CaseScope scope) { throw new EnvironmentException("desktop unavailable"); }
    }
    @Test void explicitDesktopSelectionFailsRatherThanSkippingToGreen() {
        var summary = run(DesktopSelection.class);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(0, summary.getTestsAbortedCount());
        assertEquals(CaseStatus.BROKEN, results.get(0).status());
        assertEquals(FailurePhase.INITIALIZATION, results.get(0).failurePhase());
    }
    public static class DesktopSelection {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder()
            .overrides(Map.of("run.target", "desktop")).listener(REPORT).build();
        @Test void neverStarts() { fail("unsupported desktop must fail before body"); }
    }
    @Test void cleanupOnlyEvidenceFailureFailsRealJunitTaskAndCompletesResult() {
        var summary = run(CleanupOnly.class);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(0, summary.getTestsSucceededCount());
        assertEquals(CaseStatus.BROKEN, results.get(0).status());
        assertEquals(FailurePhase.CLEANUP, results.get(0).failurePhase());
        assertEquals(List.of("closed despite evidence error"), events);
    }
    public static class CleanupOnly {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @Test void completes(CaseContext context) {
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                    throw new EnvironmentException("evidence unavailable");
                }
            });
            context.scope().registerResource(new ResourceRegistration("driver", Ownership.FRAMEWORK_OWNED,
                budget -> events.add("closed despite evidence error")));
        }
    }
    @Test void evidenceAndCloseErrorsCannotReplaceTheOriginalAssertion() {
        var summary = run(AssertionWithDiagnostics.class);
        assertEquals(1, summary.getTestsFailedCount());
        var result = results.get(0);
        assertEquals(CaseStatus.FAILED, result.status());
        assertEquals("original business assertion", result.failure().getMessage());
        assertEquals(2, result.failure().getSuppressed().length);
    }
    public static class AssertionWithDiagnostics {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @Test void fails(CaseContext context) {
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                    throw new EnvironmentException("screenshot failed");
                }
            });
            context.scope().registerResource(new ResourceRegistration("driver", Ownership.FRAMEWORK_OWNED,
                budget -> { throw new IllegalStateException("close failed"); }));
            throw new AssertionError("original business assertion");
        }
    }
    static boolean assertAfterDeadline;
    static boolean finishedInterrupted;
    @Test void wholeCaseDeadlineInterruptsBlockingBodyAndCleansUpBeforeCompletion() {
        assertAfterDeadline = false;
        long start = System.nanoTime();
        var summary = run(BlockingBody.class);
        boolean restored = finishedInterrupted;
        assertEquals(1, summary.getTestsFailedCount());
        assertFalse(restored, "body consumed its interrupt before cleanup");
        assertTrue(java.time.Duration.ofNanos(System.nanoTime() - start).toMillis() < 1500);
        assertEquals(List.of("cancelled", "evidence", "close", "released"), events);
        assertEquals(CaseStatus.BROKEN, results.get(0).status());
    }
    @Test void deadlineKeepsOriginalAssertionAndRestoresUnconsumedInterruptionAfterCleanup() {
        assertAfterDeadline = true;
        var summary = run(BlockingBody.class);
        boolean restored = finishedInterrupted;
        assertTrue(restored);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(CaseStatus.FAILED, results.get(0).status());
        assertEquals("assertion after deadline", results.get(0).failure().getMessage());
        assertEquals(List.of("cancelled", "evidence", "close", "released"), events);
    }
    public static class BlockingBody {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder()
            .overrides(Map.of("timeout.case", 300, "timeout.cleanup", 500)).listener(REPORT).build();
        @Test void blocks(CaseContext context) throws Exception {
            context.scope().registerLifecycle(new CaseLifecycle() {
                public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                    assertFalse(Thread.currentThread().isInterrupted());
                    assertTrue(budget.remaining().toMillis() > 0);
                    events.add("evidence");
                }
                public void release(CaseScope scope) { events.add("released"); }
            });
            context.scope().registerResource(new ResourceRegistration("driver", Ownership.FRAMEWORK_OWNED,
                budget -> { Thread.sleep(25); events.add("close"); }));
            try { Thread.sleep(2000); }
            catch (InterruptedException expired) {
                assertTrue(context.scope().cancelled());
                assertThrows(DriverOperationException.class, () -> context.session(Long.class, scope -> 1L));
                events.add("cancelled");
                if (assertAfterDeadline) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("assertion after deadline");
                }
                // Even a body that consumes its interrupt and returns cannot pass.
            }
        }
    }
    @Test void expiredCleanupStillReleasesLeaseAndCompletesOriginalFailure() {
        assertEquals(1, run(ImmediatelyExpiredCleanup.class).getTestsFailedCount());
        assertEquals(List.of("released"), events);
        assertEquals(CaseStatus.FAILED, results.get(0).status());
        assertEquals("primary assertion", results.get(0).failure().getMessage());
    }
    public static class ImmediatelyExpiredCleanup {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder()
            .overrides(Map.of("timeout.cleanup", java.time.Duration.ofNanos(1))).listener(REPORT).build();
        @Test void fails(CaseContext context) {
            context.scope().registerLifecycle(new CaseLifecycle() {
                public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                    fail("expired evidence must not start");
                }
                public void release(CaseScope scope) { events.add("released"); }
            });
            throw new AssertionError("primary assertion");
        }
    }
    @Test void cancellationStopsNewActionsAndStillClosesResources() {
        var summary = run(Cancelled.class);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(List.of("cancelled resource closed"), events);
        assertEquals(CaseStatus.BROKEN, results.get(0).status());
    }
    public static class Cancelled {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @Test void cancel(CaseContext context) {
            context.scope().registerResource(new ResourceRegistration("driver", Ownership.FRAMEWORK_OWNED,
                budget -> events.add("cancelled resource closed")));
            context.cancel();
            assertThrows(DriverOperationException.class,
                () -> context.session(Long.class, scope -> 1L));
        }
    }
    @Test void parameterIdentityAndJunitSelectionsRemainStable() {
        var first = run(Parameters.class);
        assertEquals(2, first.getTestsSucceededCount());
        assertEquals(Set.of("customer-a", "customer-b"),
            new HashSet<>(results.stream().map(CaseResult::parameterKey).toList()));
        var originalIds = results.stream().map(CaseResult::executionId).toList();
        results.clear();
        var summary = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
            .selectors(selectMethod(Parameters.class, "customers", "java.lang.String,dev.e2e.junit.CaseContext"))
            .filters(org.junit.platform.launcher.TagFilter.includeTags("web")).build(), summary);
        assertEquals(2, summary.getSummary().getTestsSucceededCount());
        assertTrue(Collections.disjoint(originalIds, results.stream().map(CaseResult::executionId).toList()));
        assertTrue(results.stream().allMatch(result -> result.caseId().equals("CUSTOMER-1")));
    }
    public static class Parameters {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @org.junit.jupiter.params.ParameterizedTest(name="{0}") @Tag("web") @CaseId("CUSTOMER-1")
        @org.junit.jupiter.params.provider.ValueSource(strings={"customer-a", "customer-b"})
        void customers(String key, CaseContext context) { assertEquals(key, context.parameterKey()); }
    }
    @Test void cleanupErrorsFailJunitAndOneDeadlineBoundsAllCloseCallbacks() {
        var summary = assertTimeout(java.time.Duration.ofSeconds(3), () -> run(BoundedCleanup.class));
        assertEquals(2, summary.getTestsFailedCount());
        assertTrue(results.stream().allMatch(result -> result.status() == CaseStatus.BROKEN));
        assertTrue(results.stream().allMatch(result -> result.failure() instanceof ResourceCleanupException));
        assertEquals(List.of("other resource closed"), events);
    }
    public static class BoundedCleanup {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder()
            .overrides(Map.of("timeout.cleanup", 100)).listener(REPORT).build();
        @Test void error(CaseContext context) {
            context.scope().registerResource(new ResourceRegistration("other driver", Ownership.FRAMEWORK_OWNED,
                budget -> events.add("other resource closed")));
            context.scope().registerResource(new ResourceRegistration("broken driver", Ownership.FRAMEWORK_OWNED,
                budget -> { throw new IllegalStateException("close failed"); }));
        }
        @Test void deadline(CaseContext context) {
            context.scope().registerResource(new ResourceRegistration("must not get fresh timeout", Ownership.FRAMEWORK_OWNED,
                budget -> fail("expired cleanup must not start another callback")));
            context.scope().registerResource(new ResourceRegistration("slow cooperative driver", Ownership.FRAMEWORK_OWNED,
                budget -> { while (!budget.expired()) Thread.onSpinWait(); }));
        }
    }
    @Test void configurationIsFrozenBeforeBodyAndInvalidConfigurationIsAttributable() {
        String original = System.getProperty("e2e.web.browser");
        try {
            System.setProperty("e2e.web.browser", "firefox");
            assertEquals(1, run(Snapshot.class).getTestsSucceededCount());
            assertEquals(Browser.FIREFOX, results.get(0).config().get(ConfigKeys.WEB_BROWSER));
            System.setProperty("e2e.web.browser", "invalid-browser");
            assertEquals(1, run(Snapshot.class).getTestsFailedCount());
            assertEquals("SNAPSHOT-1", results.get(1).caseId());
            assertEquals(FailurePhase.INITIALIZATION, results.get(1).failurePhase());
            assertNull(results.get(1).config());
        } finally {
            if (original == null) System.clearProperty("e2e.web.browser");
            else System.setProperty("e2e.web.browser", original);
        }
    }
    public static class Snapshot {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @Test @CaseId("SNAPSHOT-1") void snapshot(CaseContext context) {
            System.setProperty("e2e.web.browser", "webkit");
            assertEquals(Browser.FIREFOX, context.config().get(ConfigKeys.WEB_BROWSER));
        }
    }
    @Test void plainExtensionAnnotationDiscoversReportingWithoutExplicitWiring() {
        assertEquals(1, run(Annotated.class).getTestsSucceededCount());
        assertEquals("ANNOTATED-1", discoveredResults.get(0).caseId());
    }
    public static class DiscoveredReport implements CaseListener {
        @Override public void completed(CaseResult result) { discoveredResults.add(result); }
    }
    @org.junit.jupiter.api.extension.ExtendWith(E2eExtension.class)
    public static class Annotated {
        @Test @CaseId("ANNOTATED-1") void example(CaseContext context) { assertNotNull(context.scope()); }
    }
    @Test void stepReportingErrorCannotReplaceBusinessAssertion() {
        assertEquals(1, run(StepFailure.class).getTestsFailedCount());
        assertEquals("business failure", results.get(0).failure().getMessage());
        assertEquals(CaseStatus.FAILED, results.get(0).status());
        assertEquals(1, results.get(0).failure().getSuppressed().length);
    }
    public static class StepFailure {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT)
            .listener(new CaseListener() {
                @Override public void finished(StepDescription step, Throwable failure) {
                    throw new IllegalStateException("report sink unavailable");
                }
            }).build();
        @Test void example(CaseContext context) throws Exception {
            context.step("write business data", () -> { throw new AssertionError("business failure"); });
        }
    }
    @Test void teardownOnlyFailureIsBrokenAndCannotTurnTheJUnitTaskGreen() {
        assertEquals(1, run(TeardownFailure.class).getTestsFailedCount());
        assertEquals(CaseStatus.BROKEN, results.get(0).status());
        assertEquals(FailurePhase.CLEANUP, results.get(0).failurePhase());
        assertEquals("teardown assertion", results.get(0).failure().getCause().getMessage());
    }
    public static class TeardownFailure {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(REPORT).build();
        @Test void success() {}
        @AfterEach void teardown() { throw new AssertionError("teardown assertion"); }
    }
    static org.junit.platform.launcher.listeners.TestExecutionSummary run(Class<?> fixture) {
        var summary = new SummaryGeneratingListener();
        finishedInterrupted = false;
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(fixture)).build(), summary,
            new org.junit.platform.launcher.TestExecutionListener() {
                public void executionFinished(org.junit.platform.launcher.TestIdentifier test, org.junit.platform.engine.TestExecutionResult result) {
                    if (test.isTest()) finishedInterrupted = Thread.currentThread().isInterrupted();
                }
            });
        return summary.getSummary();
    }
}
