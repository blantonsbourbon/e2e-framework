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

/** Public JUnit + real Java subprocess contract. This does not certify Windows UIA. */
class DesktopEvidenceTest {
    @TempDir Path temporary;
    static Path directory;
    static String scenario;
    static String policy;
    static boolean enabled;
    static final Map<String, String> attachments = new LinkedHashMap<>();
    static final List<String> phases = new ArrayList<>();
    static final List<Path> stagingPaths = new ArrayList<>();
    static CaseResult result;

    @Test void failedScreenshotCannotHideAssertionOrOtherDesktopEvidence() {
        var summary = run("screenshot-fails", "failure_only", true);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(CaseStatus.FAILED, result.status());
        assertEquals("original assertion", result.failure().getMessage());
        assertTrue(result.failure().getSuppressed().length > 0);
        assertEquals(Set.of("Desktop UIA snapshot", "Desktop action summary", "Desktop driver stderr"), attachments.keySet());
        assertTrue(attachments.get("Desktop UIA snapshot").contains("Order"));
        assertTrue(attachments.get("Desktop driver stderr").contains("fixture diagnostic"));
        assertEquals(List.of("closed", "completed"), phases);
        assertTrue(stagingPaths.stream().noneMatch(Files::exists), "raw staging files must be removed after synchronous consumption");
        assertFalse(Files.exists(directory.resolve("results/desktop-artifacts")), "no raw duplicate inside archived results");
    }
    @Test void initializationFailureStillPublishesAvailableScreenshotAndStderrAndReleasesLease() {
        var summary = run("denied", "failure_only", true);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(CaseStatus.BROKEN, result.status());
        assertEquals("DESKTOP_PERMISSION_DENIED", ((FrameworkFailure) result.failure()).platformCode());
        assertEquals(Set.of("Desktop screenshot", "Desktop action summary", "Desktop driver stderr"), attachments.keySet());
        assertTrue(attachments.get("Desktop driver stderr").contains("fixture diagnostic"));
        try (var ignored = DesktopLock.acquire(directory.resolve("lease.lock"), Duration.ofMillis(100), () -> false)) { }
    }
    @Test void cancelledBusinessScopeStillCapturesThroughExistingDriverAndFreshCleanupBudget() {
        var summary = run("cancelled", "failure_only", true);
        assertEquals(1, summary.getTestsFailedCount());
        assertEquals(CaseStatus.BROKEN, result.status());
        assertTrue(attachments.containsKey("Desktop screenshot"));
        assertTrue(attachments.containsKey("Desktop UIA snapshot"));
        assertEquals(List.of("closed", "completed"), phases);
    }
    @Test void noneAndDisabledKindsDoNotCaptureOrWriteAnyEvidence() {
        for (String evidencePolicy : List.of("none", "always")) {
            var summary = run("screenshot-fails", evidencePolicy, evidencePolicy.equals("none"));
            assertEquals(1, summary.getTestsFailedCount());
            assertEquals(CaseStatus.FAILED, result.status());
            assertEquals(0, result.failure().getSuppressed().length, "disabled screenshot must never execute");
            assertTrue(attachments.isEmpty());
        }
    }
    private org.junit.platform.launcher.listeners.TestExecutionSummary run(String selected, String evidencePolicy, boolean kinds) {
        directory = temporary.resolve(selected + "-" + evidencePolicy + "-" + kinds);
        try { Files.createDirectories(directory); } catch (java.io.IOException failure) { throw new RuntimeException(failure); }
        scenario = selected; policy = evidencePolicy; enabled = kinds;
        attachments.clear(); phases.clear(); stagingPaths.clear(); result = null;
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
            .selectors(DiscoverySelectors.selectClass(EvidenceCase.class)).build(), listener);
        return listener.getSummary();
    }
    public static class EvidenceCase {
        @RegisterExtension E2eExtension extension = E2eExtension.builder().overrides(Map.of(
            "evidence.policy", policy, "evidence.screenshots", enabled, "evidence.snapshots", enabled,
            "evidence.logs", enabled, "results.directory", directory.resolve("results")))
            .listener(new CaseListener() {
                public void attach(EvidenceDescription item) throws Exception {
                    stagingPaths.add(item.path());
                    attachments.put(item.name(), Files.readString(item.path()));
                }
                public void completed(CaseResult completed) { result = completed; phases.add("completed"); }
            }).build();
        DesktopSession desktop;
        @BeforeEach void initialize(CaseContext context) {
            var provider = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Console"), scope ->
                new DesktopCli(new DesktopProcessConfig(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-XX:ActiveProcessorCount=2", "-cp", System.getProperty("java.class.path"), FakeEvidenceCli.class.getName(), scenario),
                    directory, directory.resolve("native-state"), Duration.ofSeconds(3), 16384, 1024)), directory.resolve("lease.lock"));
            provider.preflight(context.scope());
            desktop = context.session(DesktopSession.class, provider);
            context.scope().registerResource(new ResourceRegistration("driver", Ownership.FRAMEWORK_OWNED, budget -> phases.add("closed")));
        }
        @Test void fails(CaseContext context) {
            assertEquals("before", desktop.attach(42).window("Document").locator(DesktopQuery.role("textfield")).value());
            if (scenario.equals("cancelled")) { context.cancel(); return; }
            throw new AssertionError("original assertion");
        }
    }
}
