package dev.e2e.junit.fixtures;

import dev.e2e.core.error.EnvironmentError;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** Cases that fail in different phases/kinds. */
@ExtendWith(E2eExtension.class)
public class FailingCases {

    @Test
    void assertionFails(CaseContext context) {
        Recorder.EVENTS.add("body:assertionFails");
        org.junit.jupiter.api.Assertions.assertEquals(1, 2, "deliberate");
    }

    @E2eCase(config = {"timeouts.action=not-a-duration"})
    @Test
    void invalidConfigFailsInit(CaseContext context) {
        Recorder.BODY_RAN = true;
    }

    @E2eCase(config = {"no-equals-sign"})
    @Test
    void malformedOverrideFailsInit() {
        Recorder.BODY_RAN = true;
    }

    @Test
    void environmentErrorInBody() {
        Recorder.EVENTS.add("body:environmentErrorInBody");
        throw new EnvironmentError("simulated missing driver",
                null, java.util.Map.of("driver", "agent-desktop"));
    }

    @Test
    void cleanupOnlyFailure(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "bad-close",
                Recorder.failingCloseable("bad-close"));
        Recorder.EVENTS.add("body:cleanupOnlyFailure");
    }

    @Test
    void primaryFailurePlusCleanupFailure(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "bad-close-2",
                Recorder.failingCloseable("bad-close-2"));
        Recorder.EVENTS.add("body:primaryFailurePlusCleanupFailure");
        throw new dev.e2e.core.error.AssertionFailure("business assertion broke");
    }

    @Test
    void unknownRuntimeFailure() {
        throw new IllegalStateException("something unexpected");
    }
}
