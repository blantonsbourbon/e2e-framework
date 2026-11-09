package dev.e2e.junit;

import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.config.ConfigResolver;
import dev.e2e.core.config.E2eConfig;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The single whole-case execution layer for the framework (spec: 显式启用的
 * 整条用例重跑由单一执行层负责，保留所有 Attempt、原始失败和关联信息).
 *
 * <h2>What it does</h2>
 * <ol>
 *   <li>Discovers the {@link TestPlan} and fails loudly when the selection
 *       contains <b>zero tests</b> — unless {@code execution.allow-empty}
 *       is enabled (A17: 零选中用例默认明确报错).</li>
 *   <li>Executes the request through the JUnit Platform once.</li>
 *   <li>When {@code execution.max-reruns > 0}, re-executes <em>only the test
 *       invocations that failed</em> — each rerun is a complete new JUnit
 *       execution (fresh {@code E2eExtension} init, fresh {@code CaseScope},
 *       fresh sessions), never a replay of individual actions. Reruns stop
 *       as soon as a case passes or the budget is exhausted.</li>
 *   <li>Every attempt emits its own {@link CaseResult} stamped with
 *       {@link CaseResult#attempt()} (1-based round number); case ID,
 *       parameter key and JUnit unique ID stay stable across attempts, so
 *       attempts are individually visible yet linked (A15).</li>
 * </ol>
 *
 * <p><b>No implicit retries:</b> with the default {@code max-reruns=0} this
 * runner performs exactly one pass — identical to a plain
 * {@code Launcher.execute}. Nothing in the framework retries non-idempotent
 * business actions; reruns are whole-case only and strictly opt-in.
 *
 * <h2>Usage</h2>
 * Prefer this over a bare {@code Launcher.execute} for CI and IDE runs that
 * should honor {@code execution.max-reruns}:
 * <pre>{@code
 * LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
 *         .selectors(selectClass(MyCases.class))
 *         .configurationParameter("junit.jupiter.extensions.autodetection.enabled", "true")
 *         .build();
 * E2eExecution.Run run = E2eExecution.run(request);
 * // run.results() — every attempt of every case, in execution order
 * // run.summary()  — JUnit summary of the LAST executed round
 * }</pre>
 *
 * <p>Rerun rounds re-select failed tests by their JUnit unique ID, so
 * parameterized/template invocations and method filters keep working; all
 * configuration parameters of the original request are inherited.
 */
public final class E2eExecution {

    private E2eExecution() {
    }

    /**
     * Outcome of an {@link #run} call.
     *
     * @param summary        JUnit summary of the final executed round (failed
     *                       tests that exhausted their rerun budget still
     *                       count as failures here)
     * @param results        every {@link CaseResult} emitted across all
     *                       attempts, in execution order
     * @param maxAttempts    highest attempt ordinal executed (1 when no
     *                       reruns happened)
     */
    public record Run(TestExecutionSummary summary, List<CaseResult> results,
                      int maxAttempts) {

        /** All results for one logical case ({@code caseId[paramKey]}). */
        public List<CaseResult> resultsFor(String logicalCaseId) {
            return results.stream()
                    .filter(r -> r.logicalCaseId().equals(logicalCaseId))
                    .toList();
        }

        /** The last emitted result for a logical case, if any. */
        public java.util.Optional<CaseResult> finalResult(String logicalCaseId) {
            List<CaseResult> matches = resultsFor(logicalCaseId);
            return matches.isEmpty()
                    ? java.util.Optional.empty()
                    : java.util.Optional.of(matches.get(matches.size() - 1));
        }
    }

    /**
     * Executes {@code request} once (plus up to {@code execution.max-reruns}
     * whole-case rerun rounds for still-failing tests) and returns every
     * recorded attempt.
     *
     * @throws IllegalStateException when the selection contains zero tests
     *         and {@code execution.allow-empty} is not enabled
     */
    public static Run run(LauncherDiscoveryRequest request) {
        return run(LauncherFactory.create(), request);
    }

    /**
     * As {@link #run(LauncherDiscoveryRequest)} with an explicit
     * {@link Launcher} (and optional extra listeners for the caller's own
     * observability — they receive every round's events).
     */
    public static Run run(Launcher launcher, LauncherDiscoveryRequest request,
                          TestExecutionListener... extraListeners) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        E2eConfig config = ConfigResolver.standard().resolve(CaseOverrides.empty());
        int maxReruns = config.maxReruns();

        // Zero-selection guard (A17): an empty plan is an explicit error by
        // default — a mistyped tag/filter must never report green.
        TestPlan plan = launcher.discover(request);
        long selected = plan.countTestIdentifiers(TestIdentifier::isTest);
        if (selected == 0 && !config.allowEmptySelection()) {
            throw new IllegalStateException(
                    "E2E execution selected zero test cases. Check the "
                            + "discovery selectors/filters, or set "
                            + "'" + dev.e2e.core.config.ConfigKeys.EXECUTION_ALLOW_EMPTY
                            + "=true' to allow empty selections explicitly.");
        }

        List<CaseResult> results = new CopyOnWriteArrayList<>();
        CaseResultListener collector = results::add;
        CaseResults.addListener(collector);
        try {
            LauncherDiscoveryRequest current = request;
            TestExecutionSummary lastSummary = null;
            int round = 0;
            try {
                while (true) {
                    round++;
                    Attempts.set(round);
                    SummaryGeneratingListener summaryListener =
                            new SummaryGeneratingListener();
                    launcher.execute(current, listeners(summaryListener,
                            extraListeners));
                    lastSummary = summaryListener.getSummary();
                    Set<String> failed = failedTestUniqueIds(lastSummary);
                    if (failed.isEmpty() || round > maxReruns) {
                        break;
                    }
                    // Whole-case rerun: a brand-new JUnit execution containing
                    // only the still-failing invocations.
                    current = rerunRequest(request, failed);
                }
            } finally {
                Attempts.set(1);
            }
            return new Run(lastSummary, List.copyOf(results), round);
        } finally {
            CaseResults.removeListener(collector);
        }
    }

    private static TestExecutionListener[] listeners(
            SummaryGeneratingListener summary, TestExecutionListener... extra) {
        TestExecutionListener[] all = new TestExecutionListener[extra.length + 1];
        all[0] = summary;
        System.arraycopy(extra, 0, all, 1, extra.length);
        return all;
    }

    /** Unique IDs of tests whose latest execution failed (containers excluded). */
    private static Set<String> failedTestUniqueIds(TestExecutionSummary summary) {
        Set<String> ids = new LinkedHashSet<>();
        for (TestExecutionSummary.Failure failure : summary.getFailures()) {
            TestIdentifier id = failure.getTestIdentifier();
            if (id != null && id.isTest()) {
                ids.add(id.getUniqueId());
            }
        }
        return ids;
    }

    /**
     * Builds the rerun-round request: only the failed unique IDs, inheriting
     * every configuration parameter (extension autodetection, display-name
     * generator, …) of the original request.
     */
    private static LauncherDiscoveryRequest rerunRequest(
            LauncherDiscoveryRequest original, Set<String> failedUniqueIds) {
        List<DiscoverySelector> selectors = new ArrayList<>();
        for (String uniqueId : failedUniqueIds) {
            selectors.add(DiscoverySelectors.selectUniqueId(uniqueId));
        }
        return LauncherDiscoveryRequestBuilder.request()
                .selectors(selectors)
                .parentConfigurationParameters(original.getConfigurationParameters())
                .build();
    }
}
