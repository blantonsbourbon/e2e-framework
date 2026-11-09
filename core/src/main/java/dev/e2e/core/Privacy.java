package dev.e2e.core;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Immutable known-secret policy, shared by producers and report adapters before writing bytes. */
public final class Privacy {
    private final List<String> values;
    private final Set<String> parameterNames;
    private final boolean sensitive;
    private Privacy(Object environmentNames, Object parameters, Object sensitiveScope) {
        var names = names(environmentNames);
        parameterNames = Set.copyOf(names(parameters).stream().map(value -> value.toLowerCase(Locale.ROOT)).toList());
        sensitive = !names.isEmpty() || !parameterNames.isEmpty() || Boolean.parseBoolean(String.valueOf(sensitiveScope));
        var secrets = new HashSet<String>();
        for (String name : names) {
            String value = System.getenv(name);
            if (value == null || value.isEmpty()) continue;
            // Parsers may normalize invalid values before including them in exception messages.
            for (String form : List.of(value, value.toLowerCase(Locale.ROOT), value.toUpperCase(Locale.ROOT))) {
                secrets.add(form);
                secrets.add(jsonEscape(form));
                secrets.add(URLEncoder.encode(form, StandardCharsets.UTF_8));
                secrets.add(form.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;"));
            }
        }
        secrets.remove("");
        values = secrets.stream().sorted(Comparator.comparingInt(String::length).reversed()).toList();
    }
    private Privacy(List<String> values, Set<String> parameterNames, boolean sensitive) {
        this.values = values; this.parameterNames = parameterNames; this.sensitive = sensitive;
    }
    public Privacy merge(Privacy other) {
        var secrets = new HashSet<>(values); secrets.addAll(other.values);
        var parameters = new HashSet<>(parameterNames); parameters.addAll(other.parameterNames);
        return new Privacy(secrets.stream().sorted(Comparator.comparingInt(String::length).reversed()).toList(),
            Set.copyOf(parameters), sensitive || other.sensitive);
    }
    public static Privacy from(CaseConfig config) {
        return new Privacy(config.get(ConfigKeys.SENSITIVE_ENVIRONMENT), config.get(ConfigKeys.SENSITIVE_PARAMETERS), config.get(ConfigKeys.EVIDENCE_SENSITIVE));
    }
    /** Resolves only privacy keys, so invalid unrelated configuration cannot expose initialization failures. */
    public static Privacy fromSources(Map<String,?> overrides, Map<String,?> environmentConfig) {
        return new Privacy(value(ConfigKeys.SENSITIVE_ENVIRONMENT, overrides, environmentConfig),
            value(ConfigKeys.SENSITIVE_PARAMETERS, overrides, environmentConfig), value(ConfigKeys.EVIDENCE_SENSITIVE, overrides, environmentConfig));
    }
    public static Privacy process() { return fromSources(Map.of(), Map.of()); }
    private static Object value(ConfigKey<?> key, Map<String,?> overrides, Map<String,?> environmentConfig) {
        Object fallback = environmentConfig.getOrDefault(key.name(), null);
        if (fallback == null) fallback = key.defaultValue();
        String environment = System.getenv(key.environmentVariable());
        Object result = System.getProperties().getOrDefault(key.systemProperty(), environment == null ? fallback : environment);
        return overrides.containsKey(key.name()) ? overrides.get(key.name()) : result;
    }
    private static List<String> names(Object value) {
        if (value == null) return List.of();
        Collection<?> items = value instanceof Collection<?> collection ? collection : List.of(value);
        return items.stream().flatMap(item -> Arrays.stream(String.valueOf(item).split(",")))
            .map(String::trim).filter(item -> !item.isEmpty()).distinct().toList();
    }
    public boolean sensitive() { return sensitive; }
    public Set<String> parameterNames() { return parameterNames; }
    public String redact(String text) {
        if (text == null) return null;
        for (String secret : values) text = text.replace(secret, "[REDACTED]");
        return text;
    }
    /** Only text can be reliably redacted; screenshots, recordings, archives and opaque media are suppressed. */
    public boolean permits(String mediaType) {
        if (!sensitive) return true;
        String type = mediaType.toLowerCase(Locale.ROOT).split(";", 2)[0].trim();
        return type.startsWith("text/") || Set.of("application/json", "application/xml", "application/yaml", "application/x-yaml").contains(type);
    }
    private static String jsonEscape(String value) {
        StringBuilder escaped = new StringBuilder();
        for (int index = 0; index < value.length(); index++) {
            char ch = value.charAt(index);
            switch (ch) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                default -> { if (ch < 32) escaped.append(String.format("\\u%04x", (int) ch)); else escaped.append(ch); }
            }
        }
        return escaped.toString();
    }
}
