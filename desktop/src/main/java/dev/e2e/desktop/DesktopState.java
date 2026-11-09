package dev.e2e.desktop;

import java.util.Locale;

/** Native semantic boolean properties; no inference from names or coordinates. */
public enum DesktopState {
    VISIBLE, ENABLED, CHECKED, FOCUSED, EXPANDED, SELECTED;
    String property() { return name().toLowerCase(Locale.ROOT); }
}
