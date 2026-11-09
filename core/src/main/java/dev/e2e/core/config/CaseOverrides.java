package dev.e2e.core.config;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Per-case explicit configuration overrides — the highest-precedence layer.
 * Either build typed values with {@link #builder()} or supply raw canonical
 * key/value pairs with {@link #fromMap(Map)} (values are parsed and validated
 * by {@link ConfigResolver} like any other layer).
 */
public final class CaseOverrides {

    private final Map<String, String> values;

    private CaseOverrides(Map<String, String> values) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public static CaseOverrides empty() {
        return new CaseOverrides(Map.of());
    }

    public static CaseOverrides fromMap(Map<String, String> values) {
        return new CaseOverrides(values == null ? Map.of() : values);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Canonical key → raw string value, consumed by {@link ConfigResolver}. */
    public Map<String, String> values() {
        return values;
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    public static final class Builder {
        private final Map<String, String> values = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder runTarget(String v) { return put(ConfigKeys.RUN_TARGET, v); }
        public Builder baseUrl(String v) { return put(ConfigKeys.BASE_URL, v); }
        public Builder browser(BrowserName v) { return put(ConfigKeys.BROWSER_NAME, v); }
        public Builder mode(RunMode v) { return put(ConfigKeys.MODE, v); }
        public Builder appPath(String v) { return put(ConfigKeys.APP_PATH, v); }
        public Builder appArgs(List<String> v) { return put(ConfigKeys.APP_ARGS, v); }
        public Builder attachToExisting(boolean v) { return put(ConfigKeys.APP_ATTACH_EXISTING, v); }
        public Builder windowTitle(String v) { return put(ConfigKeys.WINDOW_TITLE, v); }
        public Builder windowAppName(String v) { return put(ConfigKeys.WINDOW_APP_NAME, v); }
        public Builder playwrightDriverPath(String v) { return put(ConfigKeys.DRIVERS_PLAYWRIGHT_PATH, v); }
        public Builder agentDesktopPath(String v) { return put(ConfigKeys.DRIVERS_AGENT_DESKTOP_PATH, v); }
        public Builder agentDesktopStateDir(String v) { return put(ConfigKeys.DRIVERS_AGENT_DESKTOP_STATE_DIR, v); }
        public Builder agentDesktopVersion(String v) { return put(ConfigKeys.DRIVERS_AGENT_DESKTOP_VERSION, v); }
        public Builder agentDesktopProtocolVersions(List<String> v) { return put(ConfigKeys.DRIVERS_AGENT_DESKTOP_PROTOCOL_VERSIONS, v); }
        public Builder desktopForegroundInput(boolean v) { return put(ConfigKeys.DESKTOP_FOREGROUND_INPUT, v); }
        public Builder actionTimeout(Duration v) { return put(ConfigKeys.TIMEOUTS_ACTION, v); }
        public Builder assertionTimeout(Duration v) { return put(ConfigKeys.TIMEOUTS_ASSERTION, v); }
        public Builder caseTimeout(Duration v) { return put(ConfigKeys.TIMEOUTS_CASE, v); }
        public Builder cleanupTimeout(Duration v) { return put(ConfigKeys.TIMEOUTS_CLEANUP, v); }
        public Builder maxConcurrency(int v) { return put(ConfigKeys.EXECUTION_CONCURRENCY, v); }
        public Builder maxReruns(int v) { return put(ConfigKeys.EXECUTION_MAX_RERUNS, v); }
        public Builder allowEmptySelection(boolean v) { return put(ConfigKeys.EXECUTION_ALLOW_EMPTY, v); }
        public Builder resultsDirectory(String v) { return put(ConfigKeys.RESULTS_DIRECTORY, v); }
        public Builder allureResultsDirectory(String v) { return put(ConfigKeys.RESULTS_ALLURE_DIRECTORY, v); }
        public Builder attachmentPolicy(AttachmentPolicy v) { return put(ConfigKeys.ATTACHMENTS_POLICY, v); }
        public Builder sensitiveScreenshots(boolean v) { return put(ConfigKeys.ATTACHMENTS_SENSITIVE_SCREENSHOTS, v); }
        public Builder webTrace(boolean v) { return put(ConfigKeys.WEB_TRACE, v); }
        public Builder webVideo(boolean v) { return put(ConfigKeys.WEB_VIDEO, v); }

        private Builder put(String key, String value) {
            if (value != null) {
                values.put(key, value);
            }
            return this;
        }

        private Builder put(String key, boolean value) {
            values.put(key, Boolean.toString(value));
            return this;
        }

        private Builder put(String key, int value) {
            values.put(key, Integer.toString(value));
            return this;
        }

        private Builder put(String key, Duration value) {
            if (value != null) {
                values.put(key, value.toString());
            }
            return this;
        }

        private Builder put(String key, Enum<?> value) {
            if (value != null) {
                values.put(key, value.name().toLowerCase(Locale.ROOT));
            }
            return this;
        }

        private Builder put(String key, List<String> value) {
            if (value != null) {
                values.put(key, String.join(",", value));
            }
            return this;
        }

        public CaseOverrides build() {
            return new CaseOverrides(values);
        }
    }
}
