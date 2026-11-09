package dev.e2e.core.config;

import java.util.Locale;

/** Playwright browser engines supported by the Web module. */
public enum BrowserName {
    CHROMIUM,
    FIREFOX,
    WEBKIT;

    public static BrowserName parse(String raw) {
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
