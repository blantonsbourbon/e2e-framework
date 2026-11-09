package dev.e2e.desktop.fixtures;

import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.step.Step;
import dev.e2e.desktop.AgentDesktopClient;
import dev.e2e.desktop.DesktopApp;
import dev.e2e.desktop.DesktopSession;
import dev.e2e.desktop.DesktopWindow;
import dev.e2e.desktop.FakeDesktopEnvironment;
import dev.e2e.desktop.LaunchSpec;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ticket #13 fixtures: failure-evidence and cleanup semantics exercised
 * through the REAL JUnit Platform + Allure integration by
 * {@code DesktopEvidenceVerificationTest} against
 * {@link FakeDesktopEnvironment}'s fake agent-desktop binary.
 *
 * <p>Never run directly by Gradle ({@code excludeTestsMatching} in
 * build.gradle). Every case is a plain {@code @E2eCase}: the desktop
 * session's own preflight gates driver problems, while method-level
 * overrides cover the init-failure paths.
 */
@E2eCase
public class DesktopEvidenceCases {

    private static final String MAIN_TITLE = "E2E Fixture";

    private static String app() {
        return FakeDesktopEnvironment.fixtureAppPath();
    }

    private static DesktopSession session(CaseContext context) throws Exception {
        return (DesktopSession) context.desktopSession();
    }

    /**
     * A9/A11: a business assertion failure after real desktop actions must
     * stay {@code failed} (never broken), keep the original error visible,
     * and carry the desktop evidence bundle — action summary (with the
     * typed value redacted), driver stderr and the last UIA snapshot.
     */
    @Test
    void assertionFailureCapturesDesktopEvidence(CaseContext context)
            throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app;
        try (StepHandle step = context.beginStep(
                Step.of("launch-fixture-app", Map.of("app", app())))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);

        try (StepHandle step = context.beginStep(Step.of("enter-secret"))) {
            window.byAutomationId("NameField")
                    .setText("s3cr3t-value", context.actionBudget());
            step.succeed();
        }
        try (StepHandle step = context.beginStep(Step.of("click-save"))) {
            window.byAutomationId("SaveButton").click(context.actionBudget());
            step.succeed();
        }
        // Force one more fresh observation so the retained "last snapshot"
        // reflects post-action state.
        window.snapshot();

        String actual = window.byAutomationId("ResultLabel")
                .value(context.assertionBudget());
        assertEquals("a-value-that-never-matches", actual,
                "deliberate assertion failure");
    }

    /**
     * A9: a driver-level failure (scripted {@code ok:false} envelope on
     * {@code click}) is a broken result — the original driver error stays
     * visible and the action summary records the failed command.
     */
    @Test
    void driverOperationFailureIsBroken(CaseContext context) throws Exception {
        FakeDesktopEnvironment.writeScript("""
                {"errors":[{"command":"click","code":"ACTION_FAILED",
                 "message":"injected click failure","delivery":"not_delivered",
                 "retry":"safe"}]}
                """);
        DesktopSession desktop = session(context);
        DesktopApp app = desktop.launchApp(LaunchSpec.of(app()));
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);
        window.byAutomationId("NameField")
                .setText("x", context.actionBudget());
        window.byAutomationId("SaveButton").click(context.actionBudget());
    }

    /**
     * A9: the desktop session itself failing to open (missing driver binary)
     * is an init-adjacent body failure classified ENVIRONMENT → broken; no
     * session exists, so the evidence hook must no-op cleanly.
     */
    @E2eCase(config = {"drivers.agent-desktop.path=/nonexistent/agent-desktop-bin"})
    @Test
    void sessionOpenFailureIsBroken(CaseContext context) throws Exception {
        session(context); // throws EnvironmentError inside the body
    }

    /** A9: invalid per-case config fails during INIT and is still recorded. */
    @E2eCase(config = {"timeouts.action=not-a-duration"})
    @Test
    void initConfigFailureIsRecorded(CaseContext context) {
        // Must never run: init fails before the body.
    }

    /** A11: only cleanup fails → the Allure result must be broken. */
    @Test
    void cleanupOnlyFailureIsBroken(CaseContext context) {
        context.resources().registerFrameworkOwned("fixture", "bad-close",
                () -> {
                    throw new IllegalStateException("desktop cleanup failed");
                });
    }

    /**
     * A9/A11: primary assertion failure + cleanup failure → the primary
     * status is kept and the cleanup problem lands as a diagnostic
     * attachment, never masking the assertion.
     */
    @Test
    void primaryFailurePlusCleanupFailureKeepsPrimary(CaseContext context)
            throws Exception {
        context.resources().registerFrameworkOwned("fixture", "bad-close-2",
                () -> {
                    throw new IllegalStateException("desktop cleanup failed");
                });
        DesktopSession desktop = session(context);
        DesktopApp app = desktop.launchApp(LaunchSpec.of(app()));
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);
        String actual = window.byAutomationId("ResultLabel")
                .value(context.assertionBudget());
        assertEquals("never-matches", actual);
    }

    /**
     * A11 on the failure path: an app the framework launched is reaped by
     * bounded cleanup while an app attached from outside the session keeps
     * running. Verified post-run by {@code DesktopEvidenceVerificationTest}
     * against the fake driver's state.
     */
    @Test
    void ownedAppReapedAttachedSurvivesOnFailure(CaseContext context)
            throws Exception {
        // A user-provided app launched OUTSIDE the session scope (raw client,
        // same mechanism as DesktopSessionTest).
        AgentDesktopClient raw = new AgentDesktopClient(
                FakeDesktopEnvironment.clientConfig());
        DesktopApp userApp = DesktopApp.launch(raw,
                LaunchSpec.of(FakeDesktopEnvironment.PARTIAL_APP));

        DesktopSession desktop = session(context);
        DesktopApp attached = desktop.attachApp(userApp.name());
        assertFalse(attached.owned(), "attach must not claim ownership");
        DesktopApp owned = desktop.launchApp(LaunchSpec.of(app()));
        assertTrue(owned.owned());
        DesktopWindow window = owned.windowByTitle(MAIN_TITLE);
        window.snapshot(); // leave a UIA observation for the evidence hook
        raw.close(); // the user app outlives this client; state is in the fake

        fail("deliberate failure after owned+attached apps are registered");
    }

    /**
     * Cancellation path: an assumption abort stops the case but must still
     * run best-effort evidence capture and bounded cleanup — the desktop
     * action summary is attached even though the outcome is skipped.
     */
    @Test
    void abortedCaseStillCapturesEvidence(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app = desktop.launchApp(LaunchSpec.of(app()));
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);
        window.snapshot();
        org.junit.jupiter.api.Assumptions.assumeTrue(false,
                "deliberate precondition abort");
    }

    /**
     * attachments.policy=disabled suppresses the whole evidence bundle —
     * UIA snapshots and logs that cannot be reliably redacted are not
     * collected even on failure.
     */
    @E2eCase(config = {"attachments.policy=disabled"})
    @Test
    void disabledPolicySuppressesEvidence(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app = desktop.launchApp(LaunchSpec.of(app()));
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);
        window.snapshot();
        fail("deliberate failure with attachments disabled");
    }
}
