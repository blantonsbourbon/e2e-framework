package dev.e2e.desktop;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.session.DesktopSessionGuard;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cross-process mutex for the interactive desktop session (spec A12).
 *
 * <p>One OS-level {@link FileLock} guards a well-known lock file per
 * interactive session. Any number of contender JVMs — CI workers, IDE runs,
 * forked test JVMs — serialize on it: the first acquires, the rest wait up to
 * {@code desktop.session-lock.timeout} and then fail with an
 * {@link EnvironmentError} ({@code DESKTOP_SESSION_LOCK_TIMEOUT}) instead of
 * ever interleaving input. The lock is released automatically by the OS if a
 * holder JVM dies, so stale locks cannot wedge a node.
 *
 * <p><b>Location.</b> The lock file lives in {@code desktop.session-lock.dir}
 * when configured, otherwise {@code <java.io.tmpdir>/e2e-desktop-session/}.
 * The file name is {@code session-<sha256>.lock} where the hash covers the
 * detected interactive-session identity: the first non-blank of
 * {@code E2E_DESKTOP_SESSION_ID}, {@code XDG_SESSION_ID},
 * {@code DESKTOP_SESSION}, {@code SESSIONNAME}, {@code WAYLAND_DISPLAY},
 * {@code DISPLAY}, plus {@code user.name}. On Windows, {@code SESSIONNAME}
 * distinguishes interactive sessions (e.g. {@code Console}) from Session 0
 * services ({@code Services}); on Linux/X11 the display/session variables do
 * the same job. Two runners on the same desktop therefore collide on the same
 * file even with <em>different</em> {@code drivers.agent-desktop.state-dir}
 * values — independent state dirs never substitute for this mutex.
 *
 * <p><b>Reentrancy.</b> Locks are per-JVM <em>and per-thread</em>: a second
 * acquire of the same file on the holding thread shares the lock
 * (refcounted), so a case-level guard and the lazily created desktop
 * session — both running on the case thread — nest without deadlock. An
 * acquire on a <em>different</em> thread of the same JVM contends exactly
 * like another process: it waits up to the lock timeout, so parallel case
 * executions on one node still serialize instead of interleaving input.
 *
 * <p><b>{@code execution.concurrency}</b> does not bypass this mutex: it only
 * controls how many case slots the runner schedules; every Desktop or
 * cross-end case still passes through the same per-session lock, so desktop
 * cases on one node serialize regardless of the configured concurrency.
 */
public final class DesktopSessionLock implements AutoCloseable, DesktopSessionGuard {

    private static final String LOCK_DIR_ENV = "E2E_DESKTOP_SESSION_LOCK_DIR";
    private static final String SESSION_ID_ENV = "E2E_DESKTOP_SESSION_ID";
    private static final long POLL_MILLIS = 50;

    /** Held entries keyed by canonical lock-file path; guards same-JVM nesting. */
    private static final Map<Path, Held> HELD = new ConcurrentHashMap<>();

    private final Path lockFile;
    private final Held held;
    private final boolean shared;
    private volatile boolean closed;

    private DesktopSessionLock(Path lockFile, Held held, boolean shared) {
        this.lockFile = lockFile;
        this.held = held;
        this.shared = shared;
    }

    /**
     * Acquires the desktop session lock for the case configuration, waiting
     * up to {@code config.desktopSessionLockTimeout()}.
     */
    public static DesktopSessionLock acquire(E2eConfig config) {
        if (config == null) {
            throw new ConfigError("E2eConfig must not be null",
                    null, Map.of("key", "e2e.config"));
        }
        Duration timeout = config.desktopSessionLockTimeout();
        Path dir = config.desktopSessionLockDir() == null
                ? null : Paths.get(config.desktopSessionLockDir());
        return acquire(timeout, dir);
    }

    /**
     * Acquires the session lock under an explicit directory (tests and
     * embedded callers). {@code lockDir} null selects the well-known
     * per-session temp location.
     */
    public static DesktopSessionLock acquire(Duration timeout, Path lockDir) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new ConfigError("session lock timeout must be positive",
                    null, Map.of("key", "desktop.session-lock.timeout",
                            "value", String.valueOf(timeout)));
        }
        Path file = lockFileFor(lockDir);
        Path canonical;
        try {
            canonical = file.toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            throw new EnvironmentError(
                    "cannot resolve desktop session lock path: " + file,
                    e, "LOCK_PATH_INVALID", Map.of("path", String.valueOf(file)));
        }

        return acquireOnChannel(canonical, timeout);
    }

    /** {@link DesktopSessionGuard} entry point used by the JUnit extension. */
    @Override
    public AutoCloseable acquireSession(E2eConfig config) {
        return acquire(config);
    }

    /** The concrete lock file this handle guards. */
    public Path lockFile() {
        return lockFile;
    }

    /** Hash-derived session identity component (diagnostics only). */
    public String sessionIdentity() {
        return sessionIdentity(System.getenv());
    }

    /** True when this handle shares a lock already held in this JVM. */
    public boolean shared() {
        return shared;
    }

    /**
     * Releases this handle. The OS lock is dropped only when the last
     * same-JVM handle closes; idempotent.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        synchronized (HELD) {
            // Every handle holds one reference; the OS lock is released
            // only when the LAST same-JVM handle closes, regardless of the
            // order handles are closed in.
            if (--held.refs > 0) {
                return;
            }
            HELD.remove(lockFile, held);
        }
        try {
            held.lock.release();
        } catch (IOException ignored) {
            // channel close below releases it regardless
        } finally {
            try {
                held.channel.close();
            } catch (IOException ignored) {
                // nothing more to do; the OS reclaims the lock on close
            }
        }
    }

    // ---------- acquisition ----------

    /**
     * Lock loop for one canonical path. The in-JVM registry is re-checked on
     * every iteration so concurrent same-JVM acquirers always collapse onto
     * the single held entry instead of racing the OS lock.
     */
    private static DesktopSessionLock acquireOnChannel(Path file, Duration timeout) {
        try {
            Files.createDirectories(file.getParent());
        } catch (IOException e) {
            throw new EnvironmentError(
                    "cannot create desktop session lock directory: "
                            + file.getParent(),
                    e, "LOCK_DIR_UNCREATABLE",
                    Map.of("path", String.valueOf(file.getParent())));
        }
        FileChannel channel;
        try {
            channel = FileChannel.open(file,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new EnvironmentError(
                    "cannot open desktop session lock file: " + file,
                    e, "LOCK_FILE_UNAVAILABLE",
                    Map.of("path", file.toString()));
        }

        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (true) {
                synchronized (HELD) {
                    Held existing = HELD.get(file);
                    if (existing != null) {
                        if (existing.owner == Thread.currentThread()) {
                            // Same case thread already holds this session
                            // (e.g. case guard → session factory): nest.
                            existing.refs++;
                            return new DesktopSessionLock(file, existing, true);
                        }
                        // Held by another thread of this JVM: contend like
                        // a foreign process — wait for release or timeout.
                    }
                }

                FileLock lock;
                try {
                    lock = channel.tryLock();
                } catch (OverlappingFileLockException e) {
                    // Same-JVM overlap that lost the registry race; the
                    // holder registers momentarily — retry.
                    lock = null;
                } catch (IOException e) {
                    throw new EnvironmentError(
                            "failed to lock desktop session file: " + file,
                            e, "LOCK_FAILED", Map.of("path", file.toString()));
                }

                if (lock != null) {
                    Held held = new Held(channel, lock, 1, Thread.currentThread());
                    synchronized (HELD) {
                        Held existing = HELD.get(file);
                        if (existing != null
                                && existing.owner == Thread.currentThread()) {
                            // Same-thread acquirer registered first; release
                            // our just-taken lock and nest instead.
                            try {
                                lock.release();
                            } catch (IOException ignored) {
                            }
                            try {
                                channel.close();
                            } catch (IOException ignored) {
                            }
                            existing.refs++;
                            return new DesktopSessionLock(file, existing, true);
                        }
                        if (existing == null) {
                            HELD.put(file, held);
                        } else {
                            // Held by another thread: we somehow won the OS
                            // lock anyway (shouldn't happen); release ours
                            // and keep waiting on theirs.
                            try {
                                lock.release();
                            } catch (IOException ignored) {
                            }
                            try {
                                channel.close();
                            } catch (IOException ignored) {
                            }
                            throw new EnvironmentError(
                                    "internal session-lock race on " + file,
                                    "LOCK_RACE", Map.of("path", file.toString()));
                        }
                    }
                    writeOwnerInfo(channel);
                    return new DesktopSessionLock(file, held, false);
                }

                long remainingMs = (deadline - System.nanoTime()) / 1_000_000;
                if (remainingMs <= 0) {
                    throw lockTimeout(file, timeout);
                }
                try {
                    Thread.sleep(Math.min(POLL_MILLIS, Math.max(1, remainingMs)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new EnvironmentError(
                            "interrupted while waiting for the desktop session "
                                    + "lock: " + file,
                            e, "LOCK_INTERRUPTED",
                            Map.of("path", file.toString()));
                }
            }
        } catch (RuntimeException | Error e) {
            try {
                channel.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private static EnvironmentError lockTimeout(Path file, Duration timeout) {
        return new EnvironmentError(
                "timed out after " + timeout.toMillis()
                        + "ms waiting for the interactive desktop session lock "
                        + file + "; another e2e process holds this desktop "
                        + "session — desktop cases on one node must serialize",
                "DESKTOP_SESSION_LOCK_TIMEOUT",
                Map.of("path", file.toString(),
                        "timeoutMs", String.valueOf(timeout.toMillis())));
    }

    /** Best-effort owner stamp for post-mortem diagnostics. */
    private static void writeOwnerInfo(FileChannel channel) {
        try {
            String info = "pid=" + ProcessHandle.current().pid()
                    + " acquiredAt=" + Instant.now() + "\n";
            channel.truncate(0);
            channel.write(ByteBuffer.wrap(info.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException ignored) {
            // diagnostics only — never fail acquisition over the stamp
        }
    }

    // ---------- location ----------

    /**
     * Resolves the lock file: {@code lockDir/session-<hash>.lock}, or the
     * well-known {@code <tmpdir>/e2e-desktop-session/} location when
     * {@code lockDir} is null or the {@code E2E_DESKTOP_SESSION_LOCK_DIR}
     * environment variable is unset/blank.
     */
    public static Path lockFileFor(Path lockDir) {
        Path dir = lockDir;
        if (dir == null) {
            String env = System.getenv(LOCK_DIR_ENV);
            dir = env == null || env.isBlank()
                    ? Paths.get(System.getProperty("java.io.tmpdir"),
                            "e2e-desktop-session")
                    : Paths.get(env);
        }
        return dir.resolve("session-" + sessionHash() + ".lock");
    }

    private static String sessionHash() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(
                    sessionIdentity(System.getenv()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Session identity string: first non-blank interactive-session variable
     * plus the OS user, so distinct sessions AND distinct users never share
     * a lock file accidentally.
     */
    static String sessionIdentity(Map<String, String> env) {
        String session = null;
        for (String key : new String[]{SESSION_ID_ENV, "XDG_SESSION_ID",
                "DESKTOP_SESSION", "SESSIONNAME", "WAYLAND_DISPLAY", "DISPLAY"}) {
            String v = env.get(key);
            if (v != null && !v.isBlank()) {
                session = key + "=" + v.trim();
                break;
            }
        }
        if (session == null) {
            session = "user=" + System.getProperty("user.name", "?");
        }
        return session + "|user=" + System.getProperty("user.name", "?");
    }

    // ---------- internals ----------

    private static final class Held {
        final FileChannel channel;
        final FileLock lock;
        final Thread owner;
        int refs;

        Held(FileChannel channel, FileLock lock, int refs, Thread owner) {
            this.channel = channel;
            this.lock = lock;
            this.refs = refs;
            this.owner = owner;
        }
    }
}
