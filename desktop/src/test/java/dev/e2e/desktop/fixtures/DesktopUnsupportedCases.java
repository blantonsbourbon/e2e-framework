package dev.e2e.desktop.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.CaseRequirement;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.Test;

/**
 * A13 fixtures: explicitly selecting Desktop in an environment that cannot
 * serve it must FAIL the case during init — never skip to green.
 *
 * <p>These cases intentionally carry a broken driver configuration
 * ({@code drivers.agent-desktop.path} overridden to empty, and a path that
 * does not exist). They are executed only through
 * {@code DesktopChainVerificationTest}, which asserts the failure outcome;
 * they must never run green.
 */
public class DesktopUnsupportedCases {

    /** Missing driver path entirely → ConfigError via the DesktopSupport probe. */
    @E2eCase(requires = CaseRequirement.DESKTOP,
            config = {"drivers.agent-desktop.path="})
    @Test
    void desktopSelectionWithoutDriverPathFails(CaseContext context) {
        // Must never run: init fails before the body.
    }

    /** Configured but nonexistent binary → EnvironmentError via preflight. */
    @E2eCase(requires = CaseRequirement.DESKTOP,
            config = {"drivers.agent-desktop.path=/nonexistent/agent-desktop-xyz"})
    @Test
    void desktopSelectionWithMissingBinaryFails(CaseContext context) {
        // Must never run: preflight fails before the body.
    }
}
