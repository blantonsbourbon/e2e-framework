package dev.e2e.junit;

import dev.e2e.core.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.launcher.TagFilter;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.*;

class JUnitLauncherTest {
    static final List<CaseResult> results = new CopyOnWriteArrayList<>();
    static final List<String> events = new CopyOnWriteArrayList<>();
    static final CaseListener observer = new CaseListener() { public void completed(CaseResult result) { results.add(result); } };
    @BeforeEach void reset() { results.clear(); events.clear(); }

    @Test void retriesOnlyFailedInvocationAfterWholeCaseCleanupAndRetainsEveryAttempt() {
        var run = JUnitLauncher.builder().selectors(selectClass(Customers.class)).retries(1).build().execute();
        assertTrue(run.successful());
        assertEquals(0, run.exitCode());
        assertEquals(2, run.attempts().size());
        assertEquals(3, results.size());
        assertEquals(List.of("body:alpha:1", "close:alpha:1", "body:beta:1", "close:beta:1", "body:beta:2", "close:beta:2"), events);
        var beta = results.stream().filter(result -> result.parameterKey().equals("beta")).toList();
        assertEquals(List.of(1, 2), beta.stream().map(CaseResult::attempt).toList());
        assertEquals(List.of(CaseStatus.FAILED, CaseStatus.PASSED), beta.stream().map(CaseResult::status).toList());
        assertEquals("CUSTOMERS", beta.get(0).caseId());
        assertEquals("first beta attempt", beta.get(0).failure().getMessage());
        assertNotEquals(beta.get(0).executionId(), beta.get(1).executionId());
        assertEquals(1, run.attempts().get(1).invocations().size());
        assertNotNull(run.attempts().get(0).invocations().stream().filter(i -> i.failure() != null).findFirst().orElseThrow().failure());
    }
    @Test void defaultRetryIsZeroAndFailureRemainsNonzero() {
        var run = JUnitLauncher.builder().selectors(selectClass(Customers.class)).build().execute();
        assertFalse(run.successful());
        assertEquals(1, run.exitCode());
        assertEquals(1, run.attempts().size());
        assertEquals(2, results.size());
    }
    @Test void standardTagsMethodsAndParameterizedInvocationSelectorsAreHonored() {
        var run = JUnitLauncher.builder().selectors(selectIteration(selectMethod(Customers.class, "customer", "java.lang.String,dev.e2e.junit.CaseContext"), 0))
            .filters(TagFilter.includeTags("customers")).build().execute();
        assertTrue(run.successful());
        assertEquals(List.of("alpha"), results.stream().map(CaseResult::parameterKey).toList());
    }
    @Test void emptySelectionFailsWithoutRejectingTemplateOnlyPlans() {
        assertThrows(IllegalStateException.class, () -> JUnitLauncher.builder().selectors(selectClass(Customers.class))
            .filters(TagFilter.includeTags("absent")).build().execute());
        assertTrue(results.isEmpty());
        var disabled = JUnitLauncher.builder().selectors(selectClass(DisabledCase.class)).build().execute();
        assertTrue(disabled.successful(), "intentionally disabled case is selected, not empty");
        assertEquals(1, disabled.attempts().get(0).selected());
        var disabledTemplate = JUnitLauncher.builder().selectors(selectClass(DisabledTemplate.class)).build().execute();
        assertTrue(disabledTemplate.successful(), "disabled parameterized template is intentionally selected");
        assertEquals(1, disabledTemplate.attempts().get(0).selected());
        var broken = JUnitLauncher.builder().selectors(selectClass(BrokenSource.class)).build().execute();
        assertFalse(broken.successful(), "failed parameter source with no invocations cannot turn green");
    }
    @Test void configuredParallelismUsesActualIndependentJunitWorkers() {
        workers.clear(); gate = new CountDownLatch(2);
        var run = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> JUnitLauncher.builder()
            .selectors(selectClass(ConcurrentCases.class)).parallelism(2).build().execute());
        assertTrue(run.successful());
        assertEquals(2, workers.size());
    }
    @Test void simultaneousRequestsKeepTheirOwnAttemptMetadataWithoutProcessMutation() throws Exception {
        requestGate = new CountDownLatch(2);
        var observed = new CopyOnWriteArrayList<CaseResult>();
        requestResults = observed;
        String property = System.getProperty(JUnitLauncher.ATTEMPT_PARAMETER);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var runs = new ArrayList<Future<Long>>();
            for (int attempt : List.of(3, 7)) runs.add(workers.submit(() -> {
                var summary = new org.junit.platform.launcher.listeners.SummaryGeneratingListener();
                org.junit.platform.launcher.core.LauncherFactory.create().execute(org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(RequestCase.class)).configurationParameter(JUnitLauncher.ATTEMPT_PARAMETER, Integer.toString(attempt)).build(), summary);
                return summary.getSummary().getTestsSucceededCount();
            }));
            for (var run : runs) assertEquals(1, run.get(5, TimeUnit.SECONDS));
        } finally { workers.shutdownNow(); }
        assertEquals(Set.of(3, 7), new HashSet<>(observed.stream().map(CaseResult::attempt).toList()));
        assertEquals(property, System.getProperty(JUnitLauncher.ATTEMPT_PARAMETER));
    }
    static CountDownLatch requestGate;
    static List<CaseResult> requestResults;
    public static class RequestCase {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(new CaseListener() {
            public void completed(CaseResult result) { requestResults.add(result); }
        }).build();
        @Test void independent(CaseContext context) throws Exception {
            int attempt = context.scope().attempt();
            requestGate.countDown(); assertTrue(requestGate.await(2, TimeUnit.SECONDS));
            assertEquals(attempt, context.scope().attempt());
        }
    }
    @Test void configurationFailureRetainsRequestAttemptAndCaseIdentity() {
        var summary = new org.junit.platform.launcher.listeners.SummaryGeneratingListener();
        org.junit.platform.launcher.core.LauncherFactory.create().execute(org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request()
            .selectors(selectClass(BadConfig.class)).configurationParameter(JUnitLauncher.ATTEMPT_PARAMETER, "4").build(), summary);
        assertEquals(1, summary.getSummary().getTestsFailedCount());
        assertEquals(4, results.get(0).attempt());
        assertEquals("BAD-CONFIG", results.get(0).caseId());
        assertNull(results.get(0).config());
        assertEquals(FailurePhase.INITIALIZATION, results.get(0).failurePhase());
    }
    public static class BadConfig {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(Map.of("web.browser", "invalid"))
            .listener(observer).build();
        @Test @CaseId("BAD-CONFIG") void refuses() { fail("invalid configuration must fail initialization"); }
    }
    public static class Customers {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().listener(observer).build();
        @ParameterizedTest(name="{0}") @ValueSource(strings={"alpha", "beta"}) @CaseId("CUSTOMERS") @Tag("customers")
        void customer(String key, CaseContext context) {
            int attempt = context.scope().attempt();
            events.add("body:" + key + ":" + attempt);
            context.scope().registerResource(new ResourceRegistration("case", Ownership.FRAMEWORK_OWNED,
                budget -> events.add("close:" + key + ":" + attempt)));
            if (key.equals("beta") && attempt == 1) throw new AssertionError("first beta attempt");
        }
    }
    public static class DisabledCase { @Test @Disabled("intentional") void disabled() {} }
    @Disabled("intentional template")
    public static class DisabledTemplate {
        @ParameterizedTest @ValueSource(strings={"alpha"}) void disabled(String key) {}
    }
    public static class BrokenSource {
        @ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("source") void absent(String key) {}
        static java.util.stream.Stream<String> source() { throw new IllegalStateException("source failed"); }
    }
    static final Set<String> workers = ConcurrentHashMap.newKeySet();
    static CountDownLatch gate;
    public static class ConcurrentCases {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().build();
        @Test void first(CaseContext context) throws Exception { meet(context); }
        @Test void second(CaseContext context) throws Exception { meet(context); }
        void meet(CaseContext context) throws Exception {
            assertEquals(1, context.scope().attempt());
            assertEquals(2, context.config().get(ConfigKeys.PARALLELISM), "case snapshot reports actual launcher worker policy");
            workers.add(Thread.currentThread().getName());
            gate.countDown(); assertTrue(gate.await(2, TimeUnit.SECONDS), "both selected methods must overlap");
        }
    }
}
