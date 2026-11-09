package dev.e2e.core.config;

/**
 * Canonical configuration key names. These are the keys used in
 * {@code e2e.properties}, the keys accepted by
 * {@link CaseOverrides#fromMap(java.util.Map)}, and — for JVM system
 * properties — either the bare key or the {@code e2e.}-prefixed form.
 * Environment variables are derived automatically: {@code E2E_} + the key
 * upper-cased with {@code .} and {@code -} mapped to {@code _}
 * (e.g. {@code timeouts.action} → {@code E2E_TIMEOUTS_ACTION}).
 */
public final class ConfigKeys {

    public static final String RUN_TARGET = "run.target";
    public static final String BASE_URL = "base.url";
    public static final String BROWSER_NAME = "browser.name";
    public static final String MODE = "mode";
    public static final String APP_PATH = "app.path";
    public static final String APP_ARGS = "app.args";
    public static final String APP_ATTACH_EXISTING = "app.attach-existing";
    public static final String WINDOW_TITLE = "window.title";
    public static final String WINDOW_APP_NAME = "window.app-name";
    public static final String DRIVERS_PLAYWRIGHT_PATH = "drivers.playwright.path";
    public static final String DRIVERS_AGENT_DESKTOP_PATH = "drivers.agent-desktop.path";
    public static final String DRIVERS_AGENT_DESKTOP_STATE_DIR = "drivers.agent-desktop.state-dir";
    public static final String DESKTOP_FOREGROUND_INPUT = "desktop.foreground-input";
    public static final String DESKTOP_SESSION_LOCK_TIMEOUT = "desktop.session-lock.timeout";
    public static final String DESKTOP_SESSION_LOCK_DIR = "desktop.session-lock.dir";
    public static final String TIMEOUTS_ACTION = "timeouts.action";
    public static final String TIMEOUTS_ASSERTION = "timeouts.assertion";
    public static final String TIMEOUTS_CASE = "timeouts.case";
    public static final String TIMEOUTS_CLEANUP = "timeouts.cleanup";
    public static final String EXECUTION_CONCURRENCY = "execution.concurrency";
    public static final String EXECUTION_MAX_RERUNS = "execution.max-reruns";
    public static final String EXECUTION_ALLOW_EMPTY = "execution.allow-empty";
    public static final String RESULTS_DIRECTORY = "results.directory";
    public static final String RESULTS_ALLURE_DIRECTORY = "results.allure-directory";
    public static final String ATTACHMENTS_POLICY = "attachments.policy";
    public static final String ATTACHMENTS_SENSITIVE_SCREENSHOTS =
            "attachments.sensitive-screenshots";
    public static final String WEB_TRACE = "web.trace";
    public static final String WEB_VIDEO = "web.video";

    private ConfigKeys() {
    }
}
