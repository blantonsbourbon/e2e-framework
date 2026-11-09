package dev.e2e.core.config;

import dev.e2e.core.error.ConfigError;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

/**
 * Resolves {@link E2eConfig} through five precedence layers, highest first:
 * per-case override &gt; JVM system property &gt; environment variable &gt;
 * environment config file &gt; framework defaults.
 *
 * <p>System properties are looked up as {@code e2e.<key>} first, then the bare
 * canonical key. Environment variables are {@code E2E_} + key upper-cased with
 * {@code .}/{@code -} mapped to {@code _}. Config files are
 * {@code e2e.properties} on the classpath or an explicit path via
 * {@code e2e.config.file}/{@code E2E_CONFIG_FILE} (see {@link ConfigFiles}).
 *
 * <p>Every value is parsed to its declared type and the resulting snapshot is
 * validated by {@link E2eConfig#validate()} — all before any driver exists.
 * Type and conflict failures surface as {@link ConfigError} whose
 * {@code context} records the key, the layer it came from, and the raw value.
 */
public final class ConfigResolver {

    private static final String SYSTEM_PREFIX = "e2e.";
    private static final String ENV_PREFIX = "E2E_";

    private final Map<String, String> systemProperties;
    private final Map<String, String> environment;
    private final Map<String, String> fileProperties;

    private ConfigResolver(Map<String, String> systemProperties,
                           Map<String, String> environment,
                           Map<String, String> fileProperties) {
        this.systemProperties = Collections.unmodifiableMap(
                new HashMap<>(systemProperties));
        this.environment = Collections.unmodifiableMap(new HashMap<>(environment));
        this.fileProperties = Collections.unmodifiableMap(new HashMap<>(fileProperties));
    }

    /** Resolver bound to the real JVM system properties, env vars and config files. */
    public static ConfigResolver standard() {
        Map<String, String> sys = new HashMap<>();
        Properties props = System.getProperties();
        for (String name : props.stringPropertyNames()) {
            sys.put(name, props.getProperty(name));
        }
        return new ConfigResolver(sys, System.getenv(), ConfigFiles.loadStandard());
    }

    /** Resolver over explicit sources — used by tests and embedded callers. */
    public static ConfigResolver of(Map<String, String> environment,
                                    Map<String, String> fileProperties,
                                    Map<String, String> systemProperties) {
        return new ConfigResolver(
                systemProperties == null ? Map.of() : systemProperties,
                environment == null ? Map.of() : environment,
                fileProperties == null ? Map.of() : fileProperties);
    }

    /** Resolve with no per-case overrides. */
    public E2eConfig resolve() {
        return resolve(CaseOverrides.empty());
    }

    /**
     * Resolve and freeze a per-case snapshot. Type errors and conflicts throw
     * {@link ConfigError} here — before any driver is initialized.
     */
    public E2eConfig resolve(CaseOverrides overrides) {
        CaseOverrides effective = overrides == null ? CaseOverrides.empty() : overrides;
        rejectUnknownOverrideKeys(effective);

        E2eConfig defaults = E2eConfig.defaults();
        E2eConfig config = new E2eConfig(
                resolveString(ConfigKeys.RUN_TARGET, defaults.runTarget(), effective),
                resolve(ConfigKeys.BASE_URL, defaults.baseUrl(),
                        ConfigResolver::parseUrl, effective),
                resolveEnum(ConfigKeys.BROWSER_NAME, BrowserName.class, defaults.browser(), effective),
                resolveEnum(ConfigKeys.MODE, RunMode.class, defaults.mode(), effective),
                resolveString(ConfigKeys.APP_PATH, defaults.appPath(), effective),
                resolveList(ConfigKeys.APP_ARGS, defaults.appArgs(), effective),
                resolveBoolean(ConfigKeys.APP_ATTACH_EXISTING, defaults.attachToExisting(), effective),
                resolveString(ConfigKeys.WINDOW_TITLE, defaults.windowTitle(), effective),
                resolveString(ConfigKeys.WINDOW_APP_NAME, defaults.windowAppName(), effective),
                resolveString(ConfigKeys.DRIVERS_PLAYWRIGHT_PATH, defaults.playwrightDriverPath(), effective),
                resolveString(ConfigKeys.DRIVERS_AGENT_DESKTOP_PATH, defaults.agentDesktopPath(), effective),
                resolveString(ConfigKeys.DRIVERS_AGENT_DESKTOP_STATE_DIR, defaults.agentDesktopStateDir(), effective),
                resolveBoolean(ConfigKeys.DESKTOP_FOREGROUND_INPUT, defaults.desktopForegroundInput(), effective),
                resolveDuration(ConfigKeys.DESKTOP_SESSION_LOCK_TIMEOUT, defaults.desktopSessionLockTimeout(), effective),
                resolveString(ConfigKeys.DESKTOP_SESSION_LOCK_DIR, defaults.desktopSessionLockDir(), effective),
                resolveDuration(ConfigKeys.TIMEOUTS_ACTION, defaults.actionTimeout(), effective),
                resolveDuration(ConfigKeys.TIMEOUTS_ASSERTION, defaults.assertionTimeout(), effective),
                resolveDuration(ConfigKeys.TIMEOUTS_CASE, defaults.caseTimeout(), effective),
                resolveDuration(ConfigKeys.TIMEOUTS_CLEANUP, defaults.cleanupTimeout(), effective),
                resolveInt(ConfigKeys.EXECUTION_CONCURRENCY, defaults.maxConcurrency(), effective),
                resolveInt(ConfigKeys.EXECUTION_MAX_RERUNS, defaults.maxReruns(), effective),
                resolveString(ConfigKeys.RESULTS_DIRECTORY, defaults.resultsDirectory(), effective),
                resolveString(ConfigKeys.RESULTS_ALLURE_DIRECTORY, defaults.allureResultsDirectory(), effective),
                resolveEnum(ConfigKeys.ATTACHMENTS_POLICY, AttachmentPolicy.class,
                        defaults.attachmentPolicy(), effective),
                resolveBoolean(ConfigKeys.WEB_TRACE, defaults.webTrace(), effective),
                resolveBoolean(ConfigKeys.WEB_VIDEO, defaults.webVideo(), effective),
                resolveBoolean(ConfigKeys.EXECUTION_ALLOW_EMPTY,
                        defaults.allowEmptySelection(), effective),
                resolveBoolean(ConfigKeys.ATTACHMENTS_SENSITIVE_SCREENSHOTS,
                        defaults.sensitiveScreenshots(), effective));

        config.validate();
        return config;
    }

    // ---- layer lookup ----

    private record Raw(String value, String source) {
    }

    private Raw lookup(String key, CaseOverrides overrides) {
        String override = overrides.values().get(key);
        if (override != null) {
            return new Raw(override, "case-override");
        }
        String prefixed = systemProperties.get(SYSTEM_PREFIX + key);
        if (prefixed != null) {
            return new Raw(prefixed, "system-property");
        }
        String plain = systemProperties.get(key);
        if (plain != null) {
            return new Raw(plain, "system-property");
        }
        String env = environment.get(envName(key));
        if (env != null) {
            return new Raw(env, "env-var");
        }
        String file = fileProperties.get(key);
        if (file != null) {
            return new Raw(file, "config-file");
        }
        return null;
    }

    static String envName(String key) {
        return ENV_PREFIX + key.toUpperCase(Locale.ROOT)
                .replace('.', '_').replace('-', '_');
    }

    private void rejectUnknownOverrideKeys(CaseOverrides overrides) {
        for (String key : overrides.values().keySet()) {
            if (!KNOWN_KEYS.contains(key)) {
                throw new ConfigError("Unknown configuration key in case override: " + key,
                        null, Map.of("key", key, "source", "case-override"));
            }
        }
    }

    // ---- typed resolution ----

    private interface Parser<T> {
        T parse(String raw) throws Exception;
    }

    private <T> T resolve(String key, T defaultValue, Parser<T> parser,
                          CaseOverrides overrides) {
        Raw raw = lookup(key, overrides);
        if (raw == null) {
            return defaultValue;
        }
        try {
            return parser.parse(raw.value());
        } catch (Exception e) {
            throw configError(key, raw, e);
        }
    }

    private ConfigError configError(String key, Raw raw, Exception cause) {
        return new ConfigError(
                "Invalid value for config key '" + key + "' from " + raw.source()
                        + ": " + raw.value(),
                cause, null, Map.of(
                        "key", key,
                        "source", raw.source(),
                        "value", String.valueOf(raw.value())));
    }

    private String resolveString(String key, String defaultValue, CaseOverrides overrides) {
        return resolve(key, defaultValue, ConfigResolver::parseString, overrides);
    }

    private Duration resolveDuration(String key, Duration defaultValue, CaseOverrides overrides) {
        return resolve(key, defaultValue, ConfigResolver::parseDuration, overrides);
    }

    private int resolveInt(String key, int defaultValue, CaseOverrides overrides) {
        return resolve(key, defaultValue, ConfigResolver::parseInt, overrides);
    }

    private boolean resolveBoolean(String key, boolean defaultValue, CaseOverrides overrides) {
        return resolve(key, defaultValue, ConfigResolver::parseBoolean, overrides);
    }

    private List<String> resolveList(String key, List<String> defaultValue,
                                     CaseOverrides overrides) {
        return resolve(key, defaultValue, ConfigResolver::parseList, overrides);
    }

    private <E extends Enum<E>> E resolveEnum(String key, Class<E> type, E defaultValue,
                                              CaseOverrides overrides) {
        return resolve(key, defaultValue, raw -> parseEnum(raw, type), overrides);
    }

    // ---- parsers ----

    private static String parseString(String raw) {
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Duration parseDuration(String raw) {
        String v = raw.trim();
        try {
            return Duration.parse(v); // ISO-8601, e.g. PT30S
        } catch (RuntimeException ignored) {
            // fall through to suffix/plain-number forms
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(-?\\d+)(ms|s|m|h)?$").matcher(v);
        if (!m.matches()) {
            throw new IllegalArgumentException("Unparseable duration: " + raw);
        }
        long n = Long.parseLong(m.group(1));
        String unit = m.group(2) == null ? "ms" : m.group(2);
        return switch (unit) {
            case "ms" -> Duration.ofMillis(n);
            case "s" -> Duration.ofSeconds(n);
            case "m" -> Duration.ofMinutes(n);
            case "h" -> Duration.ofHours(n);
            default -> throw new IllegalArgumentException("Unparseable duration: " + raw);
        };
    }

    private static int parseInt(String raw) {
        return Integer.parseInt(raw.trim());
    }

    private static boolean parseBoolean(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> throw new IllegalArgumentException("Unparseable boolean: " + raw);
        };
    }

    private static List<String> parseList(String raw) {
        if (raw == null) {
            return List.of();
        }
        return java.util.Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> type) {
        return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
    }

    private static String parseUrl(String raw) {
        // Syntax check here so the error carries key/source/value context;
        // scheme validation happens in E2eConfig.validate().
        String v = raw.trim();
        try {
            URI.create(v);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid URL: " + raw, e);
        }
        return v;
    }

    // ---- known keys ----

    private static final java.util.Set<String> KNOWN_KEYS = java.util.Set.of(
            ConfigKeys.RUN_TARGET, ConfigKeys.BASE_URL, ConfigKeys.BROWSER_NAME,
            ConfigKeys.MODE, ConfigKeys.APP_PATH, ConfigKeys.APP_ARGS,
            ConfigKeys.APP_ATTACH_EXISTING, ConfigKeys.WINDOW_TITLE,
            ConfigKeys.WINDOW_APP_NAME, ConfigKeys.DRIVERS_PLAYWRIGHT_PATH,
            ConfigKeys.DRIVERS_AGENT_DESKTOP_PATH,
            ConfigKeys.DRIVERS_AGENT_DESKTOP_STATE_DIR,
            ConfigKeys.DESKTOP_FOREGROUND_INPUT, ConfigKeys.DESKTOP_SESSION_LOCK_TIMEOUT,
            ConfigKeys.DESKTOP_SESSION_LOCK_DIR, ConfigKeys.TIMEOUTS_ACTION,
            ConfigKeys.TIMEOUTS_ASSERTION, ConfigKeys.TIMEOUTS_CASE,
            ConfigKeys.TIMEOUTS_CLEANUP, ConfigKeys.EXECUTION_CONCURRENCY,
            ConfigKeys.EXECUTION_MAX_RERUNS, ConfigKeys.EXECUTION_ALLOW_EMPTY,
            ConfigKeys.RESULTS_DIRECTORY,
            ConfigKeys.RESULTS_ALLURE_DIRECTORY, ConfigKeys.ATTACHMENTS_POLICY,
            ConfigKeys.ATTACHMENTS_SENSITIVE_SCREENSHOTS,
            ConfigKeys.WEB_TRACE, ConfigKeys.WEB_VIDEO);
}
