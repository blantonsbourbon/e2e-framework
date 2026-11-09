package dev.e2e.core.config;

import dev.e2e.core.error.ConfigError;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Immutable, per-case configuration snapshot. Resolved through
 * {@link ConfigResolver} with precedence
 * case override &gt; JVM system property &gt; environment variable &gt;
 * environment config file &gt; framework defaults, then validated before any
 * driver is initialized. All fields are final; {@link #appArgs} is an
 * unmodifiable list.
 */
public record E2eConfig(
        String runTarget,
        String baseUrl,
        BrowserName browser,
        RunMode mode,
        String appPath,
        List<String> appArgs,
        boolean attachToExisting,
        String windowTitle,
        String windowAppName,
        String playwrightDriverPath,
        String agentDesktopPath,
        String agentDesktopStateDir,
        String agentDesktopVersion,
        List<String> agentDesktopProtocolVersions,
        boolean desktopForegroundInput,
        Duration desktopSessionLockTimeout,
        String desktopSessionLockDir,
        Duration actionTimeout,
        Duration assertionTimeout,
        Duration caseTimeout,
        Duration cleanupTimeout,
        int maxConcurrency,
        int maxReruns,
        String resultsDirectory,
        String allureResultsDirectory,
        AttachmentPolicy attachmentPolicy,
        boolean webTrace,
        boolean webVideo,
        boolean allowEmptySelection,
        boolean sensitiveScreenshots) {

    public E2eConfig {
        appArgs = appArgs == null ? List.of() : List.copyOf(appArgs);
        agentDesktopProtocolVersions = agentDesktopProtocolVersions == null
                ? List.of() : List.copyOf(agentDesktopProtocolVersions);
    }

    /** Framework defaults — must always pass {@link #validate()}. */
    public static E2eConfig defaults() {
        return new E2eConfig(
                "local",                     // run.target
                null,                       // base.url
                BrowserName.CHROMIUM,       // browser.name
                RunMode.HEADLESS,           // mode
                null,                       // app.path
                List.of(),                  // app.args
                false,                      // app.attach-existing
                null,                       // window.title
                null,                       // window.app-name
                null,                       // drivers.playwright.path
                null,                       // drivers.agent-desktop.path
                null,                       // drivers.agent-desktop.state-dir
                null,                       // drivers.agent-desktop.version
                List.of("2.6"),             // drivers.agent-desktop.protocol-versions
                false,                      // desktop.foreground-input
                Duration.ofMinutes(5),      // desktop.session-lock.timeout
                null,                       // desktop.session-lock.dir
                Duration.ofSeconds(30),     // timeouts.action
                Duration.ofSeconds(30),     // timeouts.assertion
                Duration.ofMinutes(5),      // timeouts.case
                Duration.ofSeconds(30),     // timeouts.cleanup
                1,                          // execution.concurrency
                0,                          // execution.max-reruns
                "build/reports/e2e",        // results.directory
                "build/allure-results",     // results.allure-directory
                AttachmentPolicy.ON_FAILURE, // attachments.policy
                false,                      // web.trace
                false,                      // web.video
                false,                      // execution.allow-empty
                true                        // attachments.sensitive-screenshots
        );
    }

    /**
     * Returns a copy of this snapshot with only {@code browser.name} replaced.
     * Used by session factories that pin a concrete engine for one case
     * (e.g. a browser-matrix parameter) without touching the frozen case
     * configuration.
     */
    public E2eConfig withBrowser(BrowserName browser) {
        return new E2eConfig(runTarget, baseUrl, browser, mode, appPath, appArgs,
                attachToExisting, windowTitle, windowAppName, playwrightDriverPath,
                agentDesktopPath, agentDesktopStateDir, agentDesktopVersion,
                agentDesktopProtocolVersions, desktopForegroundInput,
                desktopSessionLockTimeout, desktopSessionLockDir, actionTimeout,
                assertionTimeout, caseTimeout, cleanupTimeout, maxConcurrency,
                maxReruns, resultsDirectory, allureResultsDirectory,
                attachmentPolicy, webTrace, webVideo, allowEmptySelection,
                sensitiveScreenshots);
    }

    /**
     * Type- and conflict-level validation. Invoked by {@link ConfigResolver}
     * before the snapshot is handed out, i.e. before any driver init.
     *
     * @throws ConfigError when a value or combination is invalid
     */
    public void validate() {
        requireNonBlank(runTarget, "run.target");
        requireNonBlank(resultsDirectory, "results.directory");
        requireNonBlank(allureResultsDirectory, "results.allure-directory");
        requirePositive(actionTimeout, "timeouts.action");
        requirePositive(assertionTimeout, "timeouts.assertion");
        requirePositive(caseTimeout, "timeouts.case");
        requirePositive(cleanupTimeout, "timeouts.cleanup");
        if (maxConcurrency < 1) {
            throw new ConfigError("execution.concurrency must be >= 1",
                    null, Map.of("key", "execution.concurrency",
                            "value", String.valueOf(maxConcurrency)));
        }
        if (maxReruns < 0) {
            throw new ConfigError("execution.max-reruns must be >= 0",
                    null, Map.of("key", "execution.max-reruns",
                            "value", String.valueOf(maxReruns)));
        }
        requirePositive(desktopSessionLockTimeout, "desktop.session-lock.timeout");
        if (agentDesktopProtocolVersions.isEmpty()) {
            throw new ConfigError(
                    "drivers.agent-desktop.protocol-versions must list at least "
                            + "one supported envelope protocol version",
                    null, Map.of("key", "drivers.agent-desktop.protocol-versions"));
        }
        for (String v : agentDesktopProtocolVersions) {
            if (v == null || v.isBlank()) {
                throw new ConfigError(
                        "drivers.agent-desktop.protocol-versions must not contain "
                                + "blank entries",
                        null, Map.of("key", "drivers.agent-desktop.protocol-versions"));
            }
        }
        if (desktopSessionLockDir != null) {
            String dir = desktopSessionLockDir.trim();
            boolean absolute;
            try {
                absolute = !dir.isEmpty() && java.nio.file.Paths.get(dir).isAbsolute();
            } catch (java.nio.file.InvalidPathException e) {
                absolute = false;
            }
            if (!absolute) {
                throw new ConfigError(
                        "desktop.session-lock.dir must be an absolute path: " + dir,
                        null, Map.of("key", "desktop.session-lock.dir",
                                "value", desktopSessionLockDir));
            }
        }
        if (mode == RunMode.HEADLESS && desktopForegroundInput) {
            throw new ConfigError(
                    "desktop.foreground-input requires headed mode; "
                            + "headless cannot deliver foreground keyboard/mouse input",
                    null, Map.of("key", "desktop.foreground-input",
                            "conflict", "mode=" + mode));
        }
        if (attachToExisting && isBlank(windowTitle) && isBlank(windowAppName)) {
            throw new ConfigError(
                    "app.attach-existing requires window criteria "
                            + "(window.title or window.app-name) to identify the target window",
                    null, Map.of("key", "app.attach-existing"));
        }
        if (baseUrl != null) {
            validateBaseUrl(baseUrl);
        }
    }

    private static void validateBaseUrl(String value) {
        final URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new ConfigError("base.url is not a valid URI: " + value,
                    e, null, Map.of("key", "base.url", "value", value));
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            throw new ConfigError(
                    "base.url must be an absolute http(s) URL: " + value,
                    null, Map.of("key", "base.url", "value", value));
        }
    }

    private static void requireNonBlank(String value, String key) {
        if (isBlank(value)) {
            throw new ConfigError(key + " must not be blank",
                    null, Map.of("key", key));
        }
    }

    private static void requirePositive(Duration value, String key) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new ConfigError(key + " must be a positive duration",
                    null, Map.of("key", key,
                            "value", String.valueOf(value)));
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
