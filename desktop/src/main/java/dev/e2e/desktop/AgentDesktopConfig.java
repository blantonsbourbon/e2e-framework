package dev.e2e.desktop;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable process-layer configuration for the agent-desktop CLI.
 *
 * @param executable                native binary to invoke (never through a shell)
 * @param prefixArguments           fixed arguments placed before the command
 *                                  argument list (e.g. {@code --headed} or a
 *                                  {@code java -cp ...} launcher prefix)
 * @param workingDirectory          process working directory, or null to inherit
 * @param callTimeout               per-call timeout; nested budgets take
 *                                  {@code min(remaining, callTimeout)}
 * @param stateDirectory            dedicated state dir, exported to the child as
 *                                  {@code AGENT_DESKTOP_HOME}; must be absolute
 * @param maxStdoutBytes            retained-stdout cap; overflow rejects the call
 * @param maxStderrBytes            retained-stderr cap; overflow rejects the call
 * @param supportedProtocolVersions accepted envelope {@code version} values
 * @param expectedBinaryVersion     optional exact binary version requirement
 * @param environment               extra environment variables for the child
 * @param foregroundInput           whether keyboard/mouse-level commands
 *                                  ({@code type}, {@code double-click},
 *                                  {@code right-click}, …) are permitted;
 *                                  maps to {@code desktop.foreground-input} and
 *                                  is normally paired with the {@code --headed}
 *                                  prefix argument
 * @param sessionLockTimeout        bounded wait for the cross-process desktop
 *                                  session mutex; null means "no session lock"
 *                                  for standalone client use
 * @param sessionLockDir            directory holding the per-session lock file;
 *                                  null selects the well-known temp location
 */
public record AgentDesktopConfig(
        Path executable,
        List<String> prefixArguments,
        Path workingDirectory,
        Duration callTimeout,
        Path stateDirectory,
        int maxStdoutBytes,
        int maxStderrBytes,
        Set<String> supportedProtocolVersions,
        String expectedBinaryVersion,
        Map<String, String> environment,
        boolean foregroundInput,
        Duration sessionLockTimeout,
        Path sessionLockDir) {

    /** Defaults: 8 MiB stdout, 1 MiB stderr, contract version 2.6 only. */
    public static final int DEFAULT_MAX_STDOUT_BYTES = 8 * 1024 * 1024;
    public static final int DEFAULT_MAX_STDERR_BYTES = 1024 * 1024;
    public static final Set<String> DEFAULT_SUPPORTED_PROTOCOL_VERSIONS = Set.of("2.6");

    public AgentDesktopConfig {
        if (executable == null) {
            throw new ConfigError("agent-desktop executable path must not be null",
                    null, Map.of("key", "drivers.agent-desktop.path"));
        }
        prefixArguments = prefixArguments == null
                ? List.of() : List.copyOf(prefixArguments);
        if (prefixArguments.stream().anyMatch(a -> a == null || a.isEmpty())) {
            throw new ConfigError("prefix arguments must be non-empty strings",
                    null, Map.of("key", "desktop.prefix-arguments"));
        }
        if (callTimeout == null || callTimeout.isNegative() || callTimeout.isZero()) {
            throw new ConfigError("call timeout must be a positive duration",
                    null, Map.of("key", "timeouts.action",
                            "value", String.valueOf(callTimeout)));
        }
        if (stateDirectory != null && !stateDirectory.isAbsolute()) {
            throw new ConfigError(
                    "agent-desktop state directory must be an absolute path: "
                            + stateDirectory,
                    null, Map.of("key", "drivers.agent-desktop.state-dir",
                            "value", stateDirectory.toString()));
        }
        if (maxStdoutBytes <= 0 || maxStderrBytes <= 0) {
            throw new ConfigError("output caps must be positive",
                    null, Map.of("key", "desktop.output-caps",
                            "stdout", String.valueOf(maxStdoutBytes),
                            "stderr", String.valueOf(maxStderrBytes)));
        }
        supportedProtocolVersions = supportedProtocolVersions == null
                ? DEFAULT_SUPPORTED_PROTOCOL_VERSIONS
                : Set.copyOf(supportedProtocolVersions);
        if (supportedProtocolVersions.isEmpty()
                || supportedProtocolVersions.stream().anyMatch(v -> v == null || v.isBlank())) {
            throw new ConfigError("supported protocol versions must be non-empty strings",
                    null, Map.of("key", "desktop.protocol-versions"));
        }
        environment = environment == null ? Map.of() : Map.copyOf(environment);
        if (sessionLockTimeout != null
                && (sessionLockTimeout.isZero() || sessionLockTimeout.isNegative())) {
            throw new ConfigError("session lock timeout must be a positive duration",
                    null, Map.of("key", "desktop.session-lock.timeout",
                            "value", String.valueOf(sessionLockTimeout)));
        }
        if (sessionLockDir != null && !sessionLockDir.isAbsolute()) {
            throw new ConfigError(
                    "session lock directory must be an absolute path: " + sessionLockDir,
                    null, Map.of("key", "desktop.session-lock.dir",
                            "value", sessionLockDir.toString()));
        }
    }

    /** Minimal config: executable plus per-call timeout, all other defaults. */
    public static AgentDesktopConfig of(Path executable, Duration callTimeout) {
        return new AgentDesktopConfig(executable, List.of(), null, callTimeout,
                null, DEFAULT_MAX_STDOUT_BYTES, DEFAULT_MAX_STDERR_BYTES,
                DEFAULT_SUPPORTED_PROTOCOL_VERSIONS, null, Map.of(),
                false, null, null);
    }

    /**
     * Maps the core {@link E2eConfig} snapshot: {@code drivers.agent-desktop.path},
     * {@code drivers.agent-desktop.state-dir}, {@code timeouts.action} as the
     * per-call timeout, {@code timeouts.cleanup} as the session cleanup
     * budget, the desktop session-lock settings, and {@code --headed} plus
     * {@code foregroundInput} when foreground input is enabled.
     */
    public static AgentDesktopConfig fromE2eConfig(E2eConfig config) {
        if (config == null) {
            throw new ConfigError("E2eConfig must not be null",
                    null, Map.of("key", "e2e.config"));
        }
        String binary = config.agentDesktopPath();
        if (binary == null || binary.isBlank()) {
            throw new ConfigError(
                    "drivers.agent-desktop.path is not configured",
                    null, Map.of("key", "drivers.agent-desktop.path"));
        }
        Path stateDir = config.agentDesktopStateDir() == null
                ? null : Paths.get(config.agentDesktopStateDir());
        List<String> prefix = config.desktopForegroundInput()
                ? List.of("--headed") : List.of();
        Path lockDir = config.desktopSessionLockDir() == null
                ? null : Paths.get(config.desktopSessionLockDir());
        return new AgentDesktopConfig(
                Paths.get(binary), prefix, null, config.actionTimeout(),
                stateDir, DEFAULT_MAX_STDOUT_BYTES, DEFAULT_MAX_STDERR_BYTES,
                DEFAULT_SUPPORTED_PROTOCOL_VERSIONS, null, Map.of(),
                config.desktopForegroundInput(),
                config.desktopSessionLockTimeout(), lockDir);
    }

    public AgentDesktopConfig withPrefixArguments(List<String> args) {
        return new AgentDesktopConfig(executable, args, workingDirectory, callTimeout,
                stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withWorkingDirectory(Path dir) {
        return new AgentDesktopConfig(executable, prefixArguments, dir, callTimeout,
                stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withCallTimeout(Duration timeout) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                timeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withStateDirectory(Path dir) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, dir, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withMaxStdoutBytes(int bytes) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, bytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withMaxStderrBytes(int bytes) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, bytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withSupportedProtocolVersions(Set<String> versions) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                versions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withExpectedBinaryVersion(String version) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, version, environment,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withEnvironment(Map<String, String> env) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, env,
                foregroundInput, sessionLockTimeout, sessionLockDir);
    }

    /**
     * Enables or disables foreground keyboard/mouse input. Enabling also
     * ensures the {@code --headed} prefix argument is present so the CLI
     * actually runs in headed mode; disabling leaves the prefix untouched
     * (remove {@code --headed} explicitly via {@link #withPrefixArguments}
     * if it was added manually).
     */
    public AgentDesktopConfig withForegroundInput(boolean enabled) {
        List<String> prefix = prefixArguments;
        if (enabled && !prefix.contains("--headed")) {
            List<String> next = new java.util.ArrayList<>(prefix);
            next.add("--headed");
            prefix = List.copyOf(next);
        }
        return new AgentDesktopConfig(executable, prefix, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                enabled, sessionLockTimeout, sessionLockDir);
    }

    public AgentDesktopConfig withSessionLockTimeout(Duration timeout) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, timeout, sessionLockDir);
    }

    public AgentDesktopConfig withSessionLockDir(Path dir) {
        return new AgentDesktopConfig(executable, prefixArguments, workingDirectory,
                callTimeout, stateDirectory, maxStdoutBytes, maxStderrBytes,
                supportedProtocolVersions, expectedBinaryVersion, environment,
                foregroundInput, sessionLockTimeout, dir);
    }
}
