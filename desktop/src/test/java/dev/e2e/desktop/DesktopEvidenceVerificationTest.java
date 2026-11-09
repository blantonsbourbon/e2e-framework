package dev.e2e.desktop;

import dev.e2e.allure.E2eAllure;
import dev.e2e.desktop.fixtures.DesktopEvidenceCases;
import dev.e2e.desktop.json.Json;
import dev.e2e.junit.CaseResult;
import dev.e2e.junit.CaseResultListener;
import dev.e2e.junit.CaseResults;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ticket #13 verification: runs {@link DesktopEvidenceCases} through the
 * REAL JUnit Platform with the full consumer wiring (service-loaded
 * {@code E2eExtension}, {@code DesktopExtension} — including its registered
 * {@code DesktopFailureEvidence} hook — {@code AllureE2eExtension}, the
 * official Allure JUnit adapter and platform listener) against
 * {@link FakeDesktopEnvironment}'s fake agent-desktop binary.
 *
 * <p>Assertions cover the spec's failure-evidence contract (A9, A11):
 * spec-conformant Allure statuses with the original error visible, the
 * desktop evidence bundle (action summary, stderr tail, last UIA snapshot)
 * attached on failure, evidence/cleanup failures never masking the primary
 * outcome, cleanup-only failure → broken, and owned-vs-attached app
 * reaping on the failure path.
 */
class DesktopEvidenceVerificationTest {

    @TempDir
    static Path tempDir;

    private record Run(TestExecutionSummary summary, List<CaseResult> results,
                       Path resultsDir) {
    }

    @BeforeAll
    static void installFakeDesktop() throws IOException {
        FakeDesktopEnvironment.install();
    }

    @AfterAll
    static void uninstallFakeDesktop() {
        E2eAllure.resetForTesting();
        FakeDesktopEnvironment.uninstall();
    }

    private static Run runMethod(Path allureDir, String methodName) {
        java.lang.reflect.Method method = Stream.of(
                        DesktopEvidenceCases.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "no method " + methodName));
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectMethod(
                        DesktopEvidenceCases.class.getName(), methodName,
                        method.getParameterTypes()))
                .configurationParameter(
                        "junit.jupiter.extensions.autodetection.enabled", "true")
                .build();

        E2eAllure.useResultsDirectory(allureDir);
        E2eAllure.install();

        List<CaseResult> results = new CopyOnWriteArrayList<>();
        CaseResultListener listener = results::add;
        CaseResults.addListener(listener);
        try {
            Launcher launcher = LauncherFactory.create();
            SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
            launcher.execute(request, summaryListener);
            return new Run(summaryListener.getSummary(), List.copyOf(results),
                    allureDir);
        } finally {
            CaseResults.removeListener(listener);
        }
    }

    private static Path newResultsDir(String name) {
        try {
            return Files.createDirectories(
                    tempDir.resolve(name + "-" + System.nanoTime()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ================================================================ A9 statuses

    @Test
    void assertionFailureIsFailedWithOriginalErrorAndEvidence() {
        Path dir = newResultsDir("assertion");
        Run run = runMethod(dir, "assertionFailureCapturesDesktopEvidence");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.ASSERTION, result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
        assertNotNull(result.failure());
        assertTrue(result.failure().getMessage().contains("never-matches")
                        || String.valueOf(result.failure()).contains("never-matches"),
                "original assertion error must stay visible: " + result.failure());

        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("failed", Json.str(json, "status"),
                "assertion failure must map to failed, not broken");
        assertAttachmentsPresent(json, dir);

        // The desktop evidence bundle landed as attachments. Allure renames
        // the stored file to a UUID; the original evidence name is kept in
        // the attachment's "name" field.
        List<AttachmentRef> attachments = attachments(json);
        assertTrue(attachments.stream().anyMatch(a -> a.name().contains("desktop-actions.log")),
                "missing action summary attachment: " + attachments);
        assertTrue(attachments.stream().anyMatch(a -> a.name().contains("desktop-stderr.log")),
                "missing stderr attachment: " + attachments);
        assertTrue(attachments.stream().anyMatch(a -> a.name().contains("desktop-snapshot-")
                        && a.name().endsWith(".json")),
                "missing last-UIA-snapshot attachment: " + attachments);

        // Action summary records commands with the typed value REDACTED —
        // the secret must not reach serialized evidence (A16 hygiene).
        String actions = readAttachment(dir, attachments, "desktop-actions.log");
        assertTrue(actions.contains("set-value"),
                "action summary must list set-value: " + actions);
        assertTrue(actions.contains("<redacted>"),
                "typed value must be redacted: " + actions);
        assertFalse(actions.contains("s3cr3t-value"),
                "sensitive input leaked into action summary: " + actions);

        // The retained last snapshot is real UIA JSON for the fixture window.
        String snapshot = readAttachment(dir, attachments, "desktop-snapshot-");
        assertTrue(snapshot.contains("ResultLabel")
                        || snapshot.contains("E2E Fixture"),
                "snapshot attachment lacks UIA content: "
                        + snapshot.substring(0, Math.min(400, snapshot.length())));
    }

    @Test
    void driverOperationFailureIsBrokenWithEvidence() {
        Path dir = newResultsDir("driver-op");
        Run run = runMethod(dir, "driverOperationFailureIsBroken");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.DRIVER_OPERATION,
                result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());

        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("broken", Json.str(json, "status"),
                "driver failure must map to broken");
        List<AttachmentRef> attachments = attachments(json);
        assertTrue(attachments.stream().anyMatch(a -> a.name().contains("desktop-actions.log")),
                "driver failure must still attach the action summary: " + attachments);
        String actions = readAttachment(dir, attachments, "desktop-actions.log");
        assertTrue(actions.contains("FAIL"),
                "failed command must be marked in the summary: " + actions);
        assertAttachmentsPresent(json, dir);
    }

    @Test
    void sessionOpenFailureIsBroken() {
        Path dir = newResultsDir("session-open");
        Run run = runMethod(dir, "sessionOpenFailureIsBroken");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.ENVIRONMENT, result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
        // No session was ever created → evidence hook no-ops, no desktop-*
        // attachments, and nothing masked the EnvironmentError.
        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("broken", Json.str(json, "status"));
        assertFalse(attachments(json).stream()
                        .anyMatch(a -> a.name().contains("desktop-")),
                "no desktop session → no desktop evidence expected: "
                        + attachments(json));
    }

    @Test
    void initConfigFailureIsRecordedAsBroken() {
        Path dir = newResultsDir("init-config");
        Run run = runMethod(dir, "initConfigFailureIsRecorded");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.CONFIG, result.errorKind());
        assertEquals(CaseResult.FailurePhase.INIT, result.phase());

        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("broken", Json.str(json, "status"),
                "init failure must still produce an attributable broken result");
    }

    // ================================================================ A11 cleanup semantics

    @Test
    void cleanupOnlyFailureMapsToBroken() {
        Path dir = newResultsDir("cleanup-only");
        Run run = runMethod(dir, "cleanupOnlyFailureIsBroken");

        // Bounded cleanup never fails the JUnit execution itself…
        assertEquals(0, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(CaseResult.FailurePhase.CLEANUP, result.phase());
        assertEquals(dev.e2e.core.error.ErrorKind.RESOURCE_CLEANUP,
                result.errorKind());

        // …but the Allure result must be broken per the spec mapping.
        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("broken", Json.str(json, "status"),
                "cleanup-only failure must map to broken");
        assertTrue(JsonText.contains(json.toString(), "desktop cleanup failed")
                        || JsonText.contains(json.toString(), "close failed")
                        || JsonText.contains(json.toString(), "Cleanup-only"),
                "cleanup failure details missing: " + json.get("statusDetails"));
    }

    @Test
    void primaryFailurePlusCleanupFailureKeepsPrimaryStatus() {
        Path dir = newResultsDir("primary-plus-cleanup");
        Run run = runMethod(dir, "primaryFailurePlusCleanupFailureKeepsPrimary");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.ASSERTION, result.errorKind());
        assertEquals(CaseResult.FailurePhase.BODY, result.phase());
        assertEquals(1, result.diagnostics().size(),
                "cleanup failure must be a diagnostic, not the primary: "
                        + result.diagnostics());

        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("failed", Json.str(json, "status"),
                "primary assertion failure must keep 'failed'");
        List<AttachmentRef> attachments = attachments(json);
        assertTrue(attachments.stream().anyMatch(a -> a.name().contains("diagnostic-")),
                "cleanup failure must appear as a diagnostic attachment: "
                        + attachments);
        assertAttachmentsPresent(json, dir);
    }

    // ================================================================ cancellation & policy

    @Test
    void abortedCaseCapturesEvidenceAndStillCleansUp() {
        Path dir = newResultsDir("aborted");
        Run run = runMethod(dir, "abortedCaseStillCapturesEvidence");

        // Assumption abort → skipped outcome, bounded cleanup still ran
        // (the session's owned app is reaped — verified via the fake state).
        assertEquals(0, run.summary().getTestsFailedCount());
        assertEquals(1, run.summary().getTestsAbortedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.SKIPPED, result.outcome());

        // Best-effort evidence on the cancel path: the action summary is
        // attached while the Allure status stays skipped.
        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("skipped", Json.str(json, "status"));
        List<AttachmentRef> attachments = attachments(json);
        assertTrue(attachments.stream().anyMatch(a -> a.name().contains("desktop-actions.log")),
                "cancelled case must still attach best-effort evidence: " + attachments);
        assertAttachmentsPresent(json, dir);

        // The owned app launched before the abort was reaped by cleanup.
        AgentDesktopClient verify = new AgentDesktopClient(
                FakeDesktopEnvironment.clientConfig());
        try {
            String payload = verify.execute(List.of("list-apps")).data().toString();
            assertFalse(payload.contains("E2eDesktopFixture"),
                    "owned app must be reaped after abort: " + payload);
        } finally {
            verify.close();
        }
    }

    @Test
    void disabledAttachmentPolicySuppressesDesktopEvidence() {
        Path dir = newResultsDir("policy-disabled");
        Run run = runMethod(dir, "disabledPolicySuppressesEvidence");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.ASSERTION, result.errorKind());

        Map<String, Object> json = onlyResultJson(dir);
        assertEquals("failed", Json.str(json, "status"));
        assertFalse(attachments(json).stream()
                        .anyMatch(a -> a.name().contains("desktop-")),
                "attachments.policy=disabled must suppress the bundle: "
                        + attachments(json));
    }

    // ================================================================ A11 process ownership

    @Test
    void ownedAppReapedAndAttachedAppSurvivesOnFailure() {
        Path dir = newResultsDir("ownership");
        Run run = runMethod(dir, "ownedAppReapedAttachedSurvivesOnFailure");

        assertEquals(1, run.summary().getTestsFailedCount());
        CaseResult result = onlyResult(run);
        assertEquals(CaseResult.Outcome.FAILED, result.outcome());
        assertEquals(dev.e2e.core.error.ErrorKind.ASSERTION, result.errorKind());

        // After bounded cleanup on the FAILURE path: the framework-launched
        // app is gone from the driver state; the attached user app remains.
        AgentDesktopClient verify = new AgentDesktopClient(
                FakeDesktopEnvironment.clientConfig());
        try {
            CommandResult apps = verify.execute(List.of("list-apps"));
            String payload = apps.data().toString();
            assertFalse(payload.contains("E2eDesktopFixture"),
                    "framework-owned app must be reaped on failure: " + payload);
            assertTrue(payload.contains("PartialFixture"),
                    "attached user app must keep running: " + payload);

            // Reap the user app through an owned scope so later cases see a
            // clean fake state.
            DesktopApp.launch(verify,
                    LaunchSpec.of(FakeDesktopEnvironment.PARTIAL_APP)).close();
        } finally {
            verify.close();
        }
    }

    // ================================================================ helpers

    private static CaseResult onlyResult(Run run) {
        assertEquals(1, run.results().size(),
                "expected exactly one case result: " + run.results());
        return run.results().get(0);
    }

    private static Map<String, Object> onlyResultJson(Path dir) {
        List<Path> files = resultFiles(dir);
        assertEquals(1, files.size(),
                "expected one allure result file in " + dir + ": " + files);
        try {
            return Json.parseObject(Files.readString(files.get(0)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> resultFiles(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith("-result.json"))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One Allure attachment: report name plus stored (UUID) source file. */
    private record AttachmentRef(String name, String source) {
        @Override
        public String toString() {
            return name + "->" + source;
        }
    }

    private static List<AttachmentRef> attachments(Map<String, Object> json) {
        List<AttachmentRef> out = new ArrayList<>();
        collectAttachments(json.get("attachments"), out);
        collectStepAttachments(json.get("steps"), out);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void collectAttachments(Object attachments, List<AttachmentRef> out) {
        if (!(attachments instanceof List<?> list)) {
            return;
        }
        for (Object a : list) {
            if (a instanceof Map<?, ?> m) {
                Object name = m.get("name");
                Object source = m.get("source");
                if (name != null && source != null) {
                    out.add(new AttachmentRef(String.valueOf(name),
                            String.valueOf(source)));
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectStepAttachments(Object steps, List<AttachmentRef> out) {
        if (!(steps instanceof List<?> list)) {
            return;
        }
        for (Object s : list) {
            if (s instanceof Map<?, ?> m) {
                collectAttachments(m.get("attachments"), out);
                collectStepAttachments(m.get("steps"), out);
            }
        }
    }

    /** Reads the first attachment whose report name contains {@code fragment}. */
    private static String readAttachment(Path dir, List<AttachmentRef> attachments,
                                         String fragment) {
        AttachmentRef ref = attachments.stream()
                .filter(a -> a.name().contains(fragment))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "no attachment matching '" + fragment + "' in " + attachments));
        try {
            return Files.readString(dir.resolve(ref.source()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertAttachmentsPresent(Map<String, Object> json, Path dir) {
        for (AttachmentRef ref : attachments(json)) {
            assertTrue(Files.exists(dir.resolve(ref.source())),
                    "attachment '" + ref.name() + "' missing on disk at "
                            + ref.source());
        }
    }

    /** Tiny substring helper over the result JSON text. */
    private static final class JsonText {
        static boolean contains(String haystack, String needle) {
            return haystack != null && haystack.contains(needle);
        }
    }
}
