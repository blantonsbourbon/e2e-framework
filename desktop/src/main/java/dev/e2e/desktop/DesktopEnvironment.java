package dev.e2e.desktop;

import dev.e2e.core.EnvironmentException;
import java.util.*;

/** Detectable platform facts; injectable only for process-contract tests on non-Windows nodes. */
public record DesktopEnvironment(String osName, String sessionName) {
    public DesktopEnvironment { Objects.requireNonNull(osName); }
    public static DesktopEnvironment current() {
        return new DesktopEnvironment(System.getProperty("os.name", ""), System.getenv("SESSIONNAME"));
    }
    public void requireInteractiveWindows() {
        if (!osName.toLowerCase(Locale.ROOT).startsWith("windows"))
            throw new EnvironmentException("Desktop requires an interactive Windows node; selected OS is " + osName,
                    null, "DESKTOP_UNSUPPORTED_OS", Map.of("os", osName));
        if (sessionName != null && sessionName.equalsIgnoreCase("Services"))
            throw new EnvironmentException("Desktop cannot run in Windows Session 0/Services; use a signed-in interactive user",
                    null, "DESKTOP_NOT_INTERACTIVE", Map.of("session", sessionName));
    }
}
