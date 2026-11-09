package dev.e2e.examples;

import dev.e2e.core.FrameworkInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Scaffold smoke test for the examples module. Real Web/Desktop/cross-end
 * examples land in later tickets.
 */
class ScaffoldExampleTest {

    @Test
    void frameworkIsOnTheClasspath() {
        assertEquals("e2e-framework", FrameworkInfo.current().name());
    }
}
