package dev.e2e.core;

import java.util.function.Function;

/** A typed configuration key. Keys are declared by {@link ConfigKeys}. */
public final class ConfigKey<T> {
    private final String name;
    private final T defaultValue;
    private final Function<Object,T> parser;
    ConfigKey(String name, T defaultValue, Function<Object,T> parser) {
        this.name = name; this.defaultValue = defaultValue; this.parser = parser;
    }
    public String name() { return name; }
    public String systemProperty() { return "e2e." + name; }
    public String environmentVariable() { return "E2E_" + name.toUpperCase(java.util.Locale.ROOT).replace('.', '_'); }
    public T defaultValue() { return defaultValue; }
    T parse(Object value) { return parser.apply(value); }
}
