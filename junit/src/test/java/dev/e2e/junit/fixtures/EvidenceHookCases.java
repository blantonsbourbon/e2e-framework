package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import dev.e2e.junit.FailureEvidenceHook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Cases where failure-evidence capture itself fails: the hook error must be
 * recorded as a diagnostic and must never mask the primary failure.
 */
@ExtendWith(E2eExtension.class)
public class EvidenceHookCases {

    @Test
    void throwingEvidenceHookDoesNotMaskPrimary(CaseContext context) {
        context.addFailureEvidenceHook((FailureEvidenceHook) (ctx, failure) -> {
            throw new IllegalStateException("screenshot exploded");
        });
        context.resources().registerFrameworkOwned("fixture", "res-ev",
                Recorder.recordingCloseable("res-ev"));
        Recorder.EVENTS.add("body:throwingEvidenceHookDoesNotMaskPrimary");
        assertEquals(1, 2, "primary assertion failure");
    }

    @Test
    void multipleHooksAllRunAndFailuresAggregate(CaseContext context) {
        context.addFailureEvidenceHook((FailureEvidenceHook) (ctx, failure) ->
                Recorder.EVENTS.add("evidence:ok"));
        context.addFailureEvidenceHook((FailureEvidenceHook) (ctx, failure) -> {
            throw new IllegalStateException("hook two exploded");
        });
        Recorder.EVENTS.add("body:multipleHooksAllRunAndFailuresAggregate");
        throw new dev.e2e.core.error.AssertionFailure("primary");
    }
}
