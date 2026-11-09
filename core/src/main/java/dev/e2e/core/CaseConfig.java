package dev.e2e.core;

import java.util.*;

/** Immutable per-case configuration, resolved before constructing any driver. */
public final class CaseConfig {
    private final Map<ConfigKey<?>,Object> values;
    private CaseConfig(Map<ConfigKey<?>,Object> values) { this.values = Collections.unmodifiableMap(new HashMap<>(values)); }
    public static CaseConfig resolve(Map<String,?> overrides, Properties system,
                                     Map<String,String> environment, Map<String,?> environmentConfig) {
        Set<String> known = new HashSet<>();
        ConfigKeys.all().forEach(key -> known.add(key.name()));
        for (Map<String,?> source : List.of(environmentConfig, overrides)) {
            for (String name : source.keySet()) if (!known.contains(name))
                throw new ConfigException("Unknown configuration key: " + name);
        }
        Map<ConfigKey<?>,Object> values = new HashMap<>();
        for (ConfigKey<?> key : ConfigKeys.all()) {
            Object value = key.defaultValue();
            if (environmentConfig.containsKey(key.name())) value = environmentConfig.get(key.name());
            if (environment.containsKey(key.environmentVariable())) value = environment.get(key.environmentVariable());
            if (system.containsKey(key.systemProperty())) value = system.get(key.systemProperty());
            if (overrides.containsKey(key.name())) value = overrides.get(key.name());
            try {
                if (value == null && key.defaultValue() != null) throw new IllegalArgumentException("Required value cannot be null");
                values.put(key, value == null ? null : key.parse(value));
            }
            catch (RuntimeException failure) {
                throw new ConfigException("Invalid configuration for " + key.name(), failure, "INVALID_VALUE", Map.of("key", key.name()));
            }
        }
        if (values.get(ConfigKeys.DESKTOP_APPLICATION) != null && values.get(ConfigKeys.DESKTOP_ATTACH_PID) != null)
            throw new ConfigException("Choose desktop.application or desktop.attach.pid, not both");
        return new CaseConfig(values);
    }
    /** Loads UTF-8 .properties environment configuration; keys use their unprefixed names. */
    public static Map<String,String> load(java.nio.file.Path file) {
        Properties properties = new Properties();
        try (java.io.Reader reader = java.nio.file.Files.newBufferedReader(file)) { properties.load(reader); }
        catch (java.io.IOException failure) { throw new ConfigException("Cannot read environment configuration", failure); }
        Map<String,String> values = new HashMap<>();
        properties.stringPropertyNames().forEach(key -> values.put(key, properties.getProperty(key)));
        return Map.copyOf(values);
    }
    public static CaseConfig resolve(Map<String,?> overrides, Map<String,?> environmentConfig) {
        return resolve(overrides, System.getProperties(), System.getenv(), environmentConfig);
    }
    public static CaseConfig defaults() { return resolve(Map.of(), new Properties(), Map.of(), Map.of()); }
    @SuppressWarnings("unchecked") public <T> T get(ConfigKey<T> key) {
        if (!values.containsKey(key)) throw new IllegalArgumentException("Unknown configuration key");
        return (T) values.get(key);
    }
}
