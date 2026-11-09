package dev.e2e.allure;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.secret.Secrets;
import dev.e2e.junit.CaseResult;
import dev.e2e.junit.CaseResultListener;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.model.Label;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.TestResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Receives every completed {@link CaseResult} (emitted by
 * {@code E2eExtension} on the test thread, before the official JUnit-platform
 * adapter finalizes the Allure test case) and decorates the still-open Allure
 * test with the stable E2E case identity, diagnostics and the spec-mandated
 * status fix-ups.
 *
 * <h2>Status handling</h2>
 * The official adapter derives status from the JUnit outcome:
 * {@code AssertionError} → failed, any other failure → broken, aborted →
 * skipped. That already implements the spec mapping for body and init
 * failures. One gap remains: a <em>cleanup-only</em> failure never reaches
 * JUnit (bounded cleanup is intentionally non-throwing), so the adapter would
 * report {@code passed}. For {@link CaseResult.FailurePhase#CLEANUP} results
 * this reporter finalizes the Allure test itself — status {@code broken}
 * with the cleanup failure as status details — before the adapter's
 * {@code executionFinished} runs; the adapter's subsequent write becomes a
 * no-op because the test is no longer scheduled.
 *
 * <p>When a primary failure already exists, cleanup/evidence problems stay in
 * {@link CaseResult#diagnostics()} and are attached as diagnostic
 * attachments — they never mask the primary status.
 */
final class AllureCaseReporter implements CaseResultListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(AllureCaseReporter.class);

    @Override
    public void onCaseResult(CaseResult result) {
        try {
            AllureLifecycle lifecycle = Allure.getLifecycle();
            String testUuid = lifecycle.getCurrentTestCase().orElse(null);
            if (testUuid == null) {
                // Disabled/skipped-outside-execution cases have no open Allure
                // test on this thread — nothing to decorate.
                return;
            }
            decorate(lifecycle, testUuid, result);
            attachDiagnostics(lifecycle, result);
            if (isAssertionFailure(result)) {
                finalizeAs(lifecycle, testUuid, result, Status.FAILED,
                        "Assertion failure: ");
            } else if (isCleanupOnlyFailure(result)) {
                finalizeAsBroken(lifecycle, testUuid, result);
            }
        } catch (RuntimeException | Error e) {
            LOGGER.warn("Allure case reporting failed for '{}'", result.logicalCaseId(), e);
        }
    }

    private static boolean isCleanupOnlyFailure(CaseResult result) {
        return result.outcome() == CaseResult.Outcome.FAILED
                && result.phase() == CaseResult.FailurePhase.CLEANUP;
    }

    /**
     * The framework's {@code dev.e2e.core.error.AssertionFailure} is a
     * {@code RuntimeException}, not an {@link AssertionError} — the official
     * adapter would report it {@code broken}, but the spec maps assertion
     * failures to {@code failed} (断言不满足为 failed). This covers desktop
     * {@code Expectation} timeouts and any other framework assertion;
     * JUnit/AssertJ {@code AssertionError}s already map correctly and are
     * left to the adapter.
     */
    private static boolean isAssertionFailure(CaseResult result) {
        return result.outcome() == CaseResult.Outcome.FAILED
                && result.failure() instanceof dev.e2e.core.error.AssertionFailure;
    }

    private void decorate(AllureLifecycle lifecycle, String testUuid, CaseResult result) {
        E2eConfig config = E2eAllure.runConfig();
        lifecycle.updateTestCase(testUuid, tr -> {
            addParameter(tr, "case.id", result.caseId());
            if (result.paramKey() != null && !result.paramKey().isBlank()) {
                addParameter(tr, "case.param", result.paramKey());
            }
            // Rerun ordinal: attempts of one logical case stay distinguishable
            // while sharing case.id/case.param/historyId (A15).
            addParameter(tr, "case.attempt", String.valueOf(result.attempt()));
            addLabel(tr, "case.id", result.caseId());
            if (result.paramKey() != null && !result.paramKey().isBlank()) {
                addLabel(tr, "case.param", result.paramKey());
            }
            addLabel(tr, "case.attempt", String.valueOf(result.attempt()));
            // Execution provenance preserved through report merges (A14):
            // which node produced this shard and which run UUID it belongs to.
            addLabel(tr, "e2e.node", E2eAllure.nodeName());
            addLabel(tr, "e2e.shard", E2eAllure.RUN_ID);
            // Stable logical identity across runs: case id + param key plus
            // the dimensions that change result meaning (target, browser).
            // Deliberately excludes the attempt number — Allure groups
            // same-historyId results as retries of one logical test.
            String historyId = result.logicalCaseId()
                    + "@" + config.runTarget() + "/" + config.browser().name()
                            .toLowerCase(java.util.Locale.ROOT);
            tr.setHistoryId(historyId);
        });
    }

    private void attachDiagnostics(AllureLifecycle lifecycle, CaseResult result) {
        List<Throwable> diagnostics = result.diagnostics();
        for (int i = 0; i < diagnostics.size(); i++) {
            Throwable d = diagnostics.get(i);
            String name = "diagnostic-" + (i + 1) + ".txt";
            // Mask before serialization: stack traces and messages can embed
            // credentials (A16).
            String body = "phase=" + result.phase() + "\n" + d
                    + "\n\n" + stackTrace(d);
            byte[] bytes = Secrets.mask(body).getBytes(StandardCharsets.UTF_8);
            lifecycle.addAttachment(name, "text/plain", "txt", bytes);
        }
    }

    private void finalizeAsBroken(AllureLifecycle lifecycle, String testUuid,
                                  CaseResult result) {
        finalizeAs(lifecycle, testUuid, result, Status.BROKEN,
                "Cleanup-only failure: ");
    }

    /**
     * Finalizes the still-open Allure test with an explicit status before
     * the adapter's {@code executionFinished} runs; the adapter's subsequent
     * write is a no-op because the test is no longer scheduled.
     */
    private void finalizeAs(AllureLifecycle lifecycle, String testUuid,
                            CaseResult result, Status status, String prefix) {
        Throwable failure = result.failure();
        lifecycle.updateTestCase(testUuid, tr -> {
            tr.setStatus(status);
            StatusDetails details = new StatusDetails();
            details.setMessage(prefix
                    + (failure == null ? "unknown" : failure));
            if (failure != null) {
                details.setTrace(stackTrace(failure));
            }
            tr.setStatusDetails(details);
        });
        lifecycle.stopTestCase(testUuid);
        lifecycle.writeTestCase(testUuid);
    }

    private static void addParameter(TestResult tr, String name, String value) {
        if (tr.getParameters() == null) {
            tr.setParameters(new ArrayList<>());
        }
        tr.getParameters().add(new Parameter()
                .setName(name).setValue(value));
    }

    private static void addLabel(TestResult tr, String name, String value) {
        if (tr.getLabels() == null) {
            tr.setLabels(new ArrayList<>());
        }
        tr.getLabels().add(new Label().setName(name).setValue(value));
    }

    private static String stackTrace(Throwable error) {
        java.io.StringWriter sw = new java.io.StringWriter();
        error.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }
}
