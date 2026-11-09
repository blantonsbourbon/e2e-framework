package dev.e2e.web;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class WebSessionTest {
    @Test void chromiumChannelOnAnotherEngineFailsBeforeBodyRatherThanBeingIgnored() {
        var summary = run(FirefoxChannelCase.class);
        assertEquals(1, summary.getSummary().getTestsFailedCount());
        var failure = summary.getSummary().getFailures().get(0).getException();
        assertInstanceOf(ConfigException.class, failure);
        assertTrue(failure.getMessage().contains("channel"));
    }
    public static class FirefoxChannelCase {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(Map.of(
            "web.browser", "firefox", "web.options", Map.of("launch", Map.of("channel", "chrome")))).build();
        @Test void neverRuns() { fail("Chromium channel must not be silently ignored by Firefox"); }
    }
    @Test void missingExplicitBrowserFailsBeforeBodyWithInstallInstructions() {
        var summary = run(MissingBrowserCase.class);
        assertEquals(1, summary.getSummary().getTestsFailedCount());
        var failure = summary.getSummary().getFailures().get(0).getException();
        assertInstanceOf(EnvironmentException.class, failure);
        assertTrue(failure.getMessage().contains("com.microsoft.playwright.CLI install chromium"));
    }
    @Test void validBrowserSelectionRemainsLazyAndOwnerChecksPrecedeDriverStartup() {
        var summary = run(LazyOwnerCase.class);
        assertEquals(1, summary.getSummary().getTestsSucceededCount());
    }
    public static class LazyOwnerCase {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(Map.of(
            "web.browser", "webkit", "web.headed", true)).build();
        @Test void noDriverNeeded(CaseContext context) throws Exception {
            assertEquals(dev.e2e.core.Browser.WEBKIT, context.config().get(ConfigKeys.WEB_BROWSER));
            assertTrue(context.config().get(ConfigKeys.WEB_HEADED));
            assertTrue(context.scope().resources().isEmpty(), "Provider discovery and preflight must stay lazy");
            assertEquals("1.61.0", context.scope().runtimeFacts().get("playwright.version"), "Read the loaded SDK artifact identity");
            assertFalse(context.scope().runtimeFacts().containsKey("browser.version"), "No browser was launched");
            var rejected = new AtomicReference<Throwable>();
            var other = new Thread(() -> {
                try { context.session(WebSession.class); } catch (Throwable failure) { rejected.set(failure); }
            });
            other.start(); other.join();
            assertInstanceOf(DriverOperationException.class, rejected.get());
            assertTrue(context.scope().resources().isEmpty());
        }
    }
    @Test void unknownNativeOptionFailsPreflightRatherThanSilentlyDroppingIt() {
        var summary = run(InvalidOptionsCase.class);
        assertEquals(1, summary.getSummary().getTestsFailedCount());
        assertInstanceOf(ConfigException.class, summary.getSummary().getFailures().get(0).getException());
    }
    public static class InvalidOptionsCase {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(Map.of(
            "web.options", Map.of("launch", Map.of("headless", false)))).build();
        @Test void neverRuns() { fail("Use web.headed; unknown native option must fail"); }
    }
    @Test void missingLoginStateFailsPreflightRatherThanStartingAnonymous() {
        var summary = run(MissingStateCase.class);
        assertEquals(1, summary.getSummary().getTestsFailedCount());
        assertInstanceOf(ConfigException.class, summary.getSummary().getFailures().get(0).getException());
    }
    public static class MissingStateCase {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(Map.of(
            "web.storage.state", "/definitely-missing-e2e-storage-state.json")).build();
        @Test void neverRuns() { fail("Explicit identity must never fall back to anonymous"); }
    }
    static SummaryGeneratingListener run(Class<?> fixture) {
        var summary = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(fixture)).build(), summary);
        return summary;
    }
    public static class MissingBrowserCase {
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(Map.of(
            "web.options", Map.of("launch", Map.of("executablePath", "/definitely-missing-e2e-browser")))).build();
        @Test void neverRuns(CaseContext context) { fail("Preflight must reject missing explicit executable"); }
    }
}
