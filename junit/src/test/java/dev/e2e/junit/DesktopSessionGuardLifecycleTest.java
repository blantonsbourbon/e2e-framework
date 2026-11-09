package dev.e2e.junit;

import dev.e2e.core.error.ErrorKind;
import dev.e2e.junit.fixtures.GuardedDesktopCases;
import dev.e2e.junit.fixtures.PassingCases;
import dev.e2e.junit.fixtures.Recorder;
import dev.e2e.junit.fixtures.RecordingDesktopSessionGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the cross-process desktop session mutex wiring in
 * {@link E2eExtension}: the guard is acquired before the case body and
 * released only after bounded cleanup, only for cases that explicitly
 * require Desktop, and a contended lock fails the case during INIT.
 */
class DesktopSessionGuardLifecycleTest {

    @BeforeEach
    void reset() {
        Recorder.reset();
        RecordingDesktopSessionGuard.reset();
        DesktopSupport.reset();
    }

    @AfterEach
    void cleanupStatics() {
        RecordingDesktopSessionGuard.reset();
        DesktopSupport.reset();
    }

    @Test
    void desktopCaseHoldsGuardAcrossWholeLifecycle() {
        DesktopSupport.install(config -> { }); // pretend supported
        FixtureRunner.Run run = FixtureRunner.run(GuardedDesktopCases.class);
        assertEquals(0, run.summary().getTestsFailedCount());
        assertEquals(CaseResult.Outcome.PASSED,
                FixtureRunner.only(run.results()).outcome());

        List<String> events = Recorder.EVENTS;
        int acquire = events.indexOf("guard:acquire");
        int body = events.indexOf("body:guardedDesktopCase");
        int release = events.indexOf("guard:release");
        assertTrue(acquire >= 0 && body > acquire,
                "guard must be acquired before the body: " + events);
        assertTrue(release > body,
                "guard must be released after the body/cleanup: " + events);
    }

    @Test
    void webOnlyCaseNeverTouchesTheDesktopGuard() {
        DesktopSupport.install(config -> { });
        FixtureRunner.Run run = FixtureRunner.runMethod(PassingCases.class,
                "plainPass");
        assertEquals(0, run.summary().getTestsFailedCount());
        assertFalse(Recorder.EVENTS.contains("guard:acquire"),
                "non-desktop case must not acquire the session lock: "
                        + Recorder.EVENTS);
        assertFalse(Recorder.EVENTS.contains("guard:release"));
    }

    @Test
    void contendedLockFailsCaseDuringInit() {
        DesktopSupport.install(config -> { });
        RecordingDesktopSessionGuard.mode = RecordingDesktopSessionGuard.Mode.TIMEOUT;
        FixtureRunner.Run run = FixtureRunner.run(GuardedDesktopCases.class);
        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = FixtureRunner.only(run.results());
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(ErrorKind.ENVIRONMENT, result.errorKind());
        assertEquals(CaseResult.FailurePhase.INIT, result.phase());
        assertFalse(Recorder.EVENTS.contains("body:guardedDesktopCase"),
                "body must not run when the session lock cannot be acquired");
    }
}
