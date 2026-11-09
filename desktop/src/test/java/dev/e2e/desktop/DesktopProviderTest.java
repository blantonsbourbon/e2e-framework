package dev.e2e.desktop;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import static org.junit.jupiter.api.Assertions.*;

class DesktopProviderTest {
    @TempDir Path temporary;
    @Test void webSelectionNeverRunsDesktopPreflightAndDesktopOnLinuxFails() {
        var web = run(WebOnly.class);
        assertEquals(1, web.getTestsSucceededCount());
        var desktop = run(SelectedDesktop.class);
        assertEquals(1, desktop.getTestsFailedCount());
        assertEquals(0, desktop.getTestsAbortedCount());
        assertInstanceOf(EnvironmentException.class, desktop.getFailures().get(0).getException());
    }
    @Test void preflightValidatesNativeStatusAndReleasesLockAfterInitializationFailure() throws Exception {
        Path lock = temporary.resolve("shared.lock");
        for (String scenario : List.of("good", "denied", "empty", "wrong-platform", "malformed", "bad-version", "bad-protocol")) {
            var scope = scope();
            var provider = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Console"),
                    ignored -> cli(scenario), lock);
            if (scenario.equals("good")) provider.preflight(scope);
            else assertThrows(E2eException.class, () -> provider.preflight(scope), scenario);
            assertThrows(EnvironmentException.class, () -> DesktopLock.acquire(lock, Duration.ofMillis(80), () -> false));
            scope.beginCleanup();
            for (var lifecycle : scope.lifecycles()) lifecycle.release(scope);
            try (var lease = DesktopLock.acquire(lock, Duration.ofMillis(100), () -> false)) { }
        }
    }
    @Test void runtimeFactsComeFromVerifiedNativeIdentitiesAndSurviveFailedPreflightAndCleanup() throws Exception {
        for (String scenario : List.of("good", "denied", "bad-version", "bad-protocol")) {
            var scope = scope();
            var provider = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Console"),
                ignored -> cli(scenario), temporary.resolve("versions.lock"));
            if (scenario.equals("good")) provider.preflight(scope);
            else assertThrows(E2eException.class, () -> provider.preflight(scope));
            scope.beginCleanup();
            for (var lifecycle : scope.lifecycles()) lifecycle.release(scope);
            if (scenario.equals("good") || scenario.equals("denied")) {
                assertEquals("1.2.0", scope.runtimeFacts().get("desktop.binary.version"), scenario);
                assertEquals("2.6", scope.runtimeFacts().get("desktop.protocol.version"), scenario);
                assertEquals("x86_64", scope.runtimeFacts().get("desktop.binary.target"), scenario);
                assertEquals("windows", scope.runtimeFacts().get("desktop.binary.os"), scenario);
            } else {
                assertFalse(scope.runtimeFacts().containsKey("desktop.binary.version"), scenario);
                assertFalse(scope.runtimeFacts().containsKey("desktop.protocol.version"), scenario);
            }
        }
    }
    @Test void defaultLockIdentityDoesNotDependOnNativeNamespaceOrDirectories() {
        Path expected = DesktopLock.defaultPath();
        assertTrue(expected.isAbsolute());
        assertEquals("desktop.lock", expected.getFileName().toString());
        assertEquals(expected, DesktopLock.defaultPath());
    }
    static Path activeDirectory;
    static String activeScenario;
    static final List<String> phases = new ArrayList<>();
    @Test void junitHoldsMutexThroughEvidenceAndCleanupAndAlwaysReleasesAfterFailedInitializationOrExpiredCleanup() {
        activeDirectory = temporary;
        for (String scenario : List.of("good", "denied", "expired-cleanup")) {
            activeScenario = scenario; phases.clear();
            var summary = run(LifecycleCase.class);
            assertEquals(scenario.equals("good") ? 1 : 0, summary.getTestsSucceededCount(), scenario);
            assertEquals(scenario.equals("good") ? 0 : 1, summary.getTestsFailedCount(), scenario);
            assertTrue(phases.contains("before"), phases.toString());
            if (!scenario.equals("expired-cleanup")) assertTrue(phases.contains("after"), phases.toString());
            assertTrue(phases.contains("completed"), phases.toString());
        }
    }
    static void assertHeld() {
        assertThrows(EnvironmentException.class, () -> DesktopLock.acquire(activeDirectory.resolve("lifecycle.lock"),
                Duration.ofMillis(25), () -> false));
    }
    public static class LifecycleCase {
        @RegisterExtension static E2eExtension extension = E2eExtension.builder()
                .overrides(Map.of("timeout.cleanup", Duration.ofMillis(500)))
                .listener(new CaseListener() {
                    @Override public void initialized(CaseContext context) {
                        context.scope().registerLifecycle(new CaseLifecycle() {
                            @Override public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) throws Exception {
                                assertHeld(); phases.add("before");
                                if (activeScenario.equals("expired-cleanup")) Thread.sleep(550);
                            }
                            @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink sink) {
                                assertHeld(); phases.add("after");
                            }
                        });
                    }
                    @Override public void completed(CaseResult result) {
                        try (var lease = DesktopLock.acquire(activeDirectory.resolve("lifecycle.lock"), Duration.ofMillis(100), () -> false)) {
                            phases.add("completed");
                        }
                    }
                }).build();
        @BeforeEach void initialize(CaseContext context) {
            var provider = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Console"), scope ->
                new DesktopCli(new DesktopProcessConfig(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-XX:ActiveProcessorCount=2", "-cp", System.getProperty("java.class.path"), FakeLifecycleCli.class.getName(),
                    activeScenario), activeDirectory, activeDirectory.resolve("different-state-" + activeScenario),
                    Duration.ofSeconds(3), 16384, 1024)), activeDirectory.resolve("lifecycle.lock"));
            provider.preflight(context.scope());
            context.scope().registerResource(new ResourceRegistration("owned driver", Ownership.FRAMEWORK_OWNED, budget -> {
                assertHeld(); phases.add("resource");
            }));
            assertSame(context.session(DesktopSession.class, provider), context.session(DesktopSession.class, provider));
        }
        @Test void body(CaseContext context) { assertHeld(); phases.add("body"); }
    }
    @Test void missingBinaryAndKnownServiceSessionFailActionably() throws Exception {
        var scope = scope();
        var provider = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Console"), ignored ->
                new DesktopCli(new DesktopProcessConfig(temporary.resolve("absent.exe"), temporary, temporary,
                        Duration.ofSeconds(1))), temporary.resolve("missing.lock"));
        assertEquals("BINARY_START_FAILED", assertThrows(EnvironmentException.class, () -> provider.preflight(scope)).platformCode());
        scope.beginCleanup();
        for (var lifecycle : scope.lifecycles()) lifecycle.release(scope);
        var service = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Services"), ignored -> cli("good"), temporary.resolve("service.lock"));
        assertEquals("DESKTOP_NOT_INTERACTIVE", assertThrows(EnvironmentException.class, () -> service.preflight(scope())).platformCode());
    }
    private CaseScope scope() {
        return new CaseScope("provider", CaseConfig.resolve(Map.of("run.target", "desktop"), new Properties(), Map.of(), Map.of()));
    }
    private DesktopCli cli(String scenario) {
        return new DesktopCli(new DesktopProcessConfig(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:ActiveProcessorCount=2", "-cp", System.getProperty("java.class.path"), FakeLifecycleCli.class.getName(), scenario),
                temporary, temporary.resolve(scenario), Duration.ofSeconds(3), 16384, 1024));
    }
    private static org.junit.platform.launcher.listeners.TestExecutionSummary run(Class<?> type) {
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(type)).build(), listener);
        return listener.getSummary();
    }
    public static class WebOnly {
        @RegisterExtension static E2eExtension extension = E2eExtension.builder()
                .overrides(Map.of("run.target", "web", "desktop.binary", "/missing/desktop.exe")).build();
        @Test void web(CaseContext context) { assertNotNull(context); }
    }
    public static class SelectedDesktop {
        @RegisterExtension static E2eExtension extension = E2eExtension.builder()
                .overrides(Map.of("run.target", "desktop")).build();
        @Test void desktop(CaseContext context) { fail("Linux desktop body must not run"); }
    }
}
