package dev.e2e.junit;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.EnvironmentError;

import java.util.Locale;
import java.util.Map;

/**
 * Environment support gate for explicitly-required capabilities. Only
 * requirements a case selects are checked: a case that never asks for
 * Desktop never triggers desktop dependency checks, while a case that does
 * ask on an unsupported OS/environment <em>fails</em> with an
 * {@link EnvironmentError} during init — it is never silently skipped green.
 *
 * <p>The default probe requires Windows ({@code os.name} containing
 * "windows"); the desktop module replaces it with the real interactive-
 * desktop/binary checks via {@link #install(Probe)}.
 */
public final class DesktopSupport {

    /** Environment gate; throws {@link EnvironmentError} when unsupported. */
    @FunctionalInterface
    public interface Probe {
        void check(E2eConfig config) throws EnvironmentError;
    }

    private static final Probe DEFAULT = DesktopSupport::checkOs;

    private static volatile Probe probe = DEFAULT;
    private static volatile boolean serviceLoaded;

    private DesktopSupport() {
    }

    private static void checkOs(E2eConfig config) {
        String osName = System.getProperty("os.name", "");
        if (!osName.toLowerCase(Locale.ROOT).contains("windows")) {
            throw new EnvironmentError(
                    "Desktop cases require a supported Windows interactive "
                            + "desktop; detected os.name='" + osName + "'",
                    null, Map.of("os.name", osName));
        }
    }

    /** Installs the probe used for all subsequent desktop requirement checks. */
    public static void install(Probe newProbe) {
        if (newProbe == null) {
            throw new IllegalArgumentException("probe must not be null");
        }
        probe = newProbe;
        serviceLoaded = true;
    }

    /** Restores the default OS-based probe; intended for test isolation. */
    public static void reset() {
        probe = DEFAULT;
        serviceLoaded = true;
    }

    /** Runs the installed probe; package-private entry for the extension. */
    static void check(E2eConfig config) {
        Probe current = probe;
        if (current == DEFAULT && !serviceLoaded) {
            current = loadServiceProvider();
        }
        current.check(config);
    }

    /**
     * Discovers a real probe via {@link java.util.ServiceLoader} — the
     * desktop module registers {@code DesktopPreflight} under
     * {@code META-INF/services/dev.e2e.junit.DesktopSupport$Probe}. Falls
     * back to the built-in OS check when no provider is on the classpath.
     */
    private static Probe loadServiceProvider() {
        synchronized (DesktopSupport.class) {
            if (serviceLoaded) {
                return probe;
            }
            serviceLoaded = true;
            try {
                java.util.ServiceLoader<Probe> loader =
                        java.util.ServiceLoader.load(Probe.class);
                for (Probe provider : loader) {
                    probe = provider;
                    return provider;
                }
            } catch (Throwable ignored) {
                // A broken provider must not take down the gate; the OS
                // default still applies.
            }
            return DEFAULT;
        }
    }
}
