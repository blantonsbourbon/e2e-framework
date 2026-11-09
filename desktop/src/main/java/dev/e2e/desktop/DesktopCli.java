package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.core.JsonParser;
import dev.e2e.core.DriverOperationException;
import dev.e2e.core.DriverProtocolException;
import dev.e2e.core.EnvironmentException;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import dev.e2e.core.ConfigException;
import dev.e2e.core.ResourceCleanupException;
import java.util.concurrent.*;

/** Direct native agent-desktop process boundary. Instances contain no global session state. */
public final class DesktopCli {
    public static final String BINARY_VERSION = "1.2.0";
    public static final String PROTOCOL_VERSION = "2.6";
    private final DesktopProcessConfig config;
    private final ObjectMapper mapper = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private volatile DesktopBinaryVersion verifiedVersion;
    private volatile String verifiedProtocolVersion;

    public DesktopCli(DesktopProcessConfig config) { this.config = Objects.requireNonNull(config); }

    public DesktopBinaryVersion verifyVersion() {
        return verifyVersion(deadline(config.timeout()), () -> false);
    }

    private DesktopBinaryVersion verifyVersion(long deadline, BooleanSupplier cancelled) {
        JsonNode data = invoke("version", List.of(), deadline, cancelled).data();
        if (!text(data, "version") || !text(data, "target") || !text(data, "os")) {
            throw new DriverProtocolException("Missing native binary version identity", null, "INVALID_ENVELOPE", Map.of());
        }
        if (!BINARY_VERSION.equals(data.get("version").textValue())) {
            throw new DriverProtocolException("Unsupported agent-desktop binary version: " + data.get("version"),
                    null, "UNSUPPORTED_BINARY", Map.of("expectedBinaryVersion", BINARY_VERSION));
        }
        return verifiedVersion = new DesktopBinaryVersion(data.get("version").textValue(),
                data.get("target").textValue(), data.get("os").textValue());
    }

    /** Observed identities only; reading never starts a process or supplies configured defaults. */
    public java.util.Optional<DesktopBinaryVersion> verifiedVersion() { return java.util.Optional.ofNullable(verifiedVersion); }
    public java.util.Optional<String> verifiedProtocolVersion() { return java.util.Optional.ofNullable(verifiedProtocolVersion); }

    public DesktopCommandResult execute(String command, List<String> arguments) {
        return execute(command, arguments, config.timeout());
    }

    /** The cap includes lazy version validation and command execution, followed by bounded cleanup. */
    public DesktopCommandResult execute(String command, List<String> arguments, Duration timeout) {
        return execute(command, arguments, timeout, () -> false);
    }

    /** A cancellation signal (for example scope::cancelled) is polled throughout the process and drain deadline. */
    public DesktopCommandResult execute(String command, List<String> arguments, Duration timeout, BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled);
        if (command == null || command.isBlank() || command.startsWith("-")) {
            throw new ConfigException("Desktop command must be a nonempty command name");
        }
        arguments = List.copyOf(arguments);
        long deadline = deadline(timeout);
        if (verifiedVersion == null) verifyVersion(deadline, cancelled);
        return invoke(command, arguments, deadline, cancelled);
    }

    private long deadline(Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new ConfigException("Desktop call timeout must be positive");
        }
        Duration cap = timeout.compareTo(config.timeout()) < 0 ? timeout : config.timeout();
        long nanos;
        try { nanos = Math.min(cap.toNanos(), Long.MAX_VALUE / 4); }
        catch (ArithmeticException overflow) { nanos = Long.MAX_VALUE / 4; }
        return System.nanoTime() + nanos;
    }

    private DesktopCommandResult invoke(String command, List<String> arguments, long deadline, BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) {
            throw new DriverOperationException("Desktop call cancelled before launch", null, "CALL_CANCELLED", Map.of("command", command));
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new DriverOperationException("Desktop call interrupted before launch", null, "CALL_INTERRUPTED", Map.of("command", command));
        }
        if (deadline - System.nanoTime() <= 0) {
            throw new DriverOperationException("Desktop deadline expired before launch", null, "CALL_TIMEOUT", Map.of("command", command));
        }
        List<String> args = new ArrayList<>(config.executableCommand());
        args.add(command);
        args.addAll(arguments);
        ProcessBuilder builder = new ProcessBuilder(WindowsProcessArguments.literal(args)).directory(config.workingDirectory().toFile());
        builder.environment().put("AGENT_DESKTOP_HOME", config.stateDirectory().toString());
        // The adapter chooses an isolated namespace; inherited user session selection cannot redirect it.
        builder.environment().remove("AGENT_DESKTOP_SESSION");
        builder.environment().remove("AGENT_DESKTOP_AGENT_ID");
        Process process;
        try { process = builder.start(); }
        catch (IOException failure) {
            throw new EnvironmentException("Cannot start native agent-desktop executable", failure,
                    "BINARY_START_FAILED", Map.of("executable", config.executableCommand().get(0), "command", command));
        }
        LimitedCapture stdout = new LimitedCapture(config.stdoutLimitBytes());
        LimitedCapture stderr = new LimitedCapture(config.stderrLimitBytes());
        ExecutorService readers = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "e2e-desktop-stream-" + process.pid());
            thread.setDaemon(true);
            return thread;
        });
        Map<Long, ProcessHandle> descendants = new LinkedHashMap<>();
        boolean streamsComplete = false;
        boolean interrupted = false;
        RuntimeException primary = null;
        try {
            Future<?> outReader = readers.submit(() -> stdout.drain(process.getInputStream()));
            Future<?> errReader = readers.submit(() -> stderr.drain(process.getErrorStream()));
            process.getOutputStream().close();
            while (process.isAlive()) {
                if (cancelled.getAsBoolean()) throw new CancellationException("Desktop case cancelled");
                rememberDescendants(process, descendants);
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw new TimeoutException("Process exit deadline expired");
                process.waitFor(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(20)), TimeUnit.NANOSECONDS);
            }
            awaitReader(outReader, deadline, cancelled);
            awaitReader(errReader, deadline, cancelled);
            streamsComplete = true;
            DesktopProcessOutput output = output(process, stdout, stderr);
            if (output.stdoutTruncated()) {
                throw protocol("STDOUT_LIMIT", "agent-desktop stdout exceeded the configured byte limit", command, output, null);
            }
            return decode(command, stdout.bytes(), output);
        } catch (CancellationException failure) {
            primary = processFailure("CALL_CANCELLED", "Desktop call cancelled", command, process, stdout, stderr, failure);
            throw primary;
        } catch (TimeoutException failure) {
            primary = processFailure("CALL_TIMEOUT", "Desktop call timed out", command, process, stdout, stderr, failure);
            throw primary;
        } catch (InterruptedException failure) {
            interrupted = true;
            primary = processFailure("CALL_INTERRUPTED", "Desktop call interrupted", command, process, stdout, stderr, failure);
            throw primary;
        } catch (IOException | ExecutionException failure) {
            primary = protocol("STREAM_FAILURE", "Cannot drain agent-desktop output", command, output(process, stdout, stderr), failure);
            throw primary;
        } catch (RuntimeException failure) {
            primary = failure;
            throw failure;
        } finally {
            try {
                if (!streamsComplete) interrupted |= terminate(process, descendants);
                close(process.getInputStream());
                close(process.getErrorStream());
                close(process.getOutputStream());
                readers.shutdownNow();
                long cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
                while (!readers.isTerminated()) {
                    long left = cleanupDeadline - System.nanoTime();
                    if (left <= 0) break;
                    try { readers.awaitTermination(left, TimeUnit.NANOSECONDS); }
                    catch (InterruptedException cleanupInterrupted) { interrupted = true; }
                }
                if (process.isAlive() || !readers.isTerminated()
                        || (!streamsComplete && descendants.values().stream().anyMatch(ProcessHandle::isAlive))) {
                    ResourceCleanupException failure = new ResourceCleanupException("Desktop process resources did not terminate within cleanup allowance");
                    if (primary != null) primary.addSuppressed(failure);
                    else throw failure;
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static void awaitReader(Future<?> reader, long deadline, BooleanSupplier cancelled)
            throws InterruptedException, ExecutionException, TimeoutException {
        while (true) {
            if (cancelled.getAsBoolean()) throw new CancellationException("Desktop case cancelled");
            try {
                reader.get(Math.min(remaining(deadline), TimeUnit.MILLISECONDS.toNanos(20)), TimeUnit.NANOSECONDS);
                return;
            } catch (TimeoutException poll) { remaining(deadline); }
        }
    }

    private static long remaining(long deadline) throws TimeoutException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new TimeoutException("Stream drain deadline expired");
        return remaining;
    }

    private static void rememberDescendants(Process process, Map<Long, ProcessHandle> descendants) {
        process.descendants().forEach(handle -> descendants.put(handle.pid(), handle));
    }

    private static boolean terminate(Process process, Map<Long, ProcessHandle> descendants) {
        rememberDescendants(process, descendants);
        // End children while the parent can still reap them, then end and reap the parent.
        descendants.values().forEach(handle -> { if (handle.isAlive()) handle.destroyForcibly(); });
        long grace = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
        boolean interrupted = false;
        for (ProcessHandle child : descendants.values()) {
            try {
                long left = grace - System.nanoTime();
                if (child.isAlive() && left > 0) child.onExit().get(left, TimeUnit.NANOSECONDS);
            } catch (InterruptedException failure) { interrupted = true; }
            catch (ExecutionException | TimeoutException ignored) { /* Parent destruction still follows. */ }
        }
        process.destroyForcibly();
        long reapDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        while (process.isAlive()) {
            long left = reapDeadline - System.nanoTime();
            if (left <= 0) break;
            try { process.waitFor(left, TimeUnit.NANOSECONDS); }
            catch (InterruptedException failure) { interrupted = true; }
        }
        return interrupted;
    }

    private static void close(java.io.Closeable stream) {
        try { stream.close(); } catch (IOException ignored) { /* All streams are closed independently. */ }
    }

    private static DesktopProcessOutput output(Process process, LimitedCapture stdout, LimitedCapture stderr) {
        byte[] out = stdout.bytes();
        byte[] err = stderr.bytes();
        return new DesktopProcessOutput(process.isAlive() ? -1 : process.exitValue(),
                new String(out, StandardCharsets.UTF_8), new String(err, StandardCharsets.UTF_8),
                stdout.count(), stderr.count(), stdout.truncated(), stderr.truncated());
    }

    private static DriverOperationException processFailure(String code, String message, String command, Process process,
                                                           LimitedCapture stdout, LimitedCapture stderr, Throwable cause) {
        DesktopProcessOutput output = output(process, stdout, stderr);
        return new DriverOperationException(message, cause, code, Map.of("command", command, "pid", Long.toString(process.pid()),
                "stdout", output.stdout(), "stderr", output.stderr(), "stdoutTruncated", Boolean.toString(output.stdoutTruncated()),
                "stderrTruncated", Boolean.toString(output.stderrTruncated())));
    }

    /** Continues consuming discarded bytes so either pipe can always make progress. */
    private static final class LimitedCapture {
        private final int limit;
        private final ByteArrayOutputStream buffer;
        private long count;
        private LimitedCapture(int limit) { this.limit = limit; buffer = new ByteArrayOutputStream(Math.min(limit, 8192)); }
        private void drain(InputStream input) {
            byte[] chunk = new byte[8192];
            try {
                int read;
                while ((read = input.read(chunk)) != -1) append(chunk, read);
            } catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
        private synchronized void append(byte[] chunk, int length) {
            count += length;
            buffer.write(chunk, 0, Math.min(length, limit - buffer.size()));
        }
        private synchronized byte[] bytes() { return buffer.toByteArray(); }
        private synchronized long count() { return count; }
        private synchronized boolean truncated() { return count > limit; }
    }

    private DesktopCommandResult decode(String command, byte[] bytes, DesktopProcessOutput output) {
        if (output.stdout().isBlank()) throw protocol("EMPTY_STDOUT", "Empty agent-desktop stdout", command, output, null);
        JsonNode envelope;
        try { envelope = mapper.readTree(bytes); }
        catch (IOException failure) {
            throw protocol("MALFORMED_JSON", "Malformed agent-desktop JSON", command, output, failure);
        }
        if (envelope == null || !envelope.isObject() || !text(envelope, "version")
                || !text(envelope, "command") || !envelope.path("ok").isBoolean()) {
            throw protocol("INVALID_ENVELOPE", "Missing or invalid required envelope fields", command, output, null);
        }
        if (!PROTOCOL_VERSION.equals(envelope.get("version").textValue())) {
            throw protocol("UNSUPPORTED_PROTOCOL", "Unsupported JSON envelope version: " + envelope.get("version"), command, output, null);
        }
        if (!command.equals(envelope.get("command").textValue())) {
            throw protocol("COMMAND_MISMATCH", "Envelope command does not match request", command, output, null);
        }
        if (!envelope.get("ok").booleanValue()) {
            JsonNode error = envelope.path("error");
            JsonNode disposition = error.path("disposition");
            if (envelope.has("data") || !text(error, "code") || !text(error, "message")
                    || !text(disposition, "delivery") || !text(disposition, "retry")) {
                throw protocol("INVALID_ENVELOPE", "Missing required native error fields", command, output, null);
            }
            String delivery = disposition.get("delivery").textValue();
            String retry = disposition.get("retry").textValue();
            String expectedRetry = switch (delivery) {
                case "not_delivered" -> "safe";
                case "unknown" -> "unknown";
                case "delivery_uncertain", "delivered_unverified", "delivered_verified" -> "unsafe";
                default -> "invalid";
            };
            if (!expectedRetry.equals(retry) || expectedRetry.equals("invalid")) {
                throw protocol("INVALID_ENVELOPE", "Invalid or inconsistent native error disposition", command, output, null);
            }
            throw new DesktopCommandException(command, new DesktopNativeError(error.get("code").textValue(),
                    error.get("message").textValue(), delivery, retry, error.path("suggestion").asText(null),
                    error.get("recovery"), error.get("details")), output);
        }
        if (envelope.has("error") || !(envelope.path("data").isObject() || (command.equals("list-windows") && envelope.path("data").isArray()))) {
            throw protocol("INVALID_ENVELOPE", "Missing or inconsistent command result", command, output, null);
        }
        if (output.exitCode() != 0) {
            throw protocol("INCONSISTENT_EXIT", "Success envelope with nonzero process exit", command, output, null);
        }
        if (command.equals("version")) verifiedProtocolVersion = envelope.get("version").textValue();
        return new DesktopCommandResult(command, envelope.get("data"), output);
    }

    private static boolean text(JsonNode node, String field) {
        return node.path(field).isTextual() && !node.path(field).textValue().isBlank();
    }

    private static DriverProtocolException protocol(String code, String message, String command,
                                                      DesktopProcessOutput output, Throwable cause) {
        return new DriverProtocolException(message, cause, code, Map.of("command", command,
                "exitCode", Integer.toString(output.exitCode()), "stdout", output.stdout(), "stderr", output.stderr()));
    }

}
