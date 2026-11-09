package dev.e2e.core.config;

import java.util.Locale;

/** Whether browser/desktop automation runs with a visible UI or headless. */
public enum RunMode {
    HEADED,
    HEADLESS;

    public static RunMode parse(String raw) {
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
