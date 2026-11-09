package dev.e2e.desktop.process;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * Low-level process boundary for the agent-desktop CLI.
 *
 * <p>Every invocation is a {@link ProcessBuilder} argument list — never a
 * shell string. stdout and stderr are drained concurrently on daemon reader
 * tasks into separate, byte-capped buffers, so a chatty child can neither
 * deadlock the call nor exhaust memory. On timeout or interruption the whole
 * owned process tree is killed forcibly and reader tasks are reaped within a
 * bounded grace period.
 */
public final class CliProcessRunner implements AutoCloseable {

    /** Grace period to reap the process and its readers after a kill. */
    private static final long REAP_TIMEOUT_MILLIS = 5_000;

    private final ExecutorService io;

    public CliProcessRunner() {
        this.io = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "agent-desktop-io");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Runs {@code command} (executable plus argument list) and waits up to
     * {@code timeout} for it to exit.
     *
     * @param workingDirectory process working directory, or null to inherit
     * @param extraEnv         extra environment variables merged into the child env
     * @param maxStdoutBytes   cap on retained stdout bytes (stream keeps draining past it)
     * @param maxStderrBytes   cap on retained stderr bytes
     * @return the captured result; never null. On timeout {@code timedOut()} is
     *         true and partial output is retained up to the caps.
     * @throws IOException          if the process cannot be started
     */
    public ProcessResult run(List<String> command, Path workingDirectory,
                             Map<String, String> extraEnv, Duration timeout,
                             int maxStdoutBytes, int maxStderrBytes)
            throws IOException {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command must not be empty");
        }
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }

        ProcessBuilder pb = new ProcessBuilder(command);
        if (workingDirectory != null) {
            pb.directory(workingDirectory.toFile());
        }
        if (extraEnv != null && !extraEnv.isEmpty()) {
            pb.environment().putAll(extraEnv);
        }
        pb.redirectErrorStream(false);

        Process process = pb.start();

        BoundedBuffer stdout = new BoundedBuffer(maxStdoutBytes);
        BoundedBuffer stderr = new BoundedBuffer(maxStderrBytes);
        Future<?> stdoutReader = io.submit(() -> drain(process.getInputStream(), stdout));
        Future<?> stderrReader = io.submit(() -> drain(process.getErrorStream(), stderr));

        boolean finished;
        boolean interrupted = false;
        try {
            finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            finished = false;
            interrupted = true;
        }

        boolean timedOut = !finished;
        if (!finished) {
            killTree(process);
            try {
                process.waitFor(REAP_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                // Keep reaping; restore the interrupt flag before returning.
                interrupted = true;
            }
        }

        reap(stdoutReader);
        reap(stderrReader);

        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        int exitCode;
        try {
            exitCode = process.isAlive() ? -1 : process.exitValue();
        } catch (IllegalThreadStateException e) {
            exitCode = -1;
        }

        return new ProcessResult(
                exitCode,
                stdout.utf8(),
                stderr.utf8(),
                timedOut,
                interrupted,
                stdout.overflowed(),
                stderr.overflowed());
    }

    /** Reads one stream to EOF into {@code buffer}; the buffer enforces the cap. */
    private static void drain(InputStream in, BoundedBuffer buffer) {
        byte[] chunk = new byte[8192];
        try {
            int n;
            while ((n = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, n);
            }
        } catch (IOException ignored) {
            // Stream closed by process death; partial capture is still valid.
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // Nothing useful to do; reader task ends either way.
            }
        }
    }

    /** Waits for a reader task within the reap bound, then cancels it. */
    private static void reap(Future<?> reader) {
        try {
            reader.get(REAP_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            reader.cancel(true);
        } catch (Exception ignored) {
            // ExecutionException/InterruptedException: the capture is partial
            // but bounded; the process is already dead or dying.
        }
    }

    /** Forcibly kills the process and every descendant it owns. */
    private static void killTree(Process process) {
        try {
            List<ProcessHandle> descendants = process.toHandle().descendants()
                    .collect(Collectors.toList());
            for (ProcessHandle child : descendants) {
                child.destroyForcibly();
            }
        } catch (RuntimeException ignored) {
            // Fall through to killing the direct process regardless.
        }
        process.destroyForcibly();
    }

    @Override
    public void close() {
        io.shutdownNow();
    }
}
