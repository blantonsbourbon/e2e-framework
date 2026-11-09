package dev.e2e.desktop;

import dev.e2e.core.ConfigException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/** Immutable native executable and per-call process limits. */
public record DesktopProcessConfig(List<String> executableCommand, Path workingDirectory, Path stateDirectory,
                                   Duration timeout, int stdoutLimitBytes, int stderrLimitBytes) {
    public DesktopProcessConfig {
        executableCommand = List.copyOf(executableCommand);
        if (executableCommand.isEmpty() || executableCommand.get(0).isBlank()) {
            throw new ConfigException("Desktop executable command must not be empty");
        }
        workingDirectory = Objects.requireNonNull(workingDirectory).toAbsolutePath().normalize();
        stateDirectory = Objects.requireNonNull(stateDirectory).toAbsolutePath().normalize();
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new ConfigException("Desktop call timeout must be positive");
        }
        if (stdoutLimitBytes <= 0 || stderrLimitBytes <= 0) {
            throw new ConfigException("Desktop output byte limits must be positive");
        }
    }

    /** Production configuration invokes the supplied native executable directly. */
    public DesktopProcessConfig(Path executable, Path workingDirectory, Path stateDirectory, Duration timeout) {
        this(List.of(executable.getParent() == null ? executable.toString() : executable.toAbsolutePath().normalize().toString()), workingDirectory, stateDirectory,
                timeout, 4 * 1024 * 1024, 64 * 1024);
    }
}
