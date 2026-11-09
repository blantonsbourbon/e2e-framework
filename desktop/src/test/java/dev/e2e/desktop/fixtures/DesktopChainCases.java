package dev.e2e.desktop.fixtures;

import dev.e2e.core.error.AssertionFailure;
import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.desktop.DesktopApp;
import dev.e2e.desktop.DesktopSession;
import dev.e2e.desktop.DesktopWindow;
import dev.e2e.desktop.FakeDesktopEnvironment;
import dev.e2e.desktop.LaunchSpec;
import dev.e2e.desktop.Locator;
import dev.e2e.desktop.UiElement;
import dev.e2e.desktop.error.IncompleteObservationError;
import dev.e2e.desktop.error.StaleRefError;
import dev.e2e.desktop.error.WindowNotFoundError;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.LocatorAmbiguityError;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.CaseRequirement;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Consumer-facing desktop E2E cases for ticket #11 (acceptance A5–A7).
 * Executed through the real JUnit Platform by
 * {@code DesktopChainVerificationTest} — never directly by Gradle
 * ({@code excludeTestsMatching} in build.gradle).
 *
 * <p>On Linux CI the cases run against {@link FakeDesktopEnvironment}'s fake
 * agent-desktop binary, which models the SAME UIA tree as the real Windows
 * fixture app ({@code fixtures/e2e-desktop-fixture}); on a Windows node the
 * same case code drives the real app through the real CLI. Every case is
 * {@code requires = DESKTOP}: on an unsupported environment the case fails
 * during init rather than skipping green (A13).
 */
@E2eCase
public class DesktopChainCases {

    private static final String MAIN_TITLE = "E2E Fixture";
    private static final String SECOND_TITLE = "E2E Fixture — Second";

    private static String app() {
        return FakeDesktopEnvironment.fixtureAppPath();
    }

    private static DesktopSession session(CaseContext context) throws Exception {
        return (DesktopSession) context.desktopSession();
    }

    private static DesktopWindow awaitWindow(DesktopApp app, String title,
                                             long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            for (var w : app.windows()) {
                if (title.equalsIgnoreCase(w.title())) {
                    return app.window(w.id());
                }
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted waiting for window", e);
            }
        }
        fail("window titled '" + title + "' did not appear within "
                + timeoutMillis + "ms; windows=" + app.windows());
        return null;
    }

    private static void awaitWindowCount(DesktopApp app, int count,
                                         long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (app.windows().size() == count) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted", e);
            }
        }
        fail("expected " + count + " windows, got " + app.windows());
    }

    // ================================================================ A5 core chain

    /**
     * A5: launch by path → scope app+window → locate by automationId →
     * set text → click → assert resulting UI state, all as named business
     * steps flowing into Allure.
     */
    @Test
    void coreChainLaunchLocateSetTextClickAssert(CaseContext context)
            throws Exception {
        DesktopSession desktop = session(context);

        DesktopApp app;
        try (StepHandle step = context.beginStep(
                Step.of("launch-fixture-app", Map.of("app", app())))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }

        DesktopWindow window;
        try (StepHandle step = context.beginStep(Step.of("scope-main-window"))) {
            window = app.windowByTitle(MAIN_TITLE);
            step.succeed();
        }

        try (StepHandle step = context.beginStep(Step.of("enter-name"))) {
            window.byAutomationId("NameField")
                    .setText("devin", context.actionBudget());
            step.succeed();
        }

        try (StepHandle step = context.beginStep(Step.of("click-save"))) {
            window.byAutomationId("SaveButton").click(context.actionBudget());
            step.succeed();
        }

        try (StepHandle step = context.beginStep(Step.of("verify-result"))) {
            window.byAutomationId("ResultLabel").expect()
                    .hasValue("saved:devin", context.assertionBudget());
            step.succeed();
        }

        // Failure-evidence style artifact: the final UIA snapshot as text.
        var snapshot = window.snapshot();
        context.attachEvidence(Evidence.of("uia-snapshot.txt", "text/plain",
                snapshot.root().describe().getBytes(StandardCharsets.UTF_8)));
    }

    /** A5 attach path: bind to an already-running app without owning it. */
    @Test
    void attachModeDrivesSameChain(CaseContext context) throws Exception {
        // A user-provided instance launched OUTSIDE the session scope.
        var rawConfig = FakeDesktopEnvironment.clientConfig();
        try (var raw = new dev.e2e.desktop.AgentDesktopClient(rawConfig)) {
            DesktopApp userApp;
            try (StepHandle step = context.beginStep(
                    Step.of("user-launches-app"))) {
                userApp = DesktopApp.launch(raw,
                        LaunchSpec.of(app()));
                step.succeed();
            }

            DesktopSession desktop = session(context);
            DesktopApp attached;
            try (StepHandle step = context.beginStep(
                    Step.of("attach-to-running-app"))) {
                attached = desktop.attachApp(userApp.name());
                step.succeed();
            }
            assertFalse(attached.owned(),
                    "attached scope must not claim app ownership");

            DesktopWindow window = attached.windowByTitle(MAIN_TITLE);
            try (StepHandle step = context.beginStep(Step.of("attached-set-text"))) {
                window.byAutomationId("NameField")
                        .setText("attach", context.actionBudget());
                step.succeed();
            }
            try (StepHandle step = context.beginStep(Step.of("attached-click"))) {
                window.byAutomationId("SaveButton").click(context.actionBudget());
                step.succeed();
            }
            try (StepHandle step = context.beginStep(Step.of("attached-verify"))) {
                window.byAutomationId("ResultLabel").expect()
                        .hasValue("saved:attach", context.assertionBudget());
                step.succeed();
            }

            // Releasing the attached scope must not kill the user app.
            attached.close();
            assertFalse(userApp.windows().isEmpty(),
                    "attached app must keep running after scope release");
            userApp.close(); // owned scope → close-app cleanup
        }
    }

    // ================================================================ A6 windows & locators

    /**
     * A6 multi-window + same-name controls: the second window is spawned by
     * a real click (dynamic window creation), same-named controls resolve
     * per window scope, and closing the window removes it from observation.
     */
    @Test
    void multiWindowSameNameControls(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app;
        try (StepHandle step = context.beginStep(Step.of("launch"))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }
        DesktopWindow main = app.windowByTitle(MAIN_TITLE);

        try (StepHandle step = context.beginStep(Step.of("open-second-window"))) {
            main.byAutomationId("OpenSecondButton").click(context.actionBudget());
            step.succeed();
        }
        DesktopWindow second = awaitWindow(app, SECOND_TITLE, 10_000);
        assertEquals(2, app.windows().size());

        // Same-name control in each window acts only on its own tree.
        try (StepHandle step = context.beginStep(Step.of("main-duplicate"))) {
            main.byRoleAndName("button", "Duplicate Action")
                    .click(context.actionBudget());
            step.succeed();
        }
        try (StepHandle step = context.beginStep(Step.of("second-duplicate"))) {
            second.byRoleAndName("button", "Duplicate Action")
                    .click(context.actionBudget());
            step.succeed();
        }
        try (StepHandle step = context.beginStep(Step.of("verify-no-cross-talk"))) {
            main.byAutomationId("MainMarker").expect()
                    .hasValue("main-duplicate", context.assertionBudget());
            second.byAutomationId("SecondMarker").expect()
                    .hasValue("second-duplicate", context.assertionBudget());
            // The other window's marker is untouched.
            second.byAutomationId("SecondMarker").expect()
                    .hasValue("second-duplicate", context.assertionBudget());
            step.succeed();
        }

        // Full second-window chain: set text → click → assert.
        try (StepHandle step = context.beginStep(Step.of("second-window-chain"))) {
            second.byAutomationId("SecondField")
                    .setText("two", context.actionBudget());
            second.byAutomationId("SecondSaveButton").click(context.actionBudget());
            second.byAutomationId("SecondResult").expect()
                    .hasValue("second-saved:two", context.assertionBudget());
            step.succeed();
        }

        // Ambiguity guard: same-named buttons inside ONE window never
        // silently pick the first.
        assertThrows(LocatorAmbiguityError.class, () -> main
                .byRoleAndName("button", "Twin Action")
                .resolve(context.assertionBudget()));

        // Close the second window through its own control; the window —
        // and every locator scoped to it — must stop resolving.
        second.byAutomationId("CloseSecondButton").click(context.actionBudget());
        awaitWindowCount(app, 1, 10_000);
        assertThrows(WindowNotFoundError.class, () -> second
                .byName("anything").resolveOnce(context.assertionBudget()));
    }

    /**
     * A6 dynamic UI: a delayed state mutation is observed by polling
     * assertions, and a hidden panel becomes visible after a click.
     */
    @Test
    void dynamicTreeChangeIsObserved(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app;
        try (StepHandle step = context.beginStep(Step.of("launch"))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);

        // Hidden panel is present in the tree but carries the hidden state.
        UiElement panel = window.byAutomationId("DetailsPanel")
                .resolve(context.assertionBudget());
        assertTrue(panel.hasState("hidden"),
                "DetailsPanel should start hidden: " + panel.node().states());

        try (StepHandle step = context.beginStep(Step.of("toggle-details"))) {
            window.byAutomationId("DetailsToggleButton")
                    .click(context.actionBudget());
            step.succeed();
        }
        try (StepHandle step = context.beginStep(Step.of("verify-details-visible"))) {
            window.byAutomationId("DetailsPanel").expect()
                    .isVisible(context.assertionBudget());
            step.succeed();
        }

        // Simulate an asynchronous app-side mutation (delayedOps applies on
        // the next CLI dispatch): the polling assertion must observe the NEW
        // value on a fresh snapshot — never a cached one.
        FakeDesktopEnvironment.writeScript("""
                {"delayedOps":[{"afterMs":0,"ops":[
                  {"window":"E2E Fixture","match":{"native_id":"ResultLabel"},
                   "value":"async-updated"}]}]}
                """);
        try (StepHandle step = context.beginStep(Step.of("verify-async-mutation"))) {
            window.byAutomationId("ResultLabel").expect()
                    .hasValue("async-updated", context.assertionBudget());
            step.succeed();
        }
    }

    /**
     * A6 stale ref + ambiguity: a renamed control invalidates the previously
     * resolved handle (StaleRefError) while the condition locator keeps
     * working; same-named controls fail closed instead of picking first.
     */
    @Test
    void staleRefAndAmbiguityFailClosed(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app;
        try (StepHandle step = context.beginStep(Step.of("launch"))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);

        UiElement save = window.byAutomationId("SaveButton")
                .resolve(context.assertionBudget());

        try (StepHandle step = context.beginStep(Step.of("rename-control"))) {
            window.byAutomationId("RenameButton")
                    .click(context.actionBudget());
            step.succeed();
        }

        // The old snapshot ref is dead — surfaced as a typed stale error.
        assertThrows(StaleRefError.class, save::click);

        // The locator holds CONDITIONS, not refs: automationId still finds
        // the same logical control under its new accessible name.
        UiElement renamed = window.byAutomationId("SaveButton")
                .resolve(context.assertionBudget());
        assertEquals("Save Renamed", renamed.name());

        // Same-name controls in one window: ambiguity, never first-match.
        assertThrows(LocatorAmbiguityError.class, () -> window
                .byRoleAndName("button", "Twin Action")
                .resolve(context.assertionBudget()));
        assertThrows(LocatorAmbiguityError.class, () -> window
                .byRoleAndName("button", "Twin Action")
                .click(context.actionBudget()));

        // A locator that matches nothing stays absent: single-shot resolves
        // to null and the polling existence assertion fails as an
        // ASSERTION (observed=<absent>) — distinct from stale/ambiguous.
        Locator ghost = window.byName("No Such Control");
        assertNull(ghost.resolveOnce(context.assertionBudget()));
        assertThrows(AssertionFailure.class,
                () -> ghost.expect().exists(Duration.ofMillis(800)));
    }

    /** A6 partial observation: an incomplete UIA tree fails distinctly. */
    @Test
    void partialObservationFailsDistinctly(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app;
        try (StepHandle step = context.beginStep(Step.of("launch-partial"))) {
            app = desktop.launchApp(LaunchSpec.of(
                    FakeDesktopEnvironment.PARTIAL_APP));
            step.succeed();
        }
        DesktopWindow window = app.primaryWindow();
        assertFalse(window.snapshot().complete(),
                "fixture window must report an incomplete observation");
        assertThrows(IncompleteObservationError.class,
                () -> window.byName("Maybe").resolveOnce(
                        context.assertionBudget()));
        assertThrows(IncompleteObservationError.class,
                () -> window.byName("Maybe").click(context.actionBudget()));
    }

    // ================================================================ A7 capability boundary

    /**
     * A7 default (headless semantics): semantic UIA ops succeed; a
     * foreground-input op ({@code type}) fails closed before any process is
     * spawned.
     */
    @Test
    void foregroundInputFailsClosedByDefault(CaseContext context)
            throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app;
        try (StepHandle step = context.beginStep(Step.of("launch"))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);

        try (StepHandle step = context.beginStep(Step.of("semantic-set-value"))) {
            window.byAutomationId("NameField")
                    .setText("semantic", context.actionBudget());
            step.succeed();
        }
        try (StepHandle step = context.beginStep(Step.of("semantic-click"))) {
            window.byAutomationId("SaveButton").click(context.actionBudget());
            step.succeed();
        }

        ConfigError error = assertThrows(ConfigError.class, () -> window
                .byAutomationId("NameField")
                .typeText("raw-keys", context.actionBudget()));
        assertEquals("FOREGROUND_INPUT_DISABLED", error.platformErrorCode());
        assertTrue(error.getMessage().contains("desktop.foreground-input"));
    }

    /**
     * A7 enabled: with {@code mode=headed} + {@code desktop.foreground-input}
     * the same op is delivered AND the {@code --headed} prefix provably
     * reached the CLI (verified via the fake's {@code version} report).
     * Real-desktop keyboard/mouse verification is deferred to the Windows
     * node — see ticket #11.
     */
    @E2eCase(config = {"mode=headed", "desktop.foreground-input=true"})
    @Test
    void foregroundInputEnabledRunsHeaded(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        assertTrue(desktop.config().foregroundInput(),
                "session config must carry foregroundInput=true");
        assertTrue(desktop.config().prefixArguments().contains("--headed"),
                "--headed prefix must be propagated to the CLI");

        // The fake records the --headed global flag on every invocation.
        Object headed = desktop.client().execute("version").data().get("headed");
        assertEquals(Boolean.TRUE, headed,
                "--headed must reach the agent-desktop process");

        DesktopApp app;
        try (StepHandle step = context.beginStep(Step.of("launch-headed"))) {
            app = desktop.launchApp(LaunchSpec.of(app()));
            step.succeed();
        }
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);
        try (StepHandle step = context.beginStep(Step.of("foreground-type"))) {
            window.byAutomationId("NameField")
                    .typeText("headed", context.actionBudget());
            step.succeed();
        }
        try (StepHandle step = context.beginStep(Step.of("verify-typed-value"))) {
            window.byAutomationId("NameField").expect()
                    .hasValue("headed", context.assertionBudget());
            step.succeed();
        }
    }

    /** Assertion-failure path stays an assertion (not a driver error). */
    @Test
    void assertionFailureIsAttributable(CaseContext context) throws Exception {
        DesktopSession desktop = session(context);
        DesktopApp app = desktop.launchApp(LaunchSpec.of(app()));
        DesktopWindow window = app.windowByTitle(MAIN_TITLE);
        try (StepHandle step = context.beginStep(Step.of("click-save"))) {
            window.byAutomationId("SaveButton").click(context.actionBudget());
            step.succeed();
        }
        AssertionFailure failure = assertThrows(AssertionFailure.class, () ->
                window.byAutomationId("ResultLabel").expect()
                        .hasValue("never-set", Duration.ofMillis(700)));
        assertTrue(failure.getMessage().contains("never-set")
                || failure.context().toString().contains("never-set"));
    }
}
