package dev.e2e.examples;

import dev.e2e.core.*;
import dev.e2e.desktop.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.Map;
import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;

/** Real Windows acceptance. Unsupported selected environments fail during provider preflight. */
@Tag("desktop")
class WindowsFixtureTest {
    @RegisterExtension static final E2eExtension E2E = E2eExtension.builder()
            .overrides(Map.of("run.target", "desktop")).build();
    @TempDir Path temporary;

    @Test @CaseId("DESKTOP-FIXTURE-SAVE")
    void savesThenResetsVisibleBusinessState(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        context.step("save customer through native UIA", () -> fixture.saveCustomer("Ada"));
        context.step("reset the application", fixture::reset);
    }

    @Test @CaseId("DESKTOP-FIXTURE-SCOPING")
    void windowsAndDuplicateNamesCannotCrossOperate(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        context.step("isolate secondary state", () -> {
            fixture.saveCustomer("Main");
            var secondary = fixture.openSecondary();
            secondary.saveCustomer("Secondary");
            fixture.result().expectValue("Secondary opened");
            secondary.result().expectValue("Saved:Secondary");
            secondary.control("closeButton").click();
            fixture.saveCustomer("Main again");
        });
        context.step("reject duplicate names and use stable identity", () -> {
            assertThrows(LocatorAmbiguityException.class, () -> fixture.window()
                    .locator(DesktopQuery.controlType(DesktopControlType.BUTTON).name("Apply")).click());
            fixture.control("applyRight").click();
            fixture.result().expectValue("Applied:right");
        });
    }

    @Test @CaseId("DESKTOP-FIXTURE-DYNAMIC")
    void durableLocatorFindsReplacedInputAndNestedControls(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        context.step("replace dynamic UI and resolve it again", () -> {
            var dynamic = fixture.control("dynamicInput");
            dynamic.setValue("old");
            fixture.control("replaceDynamicButton").click();
            fixture.control("dynamicGeneration").expectValue("1");
            dynamic.expectValue("");
            dynamic.setValue("fresh");
            dynamic.expectValue("fresh");
            fixture.window().locator(DesktopQuery.byAutomationId("nestedGroup1"))
                    .locator(DesktopQuery.byAutomationId("nestedAction")).click();
            fixture.result().expectValue("Nested applied");
        });
    }

    @Test @CaseId("DESKTOP-FIXTURE-STALE-AND-PARTIAL")
    void staleReferencesAndDepthLimitedTreesFailExplicitly(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        context.step("refuse partial observations", () -> {
            assertThrows(DesktopObservationIncompleteException.class, () -> fixture.window().withMaxDepth(1)
                    .locator(DesktopQuery.byAutomationId("nestedAction")).text());
            fixture.result().expectValue("Ready");
        });
        context.step("observe a disconnected short-lived reference without replay", () -> {
            var config = context.config();
            var raw = new DesktopCli(new DesktopProcessConfig(config.get(ConfigKeys.DESKTOP_BINARY),
                    config.get(ConfigKeys.DESKTOP_WORKING_DIRECTORY),
                    config.get(ConfigKeys.DESKTOP_STATE_DIRECTORY).resolve(context.scope().executionId().toString()).resolve("stale-probe"),
                    config.get(ConfigKeys.ACTION_TIMEOUT)));
            var snapshot = raw.execute("snapshot", List.of("--app", fixture.application().name(),
                    "--window-id", fixture.window().id()), context.scope().actionBudget().requireRemaining("snapshot")).data();
            String oldRef = reference(snapshot.path("tree"), "dynamicInput");
            assertNotNull(oldRef, "Native dynamic input must expose a qualified reference");
            fixture.control("replaceDynamicButton").click();
            fixture.control("dynamicGeneration").expectValue("1");
            var failure = assertThrows(DesktopCommandException.class, () -> raw.execute("is",
                    List.of(oldRef, "--property", "enabled"), context.scope().actionBudget().requireRemaining("stale read")));
            assertTrue(List.of("STALE_REF", "SNAPSHOT_NOT_FOUND").contains(failure.error().code()), failure::getMessage);
            fixture.control("dynamicInput").expectValue("");
            fixture.control("dynamicInput").setValue("fresh");
            fixture.control("dynamicInput").expectValue("fresh");
        });
    }
    private static String reference(JsonNode node, String automationId) {
        if (automationId.equals(node.path("native_id").path("value").asText()))
            return node.path("ref_id").asText();
        for (JsonNode child : node.path("children")) {
            String found = reference(child, automationId);
            if (found != null) return found;
        }
        return null;
    }

    @Test @CaseId("DESKTOP-FIXTURE-IMPORT")
    void importsBusinessFileAndRejectsInvalidInput(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        Path file = temporary.resolve("order.json");
        Files.writeString(file, "{\"orderId\":\"ORDER-001\",\"customer\":\"Ada\"}");
        context.step("import business data", () -> fixture.importOrder(file, "ORDER-001", "Ada"));
        Files.writeString(file, "{\"orderId\":\"\"}");
        fixture.importFile(file);
        fixture.result().expectValue("Error:invalid-data");
        fixture.importFile(temporary.resolve("absent.json"));
        fixture.result().expectValue("Error:file-not-found");
        fixture.reset();
        assertTrue(Files.exists(file), "Reset must not delete a supplied business file");
    }

    @Test @CaseId("DESKTOP-FIXTURE-SEMANTICS")
    void nativeSemanticControlsHaveExplicitObservablePostconditions(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        context.step("check and uncheck", () -> {
            fixture.control("approved").check();
            fixture.control("approvalState").expectValue("Checked");
            fixture.control("approved").uncheck();
            fixture.control("approvalState").expectValue("Unchecked");
        });
        context.step("select delivery", () -> {
            fixture.control("delivery").select("Express");
            fixture.control("deliveryState").expectValue("Express");
        });
        context.step("expand and collapse", () -> {
            fixture.control("details").expand();
            fixture.control("expansionState").expectValue("Expanded");
            fixture.control("details").collapse();
            fixture.control("expansionState").expectValue("Collapsed");
        });
        context.step("scroll through native accessibility", () -> {
            fixture.control("scrollArea").scroll(DesktopScrollDirection.DOWN, 1);
            fixture.control("scrollState").expectValue("Scrolled");
            fixture.control("bottomButton").scrollTo();
            fixture.control("bottomButton").click();
            fixture.control("scrollState").expectValue("Bottom reached");
        });
    }

    @Test @CaseId("DESKTOP-FIXTURE-FOREGROUND-POLICY")
    void foregroundInputRequiresExplicitOptIn(CaseContext context) throws Exception {
        var fixture = WindowsFixtureWindow.launch(context);
        var input = fixture.control("customerInput");
        if (context.config().get(ConfigKeys.DESKTOP_FOREGROUND_INPUT)) {
            context.step("type on explicitly enabled foreground desktop", () -> {
                input.type("Headed");
                input.expectValue("Headed");
                fixture.control("saveButton").click();
                fixture.result().expectValue("Saved:Headed");
            });
        } else {
            var denied = assertThrows(DriverOperationException.class, () -> input.type("Denied"));
            assertEquals("DESKTOP_FOREGROUND_DISABLED", denied.platformCode());
            input.expectValue("");
            fixture.result().expectValue("Ready");
        }
    }
}
