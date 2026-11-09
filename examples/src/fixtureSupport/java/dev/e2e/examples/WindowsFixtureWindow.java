package dev.e2e.examples;

import dev.e2e.core.*;
import dev.e2e.desktop.*;
import dev.e2e.junit.CaseContext;
import java.nio.file.Path;
import java.util.Objects;

/** Case-local business window object shared by Desktop and cross-platform acceptance. */
public final class WindowsFixtureWindow {
    public static final String MAIN_TITLE = "E2E Windows Fixture - Main";
    public static final String SECONDARY_TITLE = "E2E Windows Fixture - Secondary";
    private final DesktopApplication application;
    private final DesktopWindow window;
    private final String prefix;

    private WindowsFixtureWindow(DesktopApplication application, DesktopWindow window, String prefix) {
        this.application = application;
        this.window = window;
        this.prefix = prefix;
    }
    /** Launches the configured fixture with exact Java-process ownership and resets its UI. */
    public static WindowsFixtureWindow launch(CaseContext context) {
        Path executable = context.config().get(ConfigKeys.DESKTOP_APPLICATION);
        if (executable == null) throw new ConfigException("Set desktop.application to the published E2e.WindowsFixture.exe absolute path");
        DesktopApplication app = context.session(DesktopSession.class).launch(executable,
                context.config().get(ConfigKeys.DESKTOP_ARGUMENTS));
        return prepare(app);
    }
    /** Resets a main window belonging to an already launched/attached process. */
    public static WindowsFixtureWindow prepare(DesktopApplication application) {
        var fixture = new WindowsFixtureWindow(application, application.window(MAIN_TITLE), "");
        fixture.reset();
        return fixture;
    }
    public DesktopApplication application() { return application; }
    public DesktopWindow window() { return window; }
    public DesktopLocator control(String localId) {
        return window.locator(DesktopQuery.byAutomationId(prefix + Objects.requireNonNull(localId)));
    }
    public DesktopLocator result() { return control("result"); }
    public void saveCustomer(String customer) {
        control("customerInput").setValue(customer);
        control("saveButton").click();
        result().expectValue("Saved:" + customer);
    }
    public void reset() {
        control("resetButton").click();
        result().expectValue("Ready");
        control("customerInput").expectValue("");
        if (prefix.isEmpty()) {
            control("importFilePath").expectValue("");
            control("dynamicGeneration").expectValue("0");
        }
    }
    public WindowsFixtureWindow openSecondary() {
        control("openSecondaryButton").click();
        result().expectValue("Secondary opened");
        return new WindowsFixtureWindow(application, application.window(SECONDARY_TITLE), "secondary.");
    }
    /** Drives file import only. The caller must assert its success/error business result. */
    public void importFile(Path file) {
        control("importFilePath").setValue(file.toAbsolutePath().normalize().toString());
        control("importButton").click();
    }
    /** Consumes UTF-8 {"orderId":"...","customer":"..."} and asserts native visible state. */
    public void importOrder(Path file, String orderId, String customer) {
        importFile(file);
        result().expectValue("Imported:" + orderId + ":" + customer);
    }
}
