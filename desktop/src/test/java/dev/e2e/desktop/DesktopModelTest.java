package dev.e2e.desktop;

import dev.e2e.core.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DesktopModelTest {
    @TempDir Path temporary;

    private DesktopSession session(String scenario) {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String tests = Path.of(java.net.URI.create(FakeDesktopModelCli.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm())).toString();
        DesktopCli cli = new DesktopCli(new DesktopProcessConfig(List.of(javaExecutable, "-XX:ActiveProcessorCount=2", "-cp", tests,
                FakeDesktopModelCli.class.getName(), scenario), temporary, temporary.resolve(scenario),
                Duration.ofSeconds(10), 16384, 1024));
        CaseConfig config = (scenario.equals("acknowledged-only") || scenario.equals("close") || scenario.startsWith("semantic-"))
                ? CaseConfig.resolve(java.util.Map.of("timeout.action", Duration.ofSeconds(3)), new java.util.Properties(), java.util.Map.of(), java.util.Map.of())
                : scenario.startsWith("headed")
                    ? CaseConfig.resolve(java.util.Map.of("desktop.foreground.input", true), new java.util.Properties(), java.util.Map.of(), java.util.Map.of())
                    : CaseConfig.defaults();
        return new DesktopSession(new CaseScope("DESKTOP-MODEL", config), cli);
    }

    @Test void deliveredClickMayCloseItsWindowAndCallerChecksAbsence() {
        var app = session("close").attach(42);
        app.window("Document").locator(DesktopQuery.role("button").name("Submit")).click();
        assertThrows(LocatorTimeoutException.class, () -> app.window("Document"));
    }

    @Test void checkboxSemanticActionsVerifyFreshStateAndStayHeadless() {
        var box = session("semantic").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        box.check();
        box.expectState(DesktopState.CHECKED, true);
        box.uncheck();
        box.expectState(DesktopState.CHECKED, false);
    }

    @Test void literalNativeOptionNamesRemainTextAndAreVisibleInFreshPostState() {
        var field = session("literal").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        for (String literal : List.of("--stdin", "--timeout-ms")) {
            field.setValue(literal);
            field.expectValue(literal);
            field.select(literal);
            field.expectValue(literal);
        }
    }

    @Test void selectionVerifiesTheNewValueThroughTheDurableLocator() {
        var combo = session("semantic").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        combo.select("Express");
        combo.expectValue("Express");
    }

    @Test void expansionAndCollapseVerifyObservedSemanticState() {
        var details = session("semantic").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        details.expand();
        details.expectState(DesktopState.EXPANDED, true);
        details.collapse();
        details.expectState(DesktopState.EXPANDED, false);
    }

    @Test void scrollActionsUseNativeDirectionAndUnitsThenCallerChecksOutcome() {
        var area = session("semantic").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        area.scroll(DesktopScrollDirection.DOWN, 2);
        area.expectValue("Scrolled");
        area.scrollTo();
        area.expectValue("Visible");
        assertThrows(IllegalArgumentException.class, () -> area.scroll(DesktopScrollDirection.DOWN, 0));
    }

    @Test void boundedObservationCannotTreatCutDescendantsAsAbsent() {
        var window = session("depth").attach(42).window("Document");
        assertThrows(DesktopObservationIncompleteException.class, () -> window.withMaxDepth(1)
                .locator(DesktopQuery.role("textfield")).value());
        assertEquals("before", window.locator(DesktopQuery.role("textfield")).value());
        assertThrows(IllegalArgumentException.class, () -> window.withMaxDepth(51));
    }

    @Test void semanticRefusalsAndContradictionsNeverAuthorizeWriteReplayOrHeadedFallback() {
        for (String scenario : List.of("semantic-unsupported", "semantic-unsafe")) {
            var box = session(scenario).attach(42).window("Document").locator(DesktopQuery.role("textfield"));
            var failure = assertThrows(DesktopCommandException.class, box::check);
            assertEquals(scenario.equals("semantic-unsupported") ? "ACTION_NOT_SUPPORTED" : "ACTION_FAILED", failure.platformCode());
            box.expectValue("before");
        }
        var malformed = session("semantic-malformed").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        assertThrows(DriverProtocolException.class, malformed::check);
        var contradiction = session("semantic-contradiction").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        var failure = assertThrows(AssertionFailure.class, contradiction::check);
        assertEquals("FALSE", failure.context().get("observed"));
    }

    @Test void foregroundTypingRequiresOptInAndUsesQualifiedFreshRefWithHeadedFlag() {
        var disabled = session("normal").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        DriverOperationException failure = assertThrows(DriverOperationException.class, () -> disabled.type("unsafe"));
        assertEquals("DESKTOP_FOREGROUND_DISABLED", failure.platformCode());
        var enabled = session("headed").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        enabled.type("literal-input");
        assertEquals("beforeliteral-input", enabled.value());
        assertThrows(DesktopCommandException.class, () -> session("headed-unsupported").attach(42)
                .window("Document").locator(DesktopQuery.role("textfield")).type("unsupported"));
    }
    @Test void readsCurrentValueWithinExactApplicationAndWindowScope() {
        DesktopLocator field = session("normal").attach(42).window("Document").locator(
                DesktopQuery.role("textfield").nativeId("automation_id", "order-id").name("Order"));
        assertEquals("before", field.value());
        assertEquals("before", field.value());
    }
    @Test void incompleteObservationIsNeverTreatedAsAUniqueMatch() {
        for (String scenario : List.of("partial", "omitted-children", "truncated-subtree"))
            assertThrows(DesktopObservationIncompleteException.class, () -> session(scenario).attach(42)
                    .window("Document").locator(DesktopQuery.role("textfield")).value(), scenario);
    }
    @Test void identicalTwinsAndUnprovenIdentityAreAmbiguousEvenWhenRefExists() {
        for (String scenario : List.of("twins", "identity-unproven", "twin-windows")) {
            assertThrows(LocatorAmbiguityException.class, () -> session(scenario).attach(42)
                    .window("Document").locator(DesktopQuery.role("textfield")).value(), scenario);
        }
    }
    @Test void writesUseFreshRefsAndVerifyActualStateInsteadOfCommandSuccess() {
        DesktopLocator field = session("normal").attach(42).window("Document")
                .locator(DesktopQuery.role("textfield"));
        field.setValue("confirmed");
        assertEquals("confirmed", field.value());
        field.setValue("second");
        assertEquals("second", field.value());
    }
    @Test void pollingReadsDynamicValuesAndRecordsLastValueOnTimeout() {
        var dynamic = session("delayed").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        dynamic.expectValue("ready", Duration.ofSeconds(3));
        var never = session("never").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        AssertionFailure failure = assertThrows(AssertionFailure.class,
                () -> never.expectValue("missing", Duration.ofSeconds(3)));
        assertEquals("before", failure.context().get("observed"));
        assertEquals("deadline expired", failure.context().get("reason"));
    }
    @Test void semanticUnknownStateDoesNotMeanFalse() {
        var field = session("state-unknown").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        assertEquals(DesktopStateValue.UNKNOWN, field.state(DesktopState.ENABLED));
    }
    @Test void readRetriesOnlyAfterExplicitSafeRecoveryAndFreshSnapshot() {
        var field = session("safe-read").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        assertEquals(DesktopStateValue.FALSE, field.state(DesktopState.ENABLED));
    }
    @Test void expiredRefsHaveTypedFailureAndWritesAreNeverReplayedEvenWhenSafe() {
        var field = session("stale-write").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        DesktopStaleReferenceException failure = assertThrows(DesktopStaleReferenceException.class,
                () -> field.setValue("should-not-land"));
        assertEquals("STALE_REF", failure.platformCode());
        assertInstanceOf(DesktopCommandException.class, failure.getCause());
        assertEquals("before", field.value());
    }
    @Test void nativeQueriesFallBackToRoleNameAndHierarchyWhenIdentifierIsAbsent() {
        var form = session("hierarchy").attach(42).windowById("w-42-1");
        var field = form.locator(DesktopQuery.role("group").name("Shipping"))
                .locator(DesktopQuery.controlType(DesktopControlType.EDIT).automationId("order-id").name("Order"));
        assertEquals("before", field.value());
    }
    @Test void attachedApplicationRetainsUserOwnership() {
        assertEquals(Ownership.USER_PROVIDED, session("attach").attach(42).ownership());
    }
    @Test void refusalEvidenceNeverAuthorizesAnUnsafeOrAmbiguousReadRetry() {
        var cases = java.util.Map.<String, Class<? extends RuntimeException>>of(
                "unknown-read", DesktopCommandException.class,
                "unsafe-read", DesktopCommandException.class,
                "ambiguous-read", LocatorAmbiguityException.class,
                "expired-read", DesktopStaleReferenceException.class,
                "native-partial", DesktopObservationIncompleteException.class,
                "no-recovery-read", DesktopStaleReferenceException.class,
                "retry-without-fresh", DesktopStaleReferenceException.class,
                "retry-disabled-read", DesktopStaleReferenceException.class,
                "persistent-safe-read", DesktopStaleReferenceException.class);
        cases.forEach((scenario, type) -> assertThrows(type, () -> session(scenario).attach(42)
                .window("Document").locator(DesktopQuery.role("textfield")).state(DesktopState.ENABLED), scenario));
    }
    @Test void clickingThenCheckingBusinessStateUsesNewSnapshotRefs() {
        DesktopWindow window = session("submit").attach(42).window("Document");
        DesktopLocator order = window.locator(DesktopQuery.role("textfield"));
        order.setValue("order-123");
        window.locator(DesktopQuery.role("button").name("Submit")).click();
        order.expectValue("submitted", Duration.ofSeconds(3));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing-snapshot-id", "wrong-ref-snapshot", "wrong-app", "invalid-children", "invalid-role"})
    void rejectsMalformedObservationBeforeUsingAnyControl(String scenario) {
        assertThrows(DriverProtocolException.class, () -> session(scenario).attach(42)
                .window("Document").locator(DesktopQuery.role("textfield")).setValue("unsafe"));
    }
    @Test void reusedWindowAndProcessGenerationCannotCrossOperate() {
        assertThrows(DesktopStaleReferenceException.class, () -> session("reused-window").attach(42)
                .window("Document").locator(DesktopQuery.role("textfield")).setValue("unsafe"));
    }
    @Test void textAssertionsReadLabelsWithoutInventingActionRefs() {
        var label = session("label").attach(42).window("Document").locator(DesktopQuery.byAutomationId("result"));
        label.expectText("Complete", Duration.ofSeconds(3));
        assertEquals("Complete", label.text());
    }
    @Test void pollingSemanticStatesKeepsUnknownDistinctFromUnchecked() {
        var known = session("known-state").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        known.expectState(DesktopState.CHECKED, false, Duration.ofSeconds(3));
        var unknown = session("state-unknown").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        AssertionFailure failure = assertThrows(AssertionFailure.class,
                () -> unknown.expectState(DesktopState.CHECKED, false, Duration.ofSeconds(3)));
        assertEquals("UNKNOWN", failure.context().get("observed"));
    }
    @Test void commandAcknowledgementCannotSatisfyAValuePostcondition() {
        var field = session("acknowledged-only").attach(42).window("Document").locator(DesktopQuery.role("textfield"));
        AssertionFailure failure = assertThrows(AssertionFailure.class, () -> field.setValue("persisted"));
        assertEquals("before", failure.context().get("observed"));
        assertEquals("persisted", failure.context().get("expected"));
    }
    @Test void incompleteApplicationInventoryCannotProveMissingProcess() {
        assertThrows(DesktopObservationIncompleteException.class, () -> session("partial-inventory").attach(42));
    }
    @Test void waitsForWindowWhenRunningProcessHasNoWindowYet() {
        var app = session("delayed-window").attach(42);
        assertEquals("before", app.window("Document").locator(DesktopQuery.role("textfield")).value());
    }
    @Test void timeoutWrappingAnAmbiguousRefusalDoesNotAuthorizeReadRetry() {
        assertThrows(LocatorAmbiguityException.class, () -> session("nested-ambiguous-read").attach(42)
                .window("Document").locator(DesktopQuery.role("textfield")).state(DesktopState.ENABLED));
    }
}
