package dev.e2e.junit.fixtures;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.session.DesktopSessionGuard;

import java.util.Map;

/**
 * Test {@link DesktopSessionGuard} provider (registered via
 * {@code META-INF/services} in junit test resources): records acquire/release
 * ordering into {@link Recorder#EVENTS} so lifecycle tests can assert the
 * mutex wraps the whole case. {@link #mode} simulates a contended lock.
 */
public final class RecordingDesktopSessionGuard implements DesktopSessionGuard {

    public enum Mode { NORMAL, TIMEOUT }

    public static volatile Mode mode = Mode.NORMAL;

    /** Public no-arg constructor required by {@link java.util.ServiceLoader}. */
    public RecordingDesktopSessionGuard() {
    }

    public static void reset() {
        mode = Mode.NORMAL;
    }

    @Override
    public AutoCloseable acquireSession(E2eConfig config) {
        if (mode == Mode.TIMEOUT) {
            throw new EnvironmentError(
                    "simulated desktop session lock timeout",
                    "DESKTOP_SESSION_LOCK_TIMEOUT",
                    Map.of("path", "<test>"));
        }
        Recorder.EVENTS.add("guard:acquire");
        return () -> Recorder.EVENTS.add("guard:release");
    }
}
