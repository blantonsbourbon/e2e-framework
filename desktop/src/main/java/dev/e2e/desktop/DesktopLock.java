package dev.e2e.desktop;

import dev.e2e.core.*;
import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/** Cooperative cross-JVM desktop exclusion. Never delete a lock file while another JVM may use it. */
public final class DesktopLock implements AutoCloseable {
    // Keep one channel per canonical file in this JVM. On POSIX, closing any second channel
    // for the same file can release the owner's process-wide OS lock.
    private static final ConcurrentHashMap<Path, Semaphore> LOCAL = new ConcurrentHashMap<>();
    private final FileChannel channel;
    private final FileLock lock;
    private final Semaphore local;
    private final AtomicBoolean closed = new AtomicBoolean();
    private DesktopLock(FileChannel channel, FileLock lock, Semaphore local) {
        this.channel = channel; this.lock = lock; this.local = local;
    }

    /** Explicit file seam for integration tests; production always uses the per-user default path. */
    public static DesktopLock acquire(Path file, Duration timeout, BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled);
        TimeoutBudget budget = TimeoutBudget.start(timeout);
        FileChannel channel = null;
        boolean transferred = false;
        Semaphore local = null;
        boolean localAcquired = false;
        try {
            Path absolute = file.toAbsolutePath().normalize();
            Files.createDirectories(absolute.getParent());
            Path canonical = Files.exists(absolute) ? absolute.toRealPath()
                    : absolute.getParent().toRealPath().resolve(absolute.getFileName());
            local = LOCAL.computeIfAbsent(canonical, ignored -> new Semaphore(1));
            while (!budget.expired()) {
                checkCancelled(cancelled, absolute);
                if (local.tryAcquire()) { localAcquired = true; break; }
                pause(budget, absolute);
            }
            if (!localAcquired) throw failure("Timed out waiting for exclusive interactive desktop access", "DESKTOP_LOCK_TIMEOUT", absolute, null);
            channel = FileChannel.open(canonical, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            while (!budget.expired()) {
                checkCancelled(cancelled, absolute);
                try {
                    FileLock lock = channel.tryLock();
                    if (lock != null) { transferred = true; return new DesktopLock(channel, lock, local); }
                } catch (OverlappingFileLockException busyInThisJvm) { /* same bounded wait as another JVM */ }
                pause(budget, absolute);
            }
            throw failure("Timed out waiting for exclusive interactive desktop access", "DESKTOP_LOCK_TIMEOUT", absolute, null);
        } catch (IOException error) {
            throw failure("Cannot open desktop lock; check the per-user lock directory", "DESKTOP_LOCK_FAILED", file, error);
        } finally {
            // A successfully locked channel is transferred to the lease.
            if (channel != null) {
                try {
                    if (!transferred) channel.close();
                } catch (IOException ignored) { }
            }
            if (!transferred && localAcquired) local.release();
        }
    }
    private static void checkCancelled(BooleanSupplier cancelled, Path file) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw failure("Desktop lock wait cancelled", "DESKTOP_LOCK_CANCELLED", file, null);
    }
    private static void pause(TimeoutBudget budget, Path file) {
        try { Thread.sleep(Math.min(25, Math.max(1, budget.remaining().toMillis()))); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw failure("Desktop lock wait interrupted", "DESKTOP_LOCK_CANCELLED", file, interrupted);
        }
    }
    private static EnvironmentException failure(String message, String code, Path file, Throwable cause) {
        return new EnvironmentException(message, cause, code, Map.of("lockFile", file.toString()));
    }
    /** User-wide serialization is conservative when Windows session identity is unavailable. */
    public static Path defaultPath() {
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank())
            return Path.of(localAppData, "e2e", "desktop.lock").toAbsolutePath().normalize();
        String profile = System.getenv("USERPROFILE");
        return Path.of(profile == null || profile.isBlank() ? System.getProperty("user.home") : profile,
                ".e2e", "desktop.lock").toAbsolutePath().normalize();
    }
    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try { if (lock.isValid()) lock.release(); }
        catch (IOException error) { throw new ResourceCleanupException("Cannot release desktop lock", error); }
        finally {
            try { channel.close(); }
            catch (IOException error) { throw new ResourceCleanupException("Cannot close desktop lock channel", error); }
            finally { local.release(); }
        }
    }
}
