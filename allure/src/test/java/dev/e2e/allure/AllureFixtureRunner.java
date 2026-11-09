package dev.e2e.allure;

import dev.e2e.junit.CaseResult;
import dev.e2e.junit.CaseResultListener;
import dev.e2e.junit.CaseResults;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Runs fixture classes through the real JUnit Platform with the full wiring a
 * consumer gets: service-loaded {@code AllureJunit5} extension (autodetection),
 * service-loaded Allure platform listener, {@code E2eExtension} and the
 * framework's step/evidence bridges. Each run writes Allure results into an
 * isolated {@code resultsDir}.
 */
final class AllureFixtureRunner {

    record Run(TestExecutionSummary summary, List<CaseResult> results, Path resultsDir) {
    }

    private AllureFixtureRunner() {
    }

    static Run run(Path resultsDir, Class<?>... classes) {
        // Bind the shared Allure lifecycle to this run's directory BEFORE the
        // launcher instantiates its service-loaded listeners — the official
        // adapter captures the lifecycle at construction time.
        E2eAllure.useResultsDirectory(resultsDir);
        E2eAllure.install();

        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(java.util.Arrays.stream(classes)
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
            return new Run(summaryListener.getSummary(), List.copyOf(results), resultsDir);
        } finally {
            CaseResults.removeListener(listener);
        }
    }

    /**
     * Runs fixtures relying purely on {@link E2eAllure#install()} service
     * wiring: the shard directory is derived from {@code e2e.results.
     * allure-directory} + {@link E2eAllure#RUN_ID} and published via the
     * {@code allure.results.directory} system property.
     */
    static Run runInstalledOnly(Class<?>... classes) {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(java.util.Arrays.stream(classes)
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
            return new Run(summaryListener.getSummary(), List.copyOf(results), null);
        } finally {
            CaseResults.removeListener(listener);
        }
    }

    static Run runMethod(Path resultsDir, Class<?> clazz, String methodName) {
        java.lang.reflect.Method method = java.util.Arrays.stream(clazz.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "no method " + methodName + " on " + clazz));
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectMethod(clazz.getName(), methodName,
                        method.getParameterTypes()))
                .configurationParameter(
                        "junit.jupiter.extensions.autodetection.enabled", "true")
                .build();

        E2eAllure.useResultsDirectory(resultsDir);
        E2eAllure.install();

        List<CaseResult> results = new CopyOnWriteArrayList<>();
        CaseResultListener listener = results::add;
        CaseResults.addListener(listener);
        try {
            Launcher launcher = LauncherFactory.create();
            SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
            launcher.execute(request, summaryListener);
            return new Run(summaryListener.getSummary(), List.copyOf(results), resultsDir);
        } finally {
            CaseResults.removeListener(listener);
        }
    }
}
