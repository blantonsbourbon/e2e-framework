package dev.e2e.allure.fixtures;

import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Fixture cases exercising every status path and the step/evidence bridges.
 * Executed through the real JUnit Platform by the module's own tests — never
 * directly by Gradle (see {@code excludeTestsMatching} in build.gradle).
 */
@ExtendWith(E2eExtension.class)
public class AllureCases {

    @Tag("smoke")
    @Test
    void passingWithStepsAndEvidence(CaseContext context) {
        try (StepHandle login = context.beginStep(Step.of("login",
                Map.of("user", "alice")))) {
            login.succeed();
        }
        try (StepHandle checkout = context.beginStep(
                Step.of("checkout", Map.of("cart.size", 3)))) {
            checkout.attach(Evidence.of("cart.txt", "text/plain",
                    "3 items".getBytes()));
            checkout.succeed();
        }
        context.attachEvidence(Evidence.of("run-note.txt", "text/plain",
                "case-level note".getBytes()));
        assertTrue(true);
    }

    @Test
    void assertionFailure(CaseContext context) {
        try (StepHandle step = context.beginStep(Step.of("verify-total"))) {
            step.fail(new AssertionError("total mismatch"));
        }
        assertEquals(1, 2, "deliberate assertion failure");
    }

    @Test
    void environmentFailure(CaseContext context) {
        throw new EnvironmentError("simulated missing driver binary",
                null, Map.of("driver", "agent-desktop"));
    }

    @Test
    void driverProtocolFailure() {
        throw new dev.e2e.core.error.DriverProtocolError("malformed envelope",
                null, Map.of("command", "snapshot"));
    }

    @Test
    void skippedByAssumption(CaseContext context) {
        assumeTrue(false, "precondition not met");
    }

    @E2eCase(config = {"timeouts.action=not-a-duration"})
    @Test
    void initConfigFailure(CaseContext context) {
    }

    @Test
    void cleanupOnlyFailure(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "bad-close",
                () -> {
                    throw new IllegalStateException("close failed");
                });
    }

    @Test
    void primaryFailurePlusCleanupFailure(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "bad-close-2",
                () -> {
                    throw new IllegalStateException("close failed");
                });
        assertEquals(1, 2, "primary assertion failure");
    }

    @Test
    void postCloseEvidence(CaseContext context) {
        // Evidence published while cleanup is running still lands on the live
        // report context (the Allure test is open until the platform finishes).
        context.resources().registerFrameworkOwned("fixture", "evidence-on-close",
                () -> context.attachEvidence(Evidence.of("late.txt",
                        "text/plain", "produced during cleanup".getBytes())));
    }

    @E2eCase(id = "math.add")
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void parameterized(int value, CaseContext context) {
        try (StepHandle step = context.beginStep(
                Step.of("add", Map.of("operand", value)))) {
            step.succeed();
        }
        assertTrue(value > 0);
    }
}
