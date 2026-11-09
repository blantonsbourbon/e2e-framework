package dev.e2e.examples;

import dev.e2e.core.step.Step;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Minimal demo: a plain JUnit 5 test obtains the per-case context through
 * {@link E2eExtension} injection. Real Web/Desktop session usage arrives with
 * those modules; the scope, frozen config, steps and bounded cleanup already
 * work end to end.
 */
@ExtendWith(E2eExtension.class)
class JunitExtensionExampleTest {

    @E2eCase(id = "examples.smoke")
    @Test
    void smoke(CaseContext context) {
        // Frozen, validated config snapshot — resolved before any driver init.
        assertNotNull(context.config());

        // Business steps and evidence flow through the case scope.
        try (var step = context.beginStep(Step.of("smoke-step"))) {
            step.succeed();
        }

        assertEquals("examples.smoke", context.caseId());
    }
}
