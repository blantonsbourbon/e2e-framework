package dev.e2e.allure;

import dev.e2e.core.error.E2eError;
import dev.e2e.core.error.ErrorKind;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.core.step.StepListener;
import dev.e2e.core.step.StepStatus;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.StepResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;

/**
 * Bridges {@link dev.e2e.core.scope.CaseScope} steps and evidence onto the
 * official Allure runtime API ({@link AllureLifecycle}). One instance is
 * attached per case attempt by {@link AllureE2eExtension}; Allure's own
 * thread-local context tracks nesting, so steps started inside other steps
 * nest correctly and attachments land on the innermost open step — or on the
 * test case when no step is open.
 *
 * <p>Step status mapping mirrors the case-level convention: {@code PASSED} →
 * passed, {@code SKIPPED} → skipped, {@code FAILED} → failed for assertion
 * failures and broken for driver/protocol/environment/config/locator errors
 * (any non-assertion {@link E2eError} or unrecognized throwable).
 *
 * <p>All methods are best-effort: reporting failures are logged and swallowed
 * so they can never mask the primary test outcome.
 */
final class AllureStepReporter implements StepListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(AllureStepReporter.class);

    /** UUIDs of currently open Allure steps (innermost last). */
    private final Deque<OpenStep> openSteps = new ArrayDeque<>();

    private record OpenStep(String uuid, String name) {
    }

    @Override
    public void onStepStarted(Step step) {
        try {
            String uuid = UUID.randomUUID().toString();
            StepResult result = new StepResult()
                    .setName(step.name())
                    .setDescription(step.description());
            java.util.List<Parameter> parameters = new java.util.ArrayList<>();
            for (Map.Entry<String, Object> param : step.parameters().entrySet()) {
                parameters.add(new Parameter()
                        .setName(param.getKey())
                        .setValue(String.valueOf(param.getValue())));
            }
            result.setParameters(parameters);
            // 2-arg overload resolves the parent (current test/step) itself.
            Allure.getLifecycle().startStep(uuid, result);
            openSteps.addLast(new OpenStep(uuid, step.name()));
        } catch (RuntimeException | Error e) {
            LOGGER.warn("Failed to start Allure step '{}'", step.name(), e);
        }
    }

    @Override
    public void onStepFinished(Step step, StepStatus status, Throwable error) {
        // Steps normally finish LIFO; match by name from the tail so an
        // out-of-order finish still resolves the right Allure step.
        String uuid = null;
        boolean innermost = false;
        boolean first = true;
        var it = openSteps.descendingIterator();
        while (it.hasNext()) {
            OpenStep open = it.next();
            if (open.name().equals(step.name())) {
                uuid = open.uuid();
                // Descending iteration visits the innermost (most recently
                // started) step first.
                innermost = first;
                openSteps.remove(open);
                break;
            }
            first = false;
        }
        if (uuid == null) {
            return;
        }
        try {
            AllureLifecycle lifecycle = Allure.getLifecycle();
            lifecycle.updateStep(uuid, sr -> {
                sr.setStatus(mapStatus(status, error));
                StatusDetails details = statusDetails(error);
                if (details != null) {
                    sr.setStatusDetails(details);
                }
            });
            // Allure's thread context is a stack: only the innermost open step
            // may be popped. Out-of-order finishes keep their recorded status
            // but leave the step open rather than corrupting the stack.
            if (innermost) {
                lifecycle.stopStep(uuid);
            }
        } catch (RuntimeException | Error e) {
            LOGGER.warn("Failed to finish Allure step '{}'", step.name(), e);
        }
    }

    @Override
    public void onEvidence(Evidence evidence) {
        if (evidence == null || evidence.sensitive()) {
            // Sensitive evidence is never serialized to the report.
            return;
        }
        try (InputStream in = evidence.openContent()) {
            Allure.getLifecycle().addAttachment(
                    evidence.name(), evidence.mediaType(),
                    extensionOf(evidence.name()), in);
        } catch (Exception e) {
            LOGGER.warn("Failed to attach Allure evidence '{}'", evidence.name(), e);
        }
    }

    static Status mapStatus(StepStatus status, Throwable error) {
        return switch (status) {
            case PASSED -> Status.PASSED;
            case SKIPPED -> Status.SKIPPED;
            case FAILED -> isAssertion(error) ? Status.FAILED : Status.BROKEN;
        };
    }

    private static boolean isAssertion(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof AssertionError) {
            return true;
        }
        // The core taxonomy marks business assertion failures explicitly;
        // every other kind (driver, protocol, env, config, locator, cleanup)
        // is an infrastructure problem → broken.
        return error instanceof E2eError e2e && e2e.kind() == ErrorKind.ASSERTION;
    }

    private static StatusDetails statusDetails(Throwable error) {
        if (error == null) {
            return null;
        }
        StatusDetails details = new StatusDetails();
        details.setMessage(String.valueOf(error.getMessage()));
        details.setTrace(stackTrace(error));
        return details;
    }

    private static String stackTrace(Throwable error) {
        java.io.StringWriter sw = new java.io.StringWriter();
        error.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }

    private static String extensionOf(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
