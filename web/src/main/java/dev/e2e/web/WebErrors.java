package dev.e2e.web;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.EnvironmentError;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Maps Playwright/runtime failures onto the core error taxonomy. Missing or
 * unusable runtimes (driver, node, browser binaries, failed browser
 * provisioning) become {@link EnvironmentError}s with actionable install
 * instructions; explicitly misconfigured inputs (storage-state file, driver
 * path) become {@link ConfigError}s.
 */
final class WebErrors {

    static final String INSTALL_HINT =
            "Install the browser binaries by running './gradlew :web:installPlaywrightBrowsers' "
                    + "(downloads Chromium/Firefox/WebKit for the pinned Playwright version), "
                    + "or 'npx playwright install' with a matching Playwright version.";

    private WebErrors() {
    }

    /**
     * Wraps a failure raised while creating the driver or a browser context.
     * Failures whose cause chain indicates a missing/unusable runtime produce
     * an {@link EnvironmentError} carrying {@link #INSTALL_HINT}; everything
     * else becomes a {@link DriverOperationError} so genuine driver problems
     * keep a classified framework error with the original cause.
     */
    static RuntimeException runtime(String phase, RuntimeException e,
                                    E2eConfig config) {
        if (isMissingRuntime(e)) {
            return new EnvironmentError(
                    "Web runtime unavailable during '" + phase + "' "
                            + "(browser=" + config.browser() + ", mode=" + config.mode() + "): "
                            + firstLine(combinedMessage(e)) + " " + INSTALL_HINT,
                    e, null, Map.of(
                            "phase", phase,
                            "browser", String.valueOf(config.browser()),
                            "mode", String.valueOf(config.mode())));
        }
        return new DriverOperationError(
                "Playwright driver operation failed during '" + phase + "': "
                        + firstLine(combinedMessage(e)),
                e, null, Map.of("phase", phase));
    }

    /**
     * Any failure while launching the browser is an environment problem
     * (missing binaries, failed provisioning, no display): map it to
     * {@link EnvironmentError} with install instructions, preserving cause.
     */
    static EnvironmentError launchFailure(RuntimeException e, E2eConfig config) {
        return new EnvironmentError(
                "Web browser failed to launch "
                        + "(browser=" + config.browser() + ", mode=" + config.mode() + "): "
                        + firstLine(combinedMessage(e)) + " " + INSTALL_HINT,
                e, null, Map.of(
                        "phase", "browser-launch",
                        "browser", String.valueOf(config.browser()),
                        "mode", String.valueOf(config.mode())));
    }

    /**
     * True when the throwable's cause chain indicates the browser/driver
     * runtime itself is absent or could not be provisioned — as opposed to a
     * driver protocol or operation failure on a working runtime.
     */
    static boolean isMissingRuntime(Throwable e) {
        String message = combinedMessage(e);
        return message.contains("Executable doesn't exist")
                || message.contains("playwright install")
                || message.contains("download new browser")
                || message.contains("Failed to download")
                || message.contains("Failed to install browsers");
    }

    private static String combinedMessage(Throwable e) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                sb.append(t.getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    /** Validates an explicitly configured Playwright driver directory. */
    static void checkDriverPath(String configured) {
        Path dir = Path.of(configured);
        Path cli = dir.resolve("package").resolve("cli.js");
        if (!Files.isRegularFile(cli)) {
            throw new ConfigError(
                    "Configured Playwright driver path does not contain a driver "
                            + "(expected " + cli + "): " + configured,
                    null, Map.of("key", "drivers.playwright.path",
                            "value", configured));
        }
    }

    /** Validates an explicitly configured storage-state file. */
    static void checkStorageState(Path storageState) {
        if (!Files.isRegularFile(storageState)) {
            throw new ConfigError(
                    "Configured web storage-state file does not exist: "
                            + storageState,
                    null, Map.of("key", "web.storage-state",
                            "value", String.valueOf(storageState)));
        }
    }

    private static String firstLine(String message) {
        int nl = message.indexOf('\n');
        String line = nl < 0 ? message : message.substring(0, nl);
        return line.length() > 300 ? line.substring(0, 300) + "…" : line;
    }
}
