package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Assumption-skipped case: cleanup must still run. */
@ExtendWith(E2eExtension.class)
public class AbortingCases {

    @Test
    void skippedByAssumption(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "res-abort",
                Recorder.recordingCloseable("res-abort"));
        Recorder.EVENTS.add("body:skippedByAssumption");
        assumeTrue(false, "precondition not met");
    }
}
