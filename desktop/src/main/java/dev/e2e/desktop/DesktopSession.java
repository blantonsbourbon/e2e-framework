package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.budget.TimeoutBudgets;
import dev.e2e.core.config.ConfigKeys;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.resource.ResourceLedger;

import java.time.Duration;
import java.util.Map;

/**
 * A desktop session bound to one interactive desktop session lock: the unit
 * a Desktop or cross-end case works against. Opening a session runs
 * {@link DesktopPreflight} (binary, protocol, state dir, interactive
 * desktop), acquires the cross-process {@link DesktopSessionLock} for the
 * whole session lifetime, and creates the {@link AgentDesktopClient}.
 *
 * <p>Resource ownership: {@link #launchApp} registers every app scope in the
 * session {@link ResourceLedger}; {@link DesktopApp#close()} is
 * ownership-aware — framework-launched apps get {@code close-app} (which
 * also tears down their child windows/process tree), attached apps only
 * release this session's scope and keep running. Child windows and app data
 * are <em>not</em> individually tracked: they belong to the owning app and
 * are reclaimed by {@code close-app}; per-app data cleanup is an explicit
 * fixture concern (spec: 子窗口和应用数据清理通过显式 fixture 约定处理).
 *
 * <p>{@link #close()} releases apps (bounded by the cleanup timeout), then
 * the CLI client, then the session lock — in that order, so no input can be
 * delivered after the lock is dropped.
 */
public final class DesktopSession implements AutoCloseable {

    private final AgentDesktopConfig config;
    private final Duration cleanupTimeout;
    private final DesktopSessionLock sessionLock;
    private final AgentDesktopClient client;
    private final E2eConfig e2eConfig;
    private final DesktopBudgets budgets;
    private final ResourceLedger ledger = new ResourceLedger();
    private volatile boolean closed;

    private DesktopSession(AgentDesktopConfig config, Duration cleanupTimeout,
                           DesktopSessionLock sessionLock, AgentDesktopClient client,
                           E2eConfig e2eConfig, DesktopBudgets budgets) {
        this.config = config;
        this.cleanupTimeout = cleanupTimeout;
        this.sessionLock = sessionLock;
        this.client = client;
        this.e2eConfig = e2eConfig;
        this.budgets = budgets;
    }

    /**
     * Opens a session from the frozen case configuration: preflight, session
     * mutex, then the CLI client. The session holds the desktop mutex until
     * {@link #close()} — pair it with the case lifecycle (e.g. register the
     * session as a framework-owned resource or use
     * {@link #junitSessionFactory()}).
     */
    public static DesktopSession open(E2eConfig config) {
        return open(config, TimeoutBudgets.from(config));
    }

    /**
     * As {@link #open(E2eConfig)} with explicit case budgets: every desktop
     * action/assertion default becomes {@code min(case remaining, own cap)}
     * instead of a fresh per-call-timeout budget. The JUnit session factory
     * uses this overload so desktop work shares the case deadline.
     */
    public static DesktopSession open(E2eConfig config, TimeoutBudgets budgets) {
        if (config == null) {
            throw new ConfigError("E2eConfig must not be null",
                    null, Map.of("key", "e2e.config"));
        }
        if (budgets == null) {
            throw new ConfigError("TimeoutBudgets must not be null",
                    null, Map.of("key", "e2e.budgets"));
        }
        AgentDesktopConfig desktop = AgentDesktopConfig.fromE2eConfig(config);
        DesktopPreflight.INSTANCE.check(desktop);
        DesktopSessionLock lock = DesktopSessionLock.acquire(config);
        try {
            return new DesktopSession(desktop, config.cleanupTimeout(),
                    lock, new AgentDesktopClient(desktop), config,
                    DesktopBudgets.of(budgets));
        } catch (RuntimeException | Error e) {
            lock.close();
            throw e;
        }
    }

    /**
     * Opens a session from a standalone {@link AgentDesktopConfig}; the
     * session-lock timeout/dir come from {@code config.sessionLockTimeout()}
     * / {@code sessionLockDir()} (null timeout selects
     * {@link DesktopSessionLock#acquire(Duration, java.nio.file.Path)}
     * defaults via {@link E2eConfig} when built from one).
     */
    public static DesktopSession open(AgentDesktopConfig config) {
        return open(config, config == null ? null : config.sessionLockTimeout(),
                config == null ? null : config.sessionLockDir());
    }

    /**
     * Opens a session with explicit lock parameters (mainly tests). The
     * preflight probe still runs; pass
     * {@code -De2e.desktop.assume-interactive=true} on headless runners.
     */
    public static DesktopSession open(AgentDesktopConfig config,
                                      Duration lockTimeout,
                                      java.nio.file.Path lockDir) {
        if (config == null) {
            throw new ConfigError("AgentDesktopConfig must not be null",
                    null, java.util.Map.of("key", "desktop.config"));
        }
        Duration timeout = lockTimeout != null ? lockTimeout
                : config.sessionLockTimeout() != null ? config.sessionLockTimeout()
                : Duration.ofMinutes(5);
        DesktopPreflight.INSTANCE.check(config);
        DesktopSessionLock lock = DesktopSessionLock.acquire(timeout, lockDir);
        try {
            return new DesktopSession(config,
                    config.callTimeout() == null ? Duration.ofSeconds(30)
                            : config.callTimeout(),
                    lock, new AgentDesktopClient(config), null,
                    DesktopBudgets.standalone(config));
        } catch (RuntimeException | Error e) {
            lock.close();
            throw e;
        }
    }

    /**
     * JUnit seam: a {@code SessionFactory} creating one desktop session per
     * case scope. Install via
     * {@code CaseContext.installDesktopSessionFactory(DesktopSession.junitSessionFactory())};
     * the created session is registered framework-owned, so bounded cleanup
     * releases apps, client and session lock on every outcome.
     */
    public static dev.e2e.junit.SessionFactory junitSessionFactory() {
        // The case scope's shared TimeoutBudgets keep every desktop default
        // nested inside the remaining case budget (spec budget rule).
        return scope -> open(scope.config(), scope.timeoutBudgets());
    }

    /** The shared CLI client; all calls stay inside the session lock. */
    public AgentDesktopClient client() {
        ensureOpen();
        return client;
    }

    /** The held cross-process session mutex (diagnostics/tests). */
    public DesktopSessionLock sessionLock() {
        return sessionLock;
    }

    /** The session resource ledger (apps registered by launch/attach). */
    public ResourceLedger resources() {
        return ledger;
    }

    /**
     * The client diagnostics journal (action summary, stderr tail, last UIA
     * snapshots) — the data {@code DesktopFailureEvidence} publishes when a
     * case fails. Safe to read on a closed session.
     */
    public DesktopDiagnostics diagnostics() {
        return client.diagnostics();
    }

    /** Whether {@link #close()} has already run. */
    public boolean isClosed() {
        return closed;
    }

    public AgentDesktopConfig config() {
        return config;
    }

    /**
     * Launches (or attaches to, unless {@code --no-attach}) the app and
     * registers it for ownership-aware cleanup: framework-launched apps are
     * closed on {@link #close()}, attached instances only release scope.
     */
    public DesktopApp launchApp(LaunchSpec spec) {
        ensureOpen();
        DesktopApp app = DesktopApp.launch(client, spec);
        app.budgets(budgets);
        ledger.registerFrameworkOwned("desktop-app", app.name(), app);
        return app;
    }

    /**
     * Attaches to a running app by name. Registered for cleanup, but
     * {@link DesktopApp#close()} on an attached scope never kills the app —
     * only this session's references are released.
     */
    public DesktopApp attachApp(String appName) {
        ensureOpen();
        DesktopApp app = DesktopApp.attach(client, appName);
        app.budgets(budgets);
        ledger.registerFrameworkOwned("desktop-app", app.name(), app);
        return app;
    }

    // ---------- config-driven launch/attach/window selection ----------

    /**
     * Launches the app described by the frozen {@link E2eConfig}:
     * {@code app.path} + {@code app.args}, fresh instance unless
     * {@code app.attach-existing=true} (see
     * {@link LaunchSpec#fromE2eConfig(E2eConfig)}). Registered for
     * ownership-aware cleanup like {@link #launchApp(LaunchSpec)}.
     *
     * @throws IllegalStateException when this session was not opened from
     *         an {@link E2eConfig}
     */
    public DesktopApp launchConfiguredApp() {
        return launchApp(LaunchSpec.fromE2eConfig(requireE2eConfig()));
    }

    /**
     * Attaches to the running app named by {@code window.app-name}
     * (falling back to {@code app.path} when unset). The attached app is
     * never killed on cleanup — only this session's scope is released.
     *
     * @throws IllegalStateException when this session was not opened from
     *         an {@link E2eConfig}
     * @throws ConfigError when neither {@code window.app-name} nor
     *         {@code app.path} identifies an app
     */
    public DesktopApp attachConfiguredApp() {
        E2eConfig c = requireE2eConfig();
        String name = c.windowAppName() != null && !c.windowAppName().isBlank()
                ? c.windowAppName() : c.appPath();
        if (name == null || name.isBlank()) {
            throw new ConfigError(
                    "attaching to an existing app requires window.app-name "
                            + "or app.path in the configuration",
                    null, Map.of("key", ConfigKeys.WINDOW_APP_NAME));
        }
        return attachApp(name);
    }

    /**
     * Selects this app's operating window from configuration:
     * {@code window.title} binds by exact (case-insensitive) title via
     * {@link DesktopApp#windowByTitle}; unset falls back to
     * {@link DesktopApp#primaryWindow()}. Sessions not opened from an
     * {@link E2eConfig} always use {@code primaryWindow()}.
     */
    public DesktopWindow configuredWindow(DesktopApp app) {
        ensureOpen();
        String title = e2eConfig == null ? null : e2eConfig.windowTitle();
        if (title != null && !title.isBlank()) {
            return app.windowByTitle(title);
        }
        return app.primaryWindow();
    }

    private E2eConfig requireE2eConfig() {
        if (e2eConfig == null) {
            throw new IllegalStateException(
                    "this DesktopSession was not opened from an E2eConfig; "
                            + "config-driven launch requires "
                            + "DesktopSession.open(E2eConfig)");
        }
        return e2eConfig;
    }

    /**
     * Releases the session: framework-owned apps are closed (attached apps
     * survive), the client is closed, then the desktop session lock is
     * dropped — bounded by {@code timeouts.cleanup}. Idempotent.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            ledger.closeAll(TimeoutBudget.bounded(cleanupTimeout));
        } finally {
            client.close();
            sessionLock.close();
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("DesktopSession is closed");
        }
    }
}
