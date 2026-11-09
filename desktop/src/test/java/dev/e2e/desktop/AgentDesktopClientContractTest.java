package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.DriverProtocolError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.error.ErrorKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A10 contract tests: every failure mode of the CLI process boundary must
 * terminate in bounded time with a typed {@link dev.e2e.core.error.E2eError}.
 * The double is {@link FakeAgentDesktop}, a Java main launched through the
 * same {@link ProcessBuilder} path as the real binary.
 */
class AgentDesktopClientContractTest {

    @TempDir
    Path tempDir;

    private static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin", "java");
    }

    private static String testClasspath() {
        return System.getProperty("java.class.path");
    }

    /** Config that launches the fake CLI: java -cp <cp> FakeAgentDesktop <args>. */
    private AgentDesktopConfig fakeConfig(Duration callTimeout) {
        return AgentDesktopConfig.of(javaBinary(), callTimeout)
                .withPrefixArguments(List.of(
                        "-cp", testClasspath(),
                        "dev.e2e.desktop.FakeAgentDesktop"))
                .withMaxStdoutBytes(64 * 1024)
                .withMaxStderrBytes(64 * 1024);
    }

    private AgentDesktopClient fakeClient(Duration callTimeout) {
        return new AgentDesktopClient(fakeConfig(callTimeout));
    }

    // ---------- happy path ----------

    @Test
    void successfulCallReturnsParsedEnvelopeAndData() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            CommandResult result = client.execute(List.of("snapshot", "--app", "calc", "-i"));

            assertTrue(result.isOk());
            assertEquals("2.6", result.envelope().version());
            assertEquals("snapshot", result.envelope().command());
            assertEquals(0, result.process().exitCode());
            Map<String, Object> data = result.data();
            assertEquals(Boolean.TRUE, data.get("synthetic"));
            assertEquals(List.of("--app", "calc", "-i"), data.get("args"));
        }
    }

    @Test
    void unknownOptionalEnvelopeFieldsAreIgnored() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            CommandResult result = client.execute(List.of("extra-fields"));
            assertTrue(result.isOk());
            assertEquals(1L, result.data().get("known"));
        }
    }

    @Test
    void stateDirectoryIsPassedAsAgentDesktopHome() throws IOException {
        Path stateDir = tempDir.resolve("ad-state");
        AgentDesktopConfig config = fakeConfig(Duration.ofSeconds(10))
                .withStateDirectory(stateDir);
        try (AgentDesktopClient client = new AgentDesktopClient(config)) {
            CommandResult result = client.execute(List.of("env"));
            assertEquals(stateDir.toAbsolutePath().toString(),
                    result.data().get("state_root"));
        }
    }

    @Test
    void workingDirectoryIsAppliedToTheChild() throws IOException {
        Path work = tempDir.resolve("workdir");
        Files.createDirectories(work);
        AgentDesktopConfig config = fakeConfig(Duration.ofSeconds(10))
                .withWorkingDirectory(work);
        try (AgentDesktopClient client = new AgentDesktopClient(config)) {
            CommandResult result = client.execute(List.of("env"));
            Path cwd = Path.of((String) result.data().get("cwd"));
            assertEquals(work.toRealPath(), cwd.toRealPath());
        }
    }

    @Test
    void binaryAndProtocolVersionsAreValidatedIndependently() {
        AgentDesktopConfig config = fakeConfig(Duration.ofSeconds(10))
                .withExpectedBinaryVersion("1.0.1");
        try (AgentDesktopClient client = new AgentDesktopClient(config)) {
            AgentDesktopVersion version = client.version();
            assertEquals("2.6", version.contractVersion());
            assertEquals("1.0.1", version.binaryVersion());
            assertEquals("linux", version.os());
            assertEquals("x86_64", version.target());
        }
    }

    @Test
    void unexpectedBinaryVersionIsRejected() {
        AgentDesktopConfig config = fakeConfig(Duration.ofSeconds(10))
                .withExpectedBinaryVersion("9.9.9");
        try (AgentDesktopClient client = new AgentDesktopClient(config)) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class, client::version);
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    // ---------- A10 failure modes ----------

    @Test
    void nonZeroExitWithErrorEnvelopeMapsToDriverOperationError() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            long start = System.nanoTime();
            DriverOperationError error = assertThrows(DriverOperationError.class,
                    () -> client.execute(List.of("fail")));
            assertElapsed(start);
            assertEquals(ErrorKind.DRIVER_OPERATION, error.kind());
            assertEquals("FAKE_ERROR", error.platformErrorCode());
            assertTrue(error.getMessage().contains("synthetic failure"));
        }
    }

    @Test
    void nonZeroExitWithoutEnvelopeIsProtocolError() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("nonzero-garbage")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void okFalseEnvelopeWithExitZeroIsInconsistentState() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("fail-zero")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void okTrueEnvelopeWithNonZeroExitIsInconsistentState() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("ok-nonzero")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void emptyStdoutIsProtocolError() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("empty")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void malformedJsonIsProtocolError() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("malformed")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void unsupportedProtocolVersionIsRejected() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("badver")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
            assertTrue(error.getMessage().contains("99.0"));
        }
    }

    @Test
    void missingOkFieldIsRejected() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("missing-ok")));
        }
    }

    @Test
    void missingDataOnSuccessIsRejected() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("missing-data")));
        }
    }

    @Test
    void missingErrorObjectOnFailureIsRejected() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(10))) {
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("fail-noerror")));
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void oversizedStderrFailsInBoundedTime() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(30))) {
            long start = System.nanoTime();
            DriverOperationError error = assertThrows(DriverOperationError.class,
                    () -> client.execute(List.of("stderr-flood")));
            assertElapsed(start);
            assertEquals(ErrorKind.DRIVER_OPERATION, error.kind());
        }
    }

    @Test
    void oversizedStdoutFailsInBoundedTime() {
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(30))) {
            long start = System.nanoTime();
            DriverProtocolError error = assertThrows(DriverProtocolError.class,
                    () -> client.execute(List.of("stdout-flood")));
            assertElapsed(start);
            assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
        }
    }

    @Test
    void callTimeoutTerminatesProcessInBoundedTime() {
        try (AgentDesktopClient client = fakeClient(Duration.ofMillis(400))) {
            long start = System.nanoTime();
            DriverOperationError error = assertThrows(DriverOperationError.class,
                    () -> client.execute(List.of("hang")));
            assertElapsed(start);
            assertEquals(ErrorKind.DRIVER_OPERATION, error.kind());
            assertTrue(error.context().containsKey("timeoutMs"));
        }
    }

    @Test
    void timeoutRespectsParentBudget() {
        // Parent budget nearly exhausted: the child call must not reset it.
        TimeoutBudget parent = TimeoutBudget.bounded(Duration.ofMillis(600));
        try (AgentDesktopClient client = fakeClient(Duration.ofSeconds(30))) {
            long start = System.nanoTime();
            DriverOperationError error = assertThrows(DriverOperationError.class,
                    () -> client.execute(List.of("hang"), parent));
            assertElapsed(start);
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(10).toNanos());
        }
    }

    // ---------- environment / config ----------

    @Test
    void missingBinaryIsEnvironmentError() {
        AgentDesktopConfig config = AgentDesktopConfig.of(
                        tempDir.resolve("does-not-exist"), Duration.ofSeconds(5))
                .withPrefixArguments(List.of());
        // The missing binary is detected at client construction.
        EnvironmentError error = assertThrows(EnvironmentError.class,
                () -> new AgentDesktopClient(config));
        assertEquals(ErrorKind.ENVIRONMENT, error.kind());
    }

    @Test
    void invalidConfigIsRejectedBeforeAnyProcess() {
        assertThrows(ConfigError.class,
                () -> AgentDesktopConfig.of(null, Duration.ofSeconds(1)));
        assertThrows(ConfigError.class,
                () -> AgentDesktopConfig.of(javaBinary(), Duration.ZERO));
        assertThrows(ConfigError.class,
                () -> AgentDesktopConfig.of(javaBinary(), Duration.ofSeconds(1))
                        .withStateDirectory(Path.of("relative/state")));
        assertThrows(ConfigError.class,
                () -> AgentDesktopConfig.of(javaBinary(), Duration.ofSeconds(1))
                        .withSupportedProtocolVersions(Set.of()));
    }

    @Test
    void fromE2eConfigRequiresAgentDesktopPath() {
        E2eConfig e2e = E2eConfig.defaults(); // agentDesktopPath == null
        e2e.validate();
        assertThrows(ConfigError.class,
                () -> AgentDesktopClient.fromE2eConfig(e2e));
    }

    @Test
    void fromE2eConfigBuildsWorkingConfig() {
        E2eConfig e2e = copyDefaults(javaBinary().toString(), Duration.ofSeconds(10));
        AgentDesktopConfig config = AgentDesktopConfig.fromE2eConfig(e2e);
        assertEquals(javaBinary(), config.executable());
        assertEquals(Duration.ofSeconds(10), config.callTimeout());
        try (AgentDesktopClient ignored = new AgentDesktopClient(config)) {
            // constructs and closes cleanly
        }
    }

    private static E2eConfig copyDefaults(String agentDesktopPath, Duration callTimeout) {
        E2eConfig d = E2eConfig.defaults();
        return new E2eConfig(d.runTarget(), d.baseUrl(), d.browser(), d.mode(),
                d.appPath(), d.appArgs(), d.attachToExisting(), d.windowTitle(),
                d.windowAppName(), d.playwrightDriverPath(), agentDesktopPath,
                d.agentDesktopStateDir(), d.agentDesktopVersion(),
                d.agentDesktopProtocolVersions(), d.desktopForegroundInput(),
                d.desktopSessionLockTimeout(), d.desktopSessionLockDir(), callTimeout,
                d.assertionTimeout(), d.caseTimeout(), d.cleanupTimeout(),
                d.maxConcurrency(), d.maxReruns(), d.resultsDirectory(),
                d.allureResultsDirectory(), d.attachmentPolicy(),
                d.webTrace(), d.webVideo(), d.allowEmptySelection(),
                d.sensitiveScreenshots());
    }

    private static void assertElapsed(long startNanos) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        assertTrue(elapsedMs < 15_000,
                "call did not terminate in bounded time: " + elapsedMs + "ms");
    }
}
