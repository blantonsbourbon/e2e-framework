package dev.e2e.desktop;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DesktopCliContractTest {
    @TempDir Path temporary;

    private DesktopCli cli(String scenario) {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String tests = Path.of(java.net.URI.create(FakeDesktopCli.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm())).toString();
        return new DesktopCli(new DesktopProcessConfig(List.of(javaExecutable, "-cp", tests, FakeDesktopCli.class.getName(), scenario),
                temporary, temporary.resolve("state"), Duration.ofSeconds(4), 16_384, 1024));
    }

    @ParameterizedTest
    @CsvSource({"empty,EMPTY_STDOUT", "protocol-version,UNSUPPORTED_PROTOCOL", "missing-ok,INVALID_ENVELOPE",
            "wrong-ok-type,INVALID_ENVELOPE", "missing-data,INVALID_ENVELOPE", "wrong-command,COMMAND_MISMATCH",
            "both-data-error,INVALID_ENVELOPE", "nonzero,INCONSISTENT_EXIT", "trailing-json,MALFORMED_JSON",
            "duplicate-ok,MALFORMED_JSON", "binary-version,UNSUPPORTED_BINARY"})
    void rejectsIncompatibleOrInconsistentEnvelopes(String scenario, String code) {
        var failure = assertThrows(dev.e2e.core.DriverProtocolException.class,
                () -> cli(scenario).execute("snapshot", List.of()));
        assertEquals(code, failure.platformCode());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"native-error", "native-error-zero-exit"})
    void preservesNativeErrorAndSafeRetryEvidenceRegardlessOfExitCode(String scenario) {
        DesktopCommandException failure = assertThrows(DesktopCommandException.class,
                () -> cli(scenario).execute("snapshot", List.of()));
        assertEquals("STALE_REF", failure.platformCode());
        assertEquals("not_delivered", failure.error().delivery());
        assertEquals("safe", failure.error().retry());
        assertEquals("refresh_snapshot_then_retry_original", failure.error().recovery().path("strategy").asText());
    }

    @Test void rejectsMissingErrorDisposition() {
        var failure = assertThrows(dev.e2e.core.DriverProtocolException.class,
                () -> cli("missing-disposition").execute("snapshot", List.of()));
        assertEquals("INVALID_ENVELOPE", failure.platformCode());
    }

    @Test void drainsChattyStderrSeparatelyWithoutDeadlockOrUnboundedCapture() {
        DesktopCommandResult result = assertTimeoutPreemptively(Duration.ofSeconds(6),
                () -> cli("stderr-flood").execute("snapshot", List.of()));
        assertTrue(result.output().stderrTruncated());
        assertTrue(result.output().stderrBytes() >= 2_000_000);
        assertTrue(result.output().stderr().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 1024);
        assertEquals("window", result.data().path("tree").path("role").asText());
    }

    @Test void rejectsTruncatedStdoutRatherThanParsingAnIncompleteEnvelope() {
        var failure = assertThrows(dev.e2e.core.DriverProtocolException.class,
                () -> cli("stdout-flood").execute("snapshot", List.of()));
        assertEquals("STDOUT_LIMIT", failure.platformCode());
        assertTrue(failure.context().get("stdout").length() <= 16_384);
    }

    @Test void timeoutTerminatesOwnedProcessAndDescendants() {
        DesktopCli cli = cli("spawn");
        cli.verifyVersion();
        var failure = assertTimeoutPreemptively(Duration.ofSeconds(7), () ->
                assertThrows(dev.e2e.core.DriverOperationException.class,
                        () -> cli.execute("snapshot", List.of(), Duration.ofSeconds(2))));
        assertEquals("CALL_TIMEOUT", failure.platformCode());
        long parent = Long.parseLong(failure.context().get("pid"));
        assertFalse(ProcessHandle.of(parent).map(ProcessHandle::isAlive).orElse(false));
        var matcher = java.util.regex.Pattern.compile("CHILD_PID=(\\d+)").matcher(failure.context().get("stderr"));
        assertTrue(matcher.find(), failure.context().toString());
        long child = Long.parseLong(matcher.group(1));
        assertFalse(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test void interruptionCancelsProcessAndRestoresCallerInterrupt() throws Exception {
        DesktopCli cli = cli("sleep");
        cli.verifyVersion();
        var observed = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var interruptFlag = new java.util.concurrent.atomic.AtomicBoolean();
        Thread caller = new Thread(() -> {
            try { cli.execute("snapshot", List.of()); }
            catch (Throwable failure) { observed.set(failure); interruptFlag.set(Thread.currentThread().isInterrupted()); }
        });
        caller.start();
        Thread.sleep(200);
        caller.interrupt();
        caller.join(4000);
        assertFalse(caller.isAlive());
        var failure = assertInstanceOf(dev.e2e.core.DriverOperationException.class, observed.get());
        assertEquals("CALL_INTERRUPTED", failure.platformCode());
        assertTrue(interruptFlag.get());
        long pid = Long.parseLong(failure.context().get("pid"));
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test void explicitCancellationStopsAnInflightCallWithoutInterruptingCaller() throws Exception {
        DesktopCli cli = cli("sleep");
        cli.verifyVersion();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        var observed = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread caller = new Thread(() -> {
            try { cli.execute("snapshot", List.of(), Duration.ofSeconds(3), cancelled::get); }
            catch (Throwable failure) { observed.set(failure); }
        });
        caller.start();
        Thread.sleep(200);
        cancelled.set(true);
        caller.join(3000);
        assertFalse(caller.isAlive());
        var failure = assertInstanceOf(dev.e2e.core.DriverOperationException.class, observed.get());
        assertEquals("CALL_CANCELLED", failure.platformCode());
        long pid = Long.parseLong(failure.context().get("pid"));
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test void rejectsMalformedJsonWithProtocolDiagnostics() {
        var failure = assertThrows(dev.e2e.core.DriverProtocolException.class,
                () -> cli("malformed").execute("snapshot", List.of()));
        assertEquals("MALFORMED_JSON", failure.platformCode());
        assertEquals("not JSON", failure.context().get("stdout"));
    }

    @Test void preservesLiteralArgumentsAndPassesWorkingAndDedicatedStateDirectories() {
        String literal = "$(touch should-not-exist); & | \"你好\" C:\\Program Files\\Fixture.exe";
        DesktopCommandResult result = cli("echo").execute("snapshot", List.of("--app", literal));
        var decoder = java.util.Base64.getDecoder();
        assertEquals("--app\0" + literal, new String(decoder.decode(result.data().path("arguments").asText()), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(temporary.toString(), new String(decoder.decode(result.data().path("cwd").asText()), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(temporary.resolve("state").toString(), new String(decoder.decode(result.data().path("state").asText()), java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test void missingExecutableIsAnEnvironmentFailure() {
        DesktopCli cli = new DesktopCli(new DesktopProcessConfig(temporary.resolve("missing-native-binary"),
                temporary, temporary.resolve("state"), Duration.ofSeconds(1)));
        var failure = assertThrows(dev.e2e.core.EnvironmentException.class, cli::verifyVersion);
        assertEquals("BINARY_START_FAILED", failure.platformCode());
    }

    @Test void validatesIndependentVersionsAndReturnsActualEnvelopeData() {
        DesktopCli cli = cli("success");
        assertEquals("1.2.0", cli.verifyVersion().version());
        DesktopCommandResult response = cli.execute("snapshot", List.of());
        assertEquals("window", response.data().path("tree").path("role").asText());
        assertTrue(response.output().stderr().endsWith("diagnostic"));
        assertFalse(response.output().stderrTruncated());
    }
}
