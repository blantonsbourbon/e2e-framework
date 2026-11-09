package dev.e2e.core.session;

import dev.e2e.core.config.E2eConfig;

/**
 * Cross-process guard for exclusive use of an interactive desktop session.
 * Implementations serialize every Desktop (and cross-end) case lifecycle on
 * the node: the returned handle must be held for the whole case — acquired
 * before any desktop session use and released only after bounded cleanup —
 * so two JVMs can never interleave keyboard/mouse input on one desktop.
 *
 * <p>Providers are discovered via {@link java.util.ServiceLoader}; the
 * desktop module ships the real implementation. When no provider is on the
 * classpath the guard is a no-op (there is no desktop driver to protect).
 * The guard is <em>not</em> a substitute for per-case state isolation:
 * independent state directories still contend on the same session lock.
 */
@FunctionalInterface
public interface DesktopSessionGuard {

    /** No-op guard for JVMs without a desktop driver on the classpath. */
    DesktopSessionGuard NOOP = config -> () -> { };

    /**
     * Acquires exclusive use of the interactive desktop session described by
     * {@code config}, waiting up to the configured lock timeout.
     *
     * @return a handle whose {@link AutoCloseable#close()} releases the
     *         session; must be closed exactly once per successful acquire
     * @throws dev.e2e.core.error.EnvironmentError when the lock cannot be
     *         acquired within the bounded timeout
     */
    AutoCloseable acquireSession(E2eConfig config);
}
