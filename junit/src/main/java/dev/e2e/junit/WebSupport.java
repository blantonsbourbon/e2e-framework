package dev.e2e.junit;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.EnvironmentError;

import java.util.Map;

/**
 * Environment support gate for explicitly-required capabilities, mirroring
 * {@link DesktopSupport}. Only requirements a case selects are checked: a
 * case that never asks for Web never triggers web dependency checks.
 *
 * <p>The default probe verifies the web module
 * ({@code dev.e2e.web}) is on the classpath — selecting
 * {@code @E2eCase(requires = WEB)} without the {@code :web} dependency fails
 * during init with an actionable {@link EnvironmentError} instead of a
 * late {@code IllegalStateException} at the first {@code webSession()}
 * call. The web module replaces the probe via {@link #install(Probe)} /
 * {@code META-INF/services} with its real driver-config validation.
 */
public final class WebSupport {

    /** Environment gate; throws {@link EnvironmentError} when unsupported. */
    @FunctionalInterface
    public interface Probe {
        void check(E2eConfig config) throws EnvironmentError;
    }

    private static final Probe DEFAULT = WebSupport::checkWebModulePresent;

    private static volatile Probe probe = DEFAULT;
    private static volatile boolean serviceLoaded;

    private WebSupport() {
    }

    private static void checkWebModulePresent(E2eConfig config) {
        try {
            Class.forName("dev.e2e.web.WebSessionFactory");
        } catch (ClassNotFoundException | LinkageError e) {
            throw new EnvironmentError(
                    "Case requires WEB but the web module "
                            + "(dev.e2e.web / :web) is not on the classpath; "
                            + "add the web dependency or drop the WEB "
                            + "requirement",
                    e, null, Map.of("requirement", "WEB"));
        }
    }

    /** Installs the probe used for all subsequent web requirement checks. */
    public static void install(Probe newProbe) {
        if (newProbe == null) {
            throw new IllegalArgumentException("probe must not be null");
        }
        probe = newProbe;
        serviceLoaded = true;
    }

    /** Restores the default module-presence probe; test isolation only. */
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
     * Discovers a real probe via {@link java.util.ServiceLoader} — the web
     * module registers one under
     * {@code META-INF/services/dev.e2e.junit.WebSupport$Probe}. Falls back
     * to the module-presence check when no provider is on the classpath.
     */
    private static Probe loadServiceProvider() {
        synchronized (WebSupport.class) {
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
                // A broken provider must not take down the gate; the
                // module-presence default still applies.
            }
            return DEFAULT;
        }
    }
}
