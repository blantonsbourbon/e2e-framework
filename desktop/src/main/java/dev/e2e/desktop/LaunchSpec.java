package dev.e2e.desktop;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable description of an application to {@code launch}: a name, bundle
 * id or filesystem path plus optional arguments, environment, working
 * directory and launch-mode flags. Mirrors the CLI's {@code launch} flags.
 */
public final class LaunchSpec {

    private final String app;
    private final List<String> args;
    private final Map<String, String> env;
    private final Path cwd;
    private final boolean activate;
    private final boolean noAttach;
    private final Duration timeout;

    private LaunchSpec(String app) {
        this.app = app;
        this.args = List.of();
        this.env = Map.of();
        this.cwd = null;
        this.activate = false;
        this.noAttach = false;
        this.timeout = Duration.ofSeconds(30);
    }

    private LaunchSpec(String app, List<String> args, Map<String, String> env,
                       Path cwd, boolean activate, boolean noAttach, Duration timeout) {
        this.app = app;
        this.args = args;
        this.env = env;
        this.cwd = cwd;
        this.activate = activate;
        this.noAttach = noAttach;
        this.timeout = timeout;
    }

    /** Application name, bundle id or path to launch/attach. */
    public static LaunchSpec of(String app) {
        if (app == null || app.isBlank()) {
            throw new IllegalArgumentException("app must not be blank");
        }
        return new LaunchSpec(app);
    }

    /**
     * Builds a launch spec from the frozen {@link E2eConfig}: {@code app.path}
     * is the app to launch, {@code app.args} are appended verbatim, and
     * {@code app.attach-existing=false} maps to {@code --no-attach} (a fresh
     * instance — the default); {@code true} leaves the CLI's default
     * attach-to-running-instance behaviour. The launch timeout is
     * {@code timeouts.action}.
     *
     * @throws ConfigError when {@code app.path} is not configured
     */
    public static LaunchSpec fromE2eConfig(E2eConfig config) {
        if (config == null) {
            throw new ConfigError("E2eConfig must not be null",
                    null, Map.of("key", "e2e.config"));
        }
        String app = config.appPath();
        if (app == null || app.isBlank()) {
            throw new ConfigError(
                    "app.path is not configured; set app.path (or "
                            + "E2E_APP_PATH) to the application path/name "
                            + "desktop cases should launch",
                    null, Map.of("key", "app.path"));
        }
        LaunchSpec spec = LaunchSpec.of(app).withTimeout(config.actionTimeout());
        for (String arg : config.appArgs()) {
            spec = spec.withArg(arg);
        }
        return config.attachToExisting() ? spec : spec.withNoAttach();
    }

    public String app() {
        return app;
    }

    public List<String> args() {
        return args;
    }

    public Map<String, String> env() {
        return env;
    }

    public Path cwd() {
        return cwd;
    }

    public boolean activate() {
        return activate;
    }

    public boolean noAttach() {
        return noAttach;
    }

    public Duration timeout() {
        return timeout;
    }

    public LaunchSpec withArg(String arg) {
        List<String> next = new ArrayList<>(args);
        next.add(arg);
        return new LaunchSpec(app, List.copyOf(next), env, cwd, activate, noAttach, timeout);
    }

    public LaunchSpec withArgs(String... args) {
        LaunchSpec s = this;
        for (String a : args) {
            s = s.withArg(a);
        }
        return s;
    }

    public LaunchSpec withEnv(String key, String value) {
        Map<String, String> next = new LinkedHashMap<>(env);
        next.put(key, value);
        return new LaunchSpec(app, args, Map.copyOf(next), cwd, activate, noAttach, timeout);
    }

    public LaunchSpec withCwd(Path cwd) {
        return new LaunchSpec(app, args, env, cwd, activate, noAttach, timeout);
    }

    /** Bring the app forward and wait for a window (takes the foreground). */
    public LaunchSpec withActivate() {
        return new LaunchSpec(app, args, env, cwd, true, noAttach, timeout);
    }

    /** Start a fresh instance instead of attaching to a running one. */
    public LaunchSpec withNoAttach() {
        return new LaunchSpec(app, args, env, cwd, activate, true, timeout);
    }

    public LaunchSpec withTimeout(Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        return new LaunchSpec(app, args, env, cwd, activate, noAttach, timeout);
    }
}
