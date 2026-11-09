package dev.e2e.junit;

/**
 * Capability a case explicitly requires. Only requirements that are actually
 * selected trigger environment checks — an unselected Desktop dependency is
 * never verified, so Web-only runs on any OS stay green.
 */
public enum CaseRequirement {
    /**
     * Browser-based case; gated by {@link WebSupport} — fails during init
     * when the web module is absent from the classpath or the configured
     * Playwright driver path is unusable.
     */
    WEB,
    /** Windows desktop case; requires a supported interactive Windows desktop. */
    DESKTOP
}
