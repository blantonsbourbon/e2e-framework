package dev.e2e.allure;

import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/**
 * Service-loaded {@link TestExecutionListener} whose only job is to run
 * {@link E2eAllure#install()} as early as possible — at JUnit launcher
 * creation, before the official Allure adapter instantiates its own listener
 * and snapshots the {@code allure.results.directory} configuration. Installs
 * are idempotent; every other lifecycle event is delegated to the official
 * {@code allure-junit-platform} listener.
 */
public class E2eAllureTestExecutionListener implements TestExecutionListener {

    public E2eAllureTestExecutionListener() {
        E2eAllure.install();
    }

    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        E2eAllure.install();
    }

    @Override
    public void executionStarted(TestIdentifier testIdentifier) {
        // Intentionally empty: the official adapter owns test lifecycle events.
    }
}
