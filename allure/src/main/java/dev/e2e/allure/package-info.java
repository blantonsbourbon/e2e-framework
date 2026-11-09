/**
 * Allure reporting integration for the E2E framework.
 *
 * <p>Wires the official Allure JUnit adapter ({@code allure-junit5} +
 * {@code allure-junit-platform}) to the framework's case lifecycle:
 * {@link dev.e2e.allure.E2eAllure} bootstraps the run (isolated per-shard
 * result directory keyed by a run UUID), {@link dev.e2e.allure.AllureE2eExtension}
 * attaches step/evidence recording to every case scope, and
 * {@link dev.e2e.allure.AllureCaseReporter} decorates each Allure test with
 * the stable case identity and enforces the spec status mapping — including
 * the cleanup-only-failure → broken fix-up the raw JUnit outcome cannot
 * express.
 *
 * <h2>Activation</h2>
 * Both bridges are service-registered: the JUnit extension activates through
 * extension auto-detection ({@code junit.jupiter.extensions.autodetection.enabled=true},
 * same as {@code E2eExtension}) and the lifecycle hook through JUnit platform
 * listener auto-registration. No test-code changes are required beyond the
 * usual {@code @ExtendWith(E2eExtension.class)} (or auto-detection) and
 * {@code CaseContext} injection.
 *
 * <h2>Results</h2>
 * Results are written to {@code <results.allure-directory>/<run-uuid>/} —
 * override with the {@code allure.results.directory} system property before
 * the launcher starts. Generate the HTML report with the pinned Allure
 * commandline tool ({@code allure generate <dir> -o <report>}); the module's
 * own tests exercise this end to end.
 */
package dev.e2e.allure;
