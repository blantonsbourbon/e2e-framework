package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.AssertionFailure;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.error.ErrorKind;
import dev.e2e.core.error.LocatorAmbiguityError;
import dev.e2e.core.error.LocatorTimeoutError;
import dev.e2e.desktop.error.IncompleteObservationError;
import dev.e2e.desktop.error.StaleRefError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ticket #9 acceptance tests: the typed desktop API (app+window scoping,
 * condition-holding locators, fresh-snapshot resolution, ref semantics,
 * retry-safety, polling assertions) exercised end-to-end through the REAL
 * {@link AgentDesktopClient} → {@link ProcessBuilder} →
 * {@link FakeAgentDesktop} (UI mode) path. No mocks of the transport.
 */
class DesktopApiTest {

    @TempDir
    Path stateDir;

    private static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin", "java");
    }

    private static String testClasspath() {
        return System.getProperty("java.class.path");
    }

    private AgentDesktopClient uiClient() {
        AgentDesktopConfig config = AgentDesktopConfig.of(javaBinary(), Duration.ofSeconds(15))
                .withPrefixArguments(List.of(
                        "-cp", testClasspath(),
                        "dev.e2e.desktop.FakeAgentDesktop"))
                .withStateDirectory(stateDir)
                .withEnvironment(Map.of("FAKE_AGENT_DESKTOP_UI", "1"))
                .withMaxStdoutBytes(256 * 1024)
                .withMaxStderrBytes(64 * 1024);
        return new AgentDesktopClient(config);
    }

    private void writeFixture(String app, String json) throws IOException {
        Path dir = stateDir.resolve("fixtures");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(app + ".json"), json);
    }

    private void writeScript(String json) throws IOException {
        Files.writeString(stateDir.resolve("script.json"), json);
    }

    private static TimeoutBudget budget(long millis) {
        return TimeoutBudget.bounded(Duration.ofMillis(millis));
    }

    // ================================================================ fixtures

    /** Single-window app exercising every locator/action path. */
    private static final String CALC = """
            {"app":{"name":"fakecalc"},"windows":[{
              "id":"w1","title":"Calculator",
              "tree":{"role":"window","name":"Calculator","children":[
                {"role":"button","name":"OK","native_id":"btn_ok",
                 "actions":["Click"],
                 "effect":{"match":{"role":"statictext","name":"Result"},
                           "set":{"value":"clicked"}}},
                {"role":"button","name":"Dup","actions":["Click"]},
                {"role":"button","name":"Dup","actions":["Click"]},
                {"role":"button","name":"Inc","actions":["Click"],
                 "effect":{"match":{"role":"statictext","name":"Result"},
                           "increment":true}},
                {"role":"button","name":"Rename","actions":["Click"],
                 "effect":{"match":{"role":"button","name":"OK"},
                           "set":{"name":"OK-renamed"}}},
                {"role":"textfield","name":"Search","value":"",
                 "actions":["SetValue","Type","Clear","Focus"]},
                {"role":"checkbox","name":"Agree","states":[],
                 "actions":["Check","Uncheck","Toggle"]},
                {"role":"treeitem","name":"Node","states":[],
                 "actions":["Expand","Collapse"]},
                {"role":"scrollarea","name":"List","actions":["Scroll"]},
                {"role":"combobox","name":"Choice","value":"A",
                 "actions":["Select"]},
                {"role":"statictext","name":"Result","value":"0"},
                {"role":"statictext","name":"Hint","value":"static"},
                {"role":"group","name":"Section A","children":[
                  {"role":"button","name":"Act","actions":["Click"]}]},
                {"role":"group","name":"Section B","children":[
                  {"role":"button","name":"Act","actions":["Click"]}]}
              ]}}]}
            """;

    /** Two windows with the SAME title and same-named controls. */
    private static final String TWINS = """
            {"app":{"name":"twins"},"windows":[
              {"id":"w1","title":"Calc","tree":{"role":"window","name":"Calc","children":[
                {"role":"button","name":"Shared","actions":["Click"],
                 "effect":{"set":{"value":"w1-clicked"}}},
                {"role":"statictext","name":"Marker","value":"one"}]}},
              {"id":"w2","title":"Calc","tree":{"role":"window","name":"Calc","children":[
                {"role":"button","name":"Shared","actions":["Click"],
                 "effect":{"set":{"value":"w2-clicked"}}},
                {"role":"statictext","name":"Marker","value":"two"}]}}
            ]}
            """;

    private static final String INCOMPLETE = """
            {"app":{"name":"partial"},"windows":[{
              "id":"w1","title":"Partial","incomplete":true,
              "tree":{"role":"window","name":"Partial","children":[
                {"role":"button","name":"Maybe","actions":["Click"]}]}}]}
            """;

    // ================================================================ launch / attach / scope

    @Test
    void launchByPathThenPrimaryWindowResolvesControl() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
            assertTrue(app.owned());
            assertEquals("fakecalc", app.name());
            assertNotNull(app.pid());

            DesktopWindow window = app.primaryWindow();
            assertEquals("w1", window.windowId());

            UiElement ok = window.byAutomationId("btn_ok")
                    .resolve(budget(5_000));
            assertNotNull(ok.refId());
            assertTrue(ok.refId().startsWith("@"));
            assertEquals("button", ok.role());
            assertEquals("OK", ok.name());

            // role+name fallback path (no native id on these nodes).
            UiElement search = window.byRoleAndName("textfield", "Search")
                    .resolve(budget(5_000));
            assertEquals("textfield", search.role());
        }
    }

    @Test
    void attachToRunningAppIsNotOwnedAndCloseDoesNotKillIt() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient()) {
            try (DesktopApp launched = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
                assertTrue(launched.owned());
                // Attach while the app is still running.
                try (DesktopApp attached = DesktopApp.attach(client, "fakecalc")) {
                    assertFalse(attached.owned());
                    DesktopWindow w = attached.primaryWindow();
                    assertEquals("w1", w.windowId());
                    assertNotNull(w.byName("Search").resolveOnce(budget(5_000)));
                }
                // Attached scope closed: app must still be running.
                try (DesktopApp still = DesktopApp.attach(client, "fakecalc")) {
                    assertEquals(1, still.windows().size());
                }
            }
            // Owned scope closed the app: attach now fails.
            assertThrows(EnvironmentError.class,
                    () -> DesktopApp.attach(client, "fakecalc"));
        }
    }

    @Test
    void sameNamedWindowsAndControlsCannotCrossOperate() throws IOException {
        writeFixture("twins", TWINS);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("twins"))) {
            // Same title on both windows → title binding is ambiguous.
            assertThrows(LocatorAmbiguityError.class,
                    () -> app.windowByTitle("Calc"));

            DesktopWindow w1 = app.window("w1");
            DesktopWindow w2 = app.window("w2");

            // Same-named control resolves independently per window.
            assertEquals("one", w1.byRoleAndName("statictext", "Marker")
                    .value(budget(5_000)));
            assertEquals("two", w2.byRoleAndName("statictext", "Marker")
                    .value(budget(5_000)));

            // Click in w1 must not touch w2's tree.
            w1.byRoleAndName("button", "Shared").click(budget(5_000));
            assertEquals("w1-clicked", w1.byRoleAndName("button", "Shared")
                    .value(budget(5_000)));
            assertNotEquals("w1-clicked", w2.byRoleAndName("button", "Shared")
                    .value(budget(5_000)));
            assertEquals("one", w1.byRoleAndName("statictext", "Marker")
                    .value(budget(5_000)));
            assertEquals("two", w2.byRoleAndName("statictext", "Marker")
                    .value(budget(5_000)));
        }
    }

    @Test
    void windowOpsAreScopedToWindowId() throws IOException {
        writeFixture("twins", TWINS);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("twins"))) {
            DesktopWindow w2 = app.window("w2");
            ActionResult focused = w2.focus();
            assertNotNull(focused);
            WindowInfo info = app.windows().stream()
                    .filter(x -> x.id().equals("w2")).findFirst().orElseThrow();
            assertTrue(info.focused());
            WindowInfo other = app.windows().stream()
                    .filter(x -> x.id().equals("w1")).findFirst().orElseThrow();
            assertFalse(other.focused());
        }
    }

    // ================================================================ resolution semantics

    @Test
    void ambiguousMatchFailsAndNeverPicksFirst() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator dup = w.byRoleAndName("button", "Dup");
            LocatorAmbiguityError error = assertThrows(LocatorAmbiguityError.class,
                    () -> dup.resolve(budget(3_000)));
            assertEquals(ErrorKind.LOCATOR_AMBIGUITY, error.kind());
            assertTrue(error.context().getOrDefault("matches", "0")
                    .compareTo("1") > 0);
            // click path fails the same way — no silent first-match delivery.
            assertThrows(LocatorAmbiguityError.class,
                    () -> dup.click(budget(3_000)));
        }
    }

    @Test
    void hierarchyScopesSameNamedControls() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator inA = w.byRoleAndName("button", "Act")
                    .within(w.byRoleAndName("group", "Section A"));
            Locator inB = w.byRoleAndName("button", "Act")
                    .within(w.byRoleAndName("group", "Section B"));
            assertNotNull(inA.resolveOnce(budget(5_000)));
            assertNotNull(inB.resolveOnce(budget(5_000)));
            // Without the ancestor scope the name is ambiguous.
            assertThrows(LocatorAmbiguityError.class,
                    () -> w.byRoleAndName("button", "Act")
                            .resolve(budget(3_000)));
        }
    }

    @Test
    void notFoundIsDistinctFromIncompleteObservation() throws IOException {
        writeFixture("fakecalc", CALC);
        writeFixture("partial", INCOMPLETE);
        try (AgentDesktopClient client = uiClient()) {
            try (DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
                 DesktopWindow w = app.primaryWindow();
                Locator ghost = w.byName("DoesNotExist");
                // Single-shot: absent → null (not an error, not "incomplete").
                assertNull(ghost.resolveOnce(budget(3_000)));
                // Bounded resolution: absent → LocatorTimeoutError.
                assertThrows(LocatorTimeoutError.class,
                        () -> ghost.resolve(budget(600)));
            }
            try (DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("partial"))) {
                 DesktopWindow w = app.primaryWindow();
                Snapshot snap = w.snapshot();
                assertFalse(snap.complete());
                // Partial tree → distinct typed error, never "not found".
                assertThrows(IncompleteObservationError.class,
                        snap::requireComplete);
                assertThrows(IncompleteObservationError.class,
                        () -> w.byName("Maybe").resolveOnce(budget(3_000)));
                assertThrows(IncompleteObservationError.class,
                        () -> w.byName("Maybe").click(budget(3_000)));
            }
        }
    }

    // ================================================================ refs

    @Test
    void staleRefSurfacesAsStaleRefError() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            UiElement ok = w.byAutomationId("btn_ok").resolve(budget(5_000));
            // Rename the target through a different control.
            w.byRoleAndName("button", "Rename").click(budget(5_000));
            StaleRefError error = assertThrows(StaleRefError.class,
                    ok::click);
            assertEquals(ErrorKind.DRIVER_OPERATION, error.kind());
        }
    }

    @Test
    void missingSnapshotIsStaleRefError() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            UiElement ok = w.byAutomationId("btn_ok").resolve(budget(5_000));
            // Simulate snapshot pruning: delete the snapshot's ref map.
            Path snapFile = stateDir.resolve("snapshots")
                    .resolve(ok.snapshotId() + ".json");
            assertTrue(Files.deleteIfExists(snapFile));
            assertThrows(StaleRefError.class, ok::click);
        }
    }

    @Test
    void locatorHoldsConditionsNotRefs() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            // Every interaction re-resolves: after Rename, the automation-id
            // locator still finds the SAME logical control under its new name.
            UiElement before = w.byAutomationId("btn_ok").resolve(budget(5_000));
            w.byRoleAndName("button", "Rename").click(budget(5_000));
            UiElement after = w.byAutomationId("btn_ok").resolve(budget(5_000));
            assertEquals("OK-renamed", after.name());
            assertNotEquals(before.snapshotId(), after.snapshotId());
        }
    }

    // ================================================================ retry safety

    @Test
    void safelyRetryableFailureIsReresolvedAndRetriedOnce() throws IOException {
        writeFixture("fakecalc", CALC);
        writeScript("""
                {"errors":[{"command":"click","code":"STALE_REF","times":1,
                  "delivery":"not_delivered","retry":"safe"}]}
                """);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            ActionResult result = w.byRoleAndName("button", "Inc")
                    .click(budget(10_000));
            assertNotNull(result);
            // The injected STALE_REF never delivered; the retry delivered
            // exactly once → counter is 1, not 2.
            assertEquals("1", w.byRoleAndName("statictext", "Result")
                    .value(budget(5_000)));
        }
    }

    @Test
    void uncertainDeliveryWriteIsNeverReplayed() throws IOException {
        writeFixture("fakecalc", CALC);
        writeScript("""
                {"errors":[{"command":"set-value","code":"ACTION_FAILED","times":1,
                  "message":"delivery uncertain","delivery":"delivery_uncertain",
                  "retry":"unsafe"}]}
                """);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator search = w.byRoleAndName("textfield", "Search");
            DriverOperationError error = assertThrows(DriverOperationError.class,
                    () -> search.setText("hello", budget(10_000)));
            assertEquals("ACTION_FAILED", error.platformErrorCode());
            // No replay happened: the field still holds its original value.
            assertEquals("", search.value(budget(5_000)));
        }
    }

    @Test
    void deliveredUnverifiedWriteIsNeverReplayed() throws IOException {
        writeFixture("fakecalc", CALC);
        writeScript("""
                {"errors":[{"command":"set-value","code":"ACTION_FAILED","times":1,
                  "message":"readback failed","delivery":"delivered_unverified",
                  "retry":"unsafe"}]}
                """);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator search = w.byRoleAndName("textfield", "Search");
            assertThrows(DriverOperationError.class,
                    () -> search.setText("hello", budget(10_000)));
            assertEquals("", search.value(budget(5_000)));
        }
    }

    @Test
    void unsupportedActionFailsFast() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            // scrollarea exposes Scroll but no SetValue → fast ACTION_NOT_SUPPORTED.
            DriverOperationError error = assertThrows(DriverOperationError.class,
                    () -> w.byRoleAndName("scrollarea", "List")
                            .setText("x", budget(10_000)));
            assertEquals("ACTION_NOT_SUPPORTED", error.platformErrorCode());
        }
    }

    // ================================================================ actions

    @Test
    void writeActionsAreFollowedByExplicitStateVerification() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator search = w.byRoleAndName("textfield", "Search");
            search.setText("hello", budget(10_000));
            // Explicit verification path: fresh poll observes the written value.
            search.expect().hasValue("hello", budget(5_000));
            assertEquals("hello", search.value(budget(5_000)));

            Locator agree = w.byRoleAndName("checkbox", "Agree");
            agree.check(budget(10_000));
            agree.expect().isChecked(budget(5_000));
            // Idempotent: second check delivers nothing.
            ActionResult again = agree.check(budget(10_000));
            assertEquals("not_delivered", again.delivery());
            assertEquals("safe", again.retry());

            Locator choice = w.byRoleAndName("combobox", "Choice");
            choice.select("B", budget(10_000));
            assertEquals("B", choice.value(budget(5_000)));

            Locator node = w.byRoleAndName("treeitem", "Node");
            node.expand(budget(10_000));
            node.expect().isExpanded(budget(5_000));
            node.collapse(budget(10_000));

            ActionResult scrolled = w.byRoleAndName("scrollarea", "List")
                    .scroll(ScrollDirection.DOWN, 3, budget(10_000));
            assertNotNull(scrolled);
        }
    }

    // ================================================================ polling assertions

    @Test
    void pollingAssertionSeesNewStateEachPoll() throws IOException {
        writeFixture("fakecalc", CALC);
        // Result flips to "done" 1.5s after the app first appears (each fake
        // CLI call is a fresh JVM, so polls are ~hundreds of ms apart).
        writeScript("""
                {"delayedOps":[{"afterMs":1500,"ops":[
                  {"match":{"role":"statictext","name":"Result"},
                   "set":{"value":"done"}}]}]}
                """);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator result = w.byRoleAndName("statictext", "Result");
            // The poll must keep reading NEW state until the delayed write lands.
            result.expect().hasValue("done", budget(20_000));
        }
    }

    @Test
    void pollingTimeoutRecordsFinalObservedValueAndReason() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            Locator result = w.byRoleAndName("statictext", "Result");
            AssertionFailure failure = assertThrows(AssertionFailure.class,
                    () -> result.expect().hasValue("never", budget(900)));
            assertEquals(ErrorKind.ASSERTION, failure.kind());
            assertTrue(failure.context().containsKey("observed"));
            assertTrue(failure.context().get("observed").contains("0"),
                    "observed should record last seen value: "
                            + failure.context().get("observed"));
            assertTrue(failure.context().containsKey("reason"));
            assertTrue(failure.context().containsKey("expectation"));
        }
    }

    @Test
    void existsAssertionOnAbsentElementFailsWithAbsentObserved() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            AssertionFailure failure = assertThrows(AssertionFailure.class,
                    () -> w.byName("Ghost").expect().exists(budget(700)));
            assertTrue(failure.context().get("observed").contains("absent"));
        }
    }

    @Test
    void elementHandleExpectationsUseFreshReads() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = uiClient();
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
             DesktopWindow w = app.primaryWindow();
            UiElement search = w.byRoleAndName("textfield", "Search")
                    .resolve(budget(5_000));
            search.setText("typed");
            // Element-level verification path: get/is re-identify the ref each poll.
            search.expect().hasValue("typed", budget(5_000));
        }
    }
}
