package dev.e2e.allure.fixtures;

import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.secret.Secrets;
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

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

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
    void frameworkAssertionFailure(CaseContext context) {
        // dev.e2e.core.error.AssertionFailure is a RuntimeException (not an
        // AssertionError) — the desktop Expectation path throws this type;
        // the reporter must still map it to Allure "failed", not "broken".
        throw new dev.e2e.core.error.AssertionFailure(
                "expectation not satisfied within budget",
                "ASSERTION_TIMEOUT", Map.of("subject", "demo-element"));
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

    // ---- ticket #14 hardening fixtures ----

    /** Seeded fake credential used by the secrets-masking case (A16). */
    public static final String FAKE_SECRET = "Sup3rSecretValue!";

    static final AtomicInteger FLAKY_ATTEMPTS = new AtomicInteger();

    public static void resetFlaky() {
        FLAKY_ATTEMPTS.set(0);
    }

    /**
     * Seeds a credential through every channel the framework serializes:
     * step parameters (sensitive name + embedded value), step text, text
     * evidence, a sensitive binary evidence item, and the failure message.
     * The case FAILS so statusDetails/diagnostics paths are exercised too.
     */
    @Test
    void sensitiveDataIsMasked(CaseContext context) {
        Secrets.register(FAKE_SECRET);
        try (StepHandle step = context.beginStep(Step.of(
                "login as " + FAKE_SECRET,
                Map.of("apiToken", FAKE_SECRET,
                        "note", "prefix-" + FAKE_SECRET + "-suffix",
                        "user", "bob")))) {
            step.attach(Evidence.of("step-creds.txt", "text/plain",
                    ("step password=" + FAKE_SECRET)
                            .getBytes(StandardCharsets.UTF_8)));
            step.attach(Evidence.of("opaque.bin", "application/octet-stream",
                    new byte[]{1, 2, 3, 4}, true));
            step.fail(new AssertionError("bad credentials: " + FAKE_SECRET));
        }
        context.attachEvidence(Evidence.of("creds.txt", "text/plain",
                ("password=" + FAKE_SECRET).getBytes(StandardCharsets.UTF_8)));
        assertEquals(1, 2, "deliberate failure carrying " + FAKE_SECRET);
    }

    /**
     * Attaches artifacts of every sensitivity class so tests can verify the
     * {@code attachments.sensitive-screenshots} policy end to end (A16).
     */
    @Test
    void sensitiveArtifactsRespectPolicy(CaseContext context) {
        context.attachEvidence(Evidence.of("shot.png", "image/png",
                "screenshot", new byte[]{(byte) 0x89, 'P', 'N', 'G'}, false));
        context.attachEvidence(Evidence.of("uia-tree.json", "application/json",
                "snapshot", "{\"root\":{}}".getBytes(StandardCharsets.UTF_8),
                false));
        context.attachEvidence(Evidence.of("plain-note.txt", "text/plain",
                "harmless".getBytes(StandardCharsets.UTF_8)));
    }

    /** Fails its first attempt only — for rerun/Allure history verification. */
    @Test
    void flakyPassesOnRerun() {
        if (FLAKY_ATTEMPTS.getAndIncrement() == 0) {
            throw new AssertionError("first attempt fails deliberately");
        }
    }
}
