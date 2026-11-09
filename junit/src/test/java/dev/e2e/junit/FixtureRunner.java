package dev.e2e.junit;

import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectMethod;
/**
 * Runs fixture classes through the real JUnit Platform and collects the
 * {@link CaseResult}s the extension emits, plus the platform summary.
 */
final class FixtureRunner {

    record Run(TestExecutionSummary summary, List<CaseResult> results) {
    }

    private FixtureRunner() {
    }

    static Run run(Class<?>... classes) {
        return runWith(LauncherDiscoveryRequestBuilder.request()
                .selectors(java.util.Arrays.stream(classes)
                        .map(DiscoverySelectors::selectClass).toList())
                .build());
    }

    static Run runMethod(Class<?> clazz, String methodName) {
        java.lang.reflect.Method method = java.util.Arrays.stream(
                        clazz.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "no method " + methodName + " on " + clazz));
        return runWith(LauncherDiscoveryRequestBuilder.request()
                .selectors(selectMethod(clazz.getName(), methodName,
                        method.getParameterTypes()))
                .build());
    }

    static Run runWith(LauncherDiscoveryRequest request) {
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

    static CaseResult only(List<CaseResult> results) {
        if (results.size() != 1) {
            throw new AssertionError("expected exactly 1 case result, got "
                    + results.size() + ": " + results);
        }
        return results.get(0);
    }

    static Optional<CaseResult> find(List<CaseResult> results, String caseId) {
        return results.stream().filter(r -> r.caseId().equals(caseId)).findFirst();
    }

}
