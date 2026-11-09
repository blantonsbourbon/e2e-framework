package dev.e2e.junit;

/**
 * Capability a case explicitly requires. Only requirements that are actually
 * selected trigger environment checks — an unselected Desktop dependency is
 * never verified, so Web-only runs on any OS stay green.
 */
public enum CaseRequirement {
    /** Browser-based case; driver checks arrive with the web module. */
    WEB,
    /** Windows desktop case; requires a supported interactive Windows desktop. */
    DESKTOP
}
