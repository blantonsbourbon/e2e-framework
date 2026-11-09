package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.CaseRequirement;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** Desktop cases that record body execution for session-guard ordering tests. */
@ExtendWith(E2eExtension.class)
public class GuardedDesktopCases {

    @E2eCase(requires = CaseRequirement.DESKTOP)
    @Test
    void guardedDesktopCase(CaseContext context) {
        Recorder.EVENTS.add("body:guardedDesktopCase");
    }
}
