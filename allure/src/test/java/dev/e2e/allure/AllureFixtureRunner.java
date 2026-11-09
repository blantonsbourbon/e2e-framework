package dev.e2e.allure;

import dev.e2e.junit.CaseResult;
import dev.e2e.junit.E2eExecution;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.nio.file.Path;
import java.util.List;

/**
 * Runs fixture classes through the real JUnit Platform with the full wiring a
 * consumer gets: service-loaded {@code AllureJunit5} extension (autodetection),
 * service-loaded Allure platform listener, {@code E2eExtension} and the
 * framework's step/evidence bridges. Each run writes Allure results into an
 * isolated {@code resultsDir}.
 *
 * <p>All runs go through {@link E2eExecution} — the single execution layer —
 * so {@code execution.max-reruns} applies here exactly as it would for a
 * consumer (ticket #14).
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

        return toRun(E2eExecution.run(LauncherFactory.create(), request), resultsDir);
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

        return toRun(E2eExecution.run(LauncherFactory.create(), request), null);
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

        return toRun(E2eExecution.run(LauncherFactory.create(), request), resultsDir);
    }

    private static Run toRun(E2eExecution.Run execution, Path resultsDir) {
        return new Run(execution.summary(), execution.results(), resultsDir);
    }
}
