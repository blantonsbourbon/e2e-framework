package dev.e2e.core;

import java.util.*;
import java.net.URI;
import java.util.function.Function;
import java.time.Duration;
import java.nio.file.Path;
import java.util.Locale;

/** Supported configuration schema. */
public final class ConfigKeys {
    private ConfigKeys() {}
    public static final ConfigKey<Browser> WEB_BROWSER = new ConfigKey<>("web.browser", Browser.CHROMIUM,
        value -> value instanceof Browser b ? b : Browser.valueOf(value.toString().toUpperCase(Locale.ROOT)));
    public static final ConfigKey<Boolean> WEB_HEADED = new ConfigKey<>("web.headed", false, ConfigKeys::bool);
    public static final ConfigKey<Duration> ACTION_TIMEOUT = new ConfigKey<>("timeout.action", Duration.ofSeconds(10), ConfigKeys::duration);
    public static final ConfigKey<Path> DESKTOP_APPLICATION = new ConfigKey<>("desktop.application", null, ConfigKeys::path);
    public static final ConfigKey<Long> DESKTOP_ATTACH_PID = new ConfigKey<>("desktop.attach.pid", null, value -> {
        long pid = Long.parseLong(value.toString());
        if (pid <= 0) throw new IllegalArgumentException("PID must be positive");
        return pid;
    });
    public static final ConfigKey<Integer> RETRY_COUNT = new ConfigKey<>("retry.count", 0, value -> {
        int count = Integer.parseInt(value.toString());
        if (count < 0) throw new IllegalArgumentException("Retry count must not be negative");
        return count;
    });
    public static final ConfigKey<RunTarget> RUN_TARGET = key("run.target", RunTarget.WEB, v -> enumeration(RunTarget.class, v));
    public static final ConfigKey<URI> BASE_URL = key("base.url", URI.create("http://localhost"), v -> {
        URI uri = URI.create(v.toString());
        if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null)
            throw new IllegalArgumentException("Expected absolute HTTP URL");
        return uri;
    });
    public static final ConfigKey<Path> WEB_STORAGE_STATE = key("web.storage.state", null, ConfigKeys::path);
    public static final ConfigKey<Boolean> WEB_VIDEO = key("web.video", false, ConfigKeys::bool);
    public static final ConfigKey<Boolean> WEB_TRACE = key("web.trace", true, ConfigKeys::bool);
    public static final ConfigKey<Map<String,Object>> WEB_OPTIONS = key("web.options", Map.of(), ConfigKeys::options);
    public static final ConfigKey<Path> DESKTOP_BINARY = key("desktop.binary", Path.of("agent-desktop"), ConfigKeys::path);
    public static final ConfigKey<Path> DESKTOP_WORKING_DIRECTORY = key("desktop.working.directory", Path.of("."), ConfigKeys::path);
    public static final ConfigKey<Path> DESKTOP_STATE_DIRECTORY = key("desktop.state.directory", Path.of("build/desktop-state"), ConfigKeys::path);
    public static final ConfigKey<List<String>> DESKTOP_ARGUMENTS = key("desktop.arguments", List.of(), ConfigKeys::strings);
    public static final ConfigKey<String> DESKTOP_WINDOW_TITLE = key("desktop.window.title", "", ConfigKeys::text);
    public static final ConfigKey<Map<String,Object>> DESKTOP_WINDOW_OPTIONS = key("desktop.window.options", Map.of(), ConfigKeys::options);
    public static final ConfigKey<Boolean> DESKTOP_FOREGROUND_INPUT = key("desktop.foreground.input", false, ConfigKeys::bool);
    public static final ConfigKey<String> DESKTOP_SESSION = key("desktop.session", "default", v -> {
        String session = text(v);
        if (session.isBlank()) throw new IllegalArgumentException("Session must be nonblank");
        return session;
    });
    public static final ConfigKey<Duration> DESKTOP_LOCK_TIMEOUT = key("desktop.lock.timeout", Duration.ofSeconds(30), ConfigKeys::duration);
    public static final ConfigKey<Map<String,Object>> DESKTOP_OPTIONS = key("desktop.options", Map.of(), ConfigKeys::options);
    public static final ConfigKey<Duration> ASSERTION_TIMEOUT = key("timeout.assertion", Duration.ofSeconds(10), ConfigKeys::duration);
    public static final ConfigKey<Duration> CASE_TIMEOUT = key("timeout.case", Duration.ofMinutes(2), ConfigKeys::duration);
    public static final ConfigKey<Duration> CLEANUP_TIMEOUT = key("timeout.cleanup", Duration.ofSeconds(10), ConfigKeys::duration);
    public static final ConfigKey<Duration> DRIVER_TIMEOUT = key("timeout.driver", Duration.ofSeconds(30), ConfigKeys::duration);
    public static final ConfigKey<Integer> PARALLELISM = key("parallelism", 1, v -> {
        int parallelism = Integer.parseInt(v.toString());
        if (parallelism < 1) throw new IllegalArgumentException("Parallelism must be positive");
        return parallelism;
    });
    public static final ConfigKey<Path> RESULTS_DIRECTORY = key("results.directory", Path.of("build/allure-results"), ConfigKeys::path);
    public static final ConfigKey<EvidencePolicy> EVIDENCE_POLICY = key("evidence.policy", EvidencePolicy.FAILURE_ONLY, v -> enumeration(EvidencePolicy.class, v));
    public static final ConfigKey<Boolean> EVIDENCE_SCREENSHOTS = key("evidence.screenshots", true, ConfigKeys::bool);
    public static final ConfigKey<Boolean> EVIDENCE_SNAPSHOTS = key("evidence.snapshots", true, ConfigKeys::bool);
    public static final ConfigKey<Boolean> EVIDENCE_LOGS = key("evidence.logs", true, ConfigKeys::bool);
    public static final ConfigKey<List<String>> SENSITIVE_ENVIRONMENT = key("sensitive.environment", List.of(), ConfigKeys::strings);
    public static final ConfigKey<Boolean> EVIDENCE_SENSITIVE = key("evidence.sensitive", false, ConfigKeys::bool);
    public static final ConfigKey<List<String>> SENSITIVE_PARAMETERS = key("sensitive.parameters", List.of(), ConfigKeys::strings);

    private static <T> ConfigKey<T> key(String name, T fallback, Function<Object,T> parser) {
        return new ConfigKey<>(name, fallback, parser);
    }
    private static <T extends Enum<T>> T enumeration(Class<T> type, Object value) {
        return Enum.valueOf(type, value.toString().toUpperCase(Locale.ROOT));
    }
    private static String text(Object value) {
        if (!(value instanceof String text)) throw new IllegalArgumentException("Expected text");
        return text;
    }
    private static Path path(Object value) {
        if (!(value instanceof Path) && !(value instanceof String)) throw new IllegalArgumentException("Expected path");
        if (value.toString().isBlank()) throw new IllegalArgumentException("Path must be nonblank");
        return Path.of(value.toString());
    }
    private static List<String> strings(Object value) {
        // A scalar is one argument, never shell-split. Lists preserve argument boundaries.
        if (value instanceof String text) return List.of(text);
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException("Expected string list");
        for (Object item : list) if (!(item instanceof String)) throw new IllegalArgumentException("Expected string list");
        return list.stream().map(String.class::cast).toList();
    }
    private static Map<String,Object> options(Object value) {
        if (!(value instanceof Map<?,?> map)) throw new IllegalArgumentException("Expected options map");
        Map<String,Object> result = new LinkedHashMap<>();
        map.forEach((k,v) -> {
            if (!(k instanceof String name)) throw new IllegalArgumentException("Option keys must be strings");
            result.put(name, freeze(v));
        });
        return Collections.unmodifiableMap(result);
    }
    private static Object freeze(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Byte ||
            value instanceof Short || value instanceof Integer || value instanceof Long || value instanceof Float ||
            value instanceof Double || value instanceof java.math.BigDecimal || value instanceof java.math.BigInteger ||
            value instanceof Enum<?> || value instanceof Path || value instanceof URI || value instanceof Duration) return value;
        if (value instanceof Map<?,?>) return options(value);
        if (value instanceof List<?> list) return Collections.unmodifiableList(list.stream().map(ConfigKeys::freeze).toList());
        throw new IllegalArgumentException("Unsupported mutable option type: " + value.getClass().getName());
    }
    static Boolean bool(Object value) {
        if (value instanceof Boolean b) return b;
        if ("true".equalsIgnoreCase(value.toString())) return true;
        if ("false".equalsIgnoreCase(value.toString())) return false;
        throw new IllegalArgumentException("Expected true or false");
    }
    static Duration duration(Object value) {
        Duration result = value instanceof Duration d ? d : value.toString().matches("[+-]?[0-9]+")
            ? Duration.ofMillis(Long.parseLong(value.toString())) : Duration.parse(value.toString());
        if (result.isNegative() || result.isZero()) throw new IllegalArgumentException("Timeout must be positive");
        result.toNanos(); // Reject durations outside the monotonic timer range.
        return result;
    }
    public static List<ConfigKey<?>> all() {
        return List.of(WEB_BROWSER, WEB_HEADED, ACTION_TIMEOUT, DESKTOP_APPLICATION, DESKTOP_ATTACH_PID, RETRY_COUNT,
            RUN_TARGET, BASE_URL, WEB_STORAGE_STATE, WEB_VIDEO, WEB_TRACE, WEB_OPTIONS,
            DESKTOP_BINARY, DESKTOP_WORKING_DIRECTORY, DESKTOP_STATE_DIRECTORY, DESKTOP_ARGUMENTS, DESKTOP_WINDOW_TITLE,
            DESKTOP_WINDOW_OPTIONS, DESKTOP_FOREGROUND_INPUT, DESKTOP_SESSION, DESKTOP_LOCK_TIMEOUT, DESKTOP_OPTIONS,
            ASSERTION_TIMEOUT, CASE_TIMEOUT, CLEANUP_TIMEOUT, DRIVER_TIMEOUT, PARALLELISM, RESULTS_DIRECTORY,
            EVIDENCE_POLICY, EVIDENCE_SCREENSHOTS, EVIDENCE_SNAPSHOTS, EVIDENCE_LOGS, SENSITIVE_PARAMETERS, SENSITIVE_ENVIRONMENT, EVIDENCE_SENSITIVE);
    }
}
