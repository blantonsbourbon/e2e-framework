package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import dev.e2e.junit.FailureEvidenceHook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** Verifies lifecycle ordering: init → body → evidence → cleanup → result. */
@ExtendWith(E2eExtension.class)
public class LifecycleCases {

    @Test
    void failingCaseLifecycle(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "res-lc",
                Recorder.recordingCloseable("res-lc"));
        context.addFailureEvidenceHook((FailureEvidenceHook) (ctx, failure) ->
                Recorder.EVENTS.add("evidence"));
        Recorder.EVENTS.add("body:failingCaseLifecycle");
        throw new AssertionError("boom");
    }
}
