package dev.e2e.desktop;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.EnvironmentError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ticket #10 / A12: the cross-process desktop session mutex. Contention is
 * exercised with a REAL second JVM ({@link LockContender} launched through
 * {@code ProcessBuilder} on the test classpath) plus same-JVM thread
 * contention — no mocks of the locking layer.
 */
class DesktopSessionLockTest {

    @TempDir
    Path tempDir;

    private static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin", "java");
    }

    private static String testClasspath() {
        return System.getProperty("java.class.path");
    }

    private Path lockDir() {
        return tempDir.resolve("locks");
    }

    private Process startContender(long holdMillis, long timeoutMillis,
                                   Path stdoutFile) throws IOException {
        return new ProcessBuilder(javaBinary().toString(),
                "-cp", testClasspath(),
                "dev.e2e.desktop.LockContender",
                lockDir().toString(),
                String.valueOf(holdMillis),
                String.valueOf(timeoutMillis))
                .redirectOutput(stdoutFile.toFile())
                .redirectErrorStream(false)
                .start();
    }

    private static String readIfExists(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file) : "";
        } catch (IOException e) {
            return "";
        }
    }

    // ================================================================ cross-process

    @Test
    void secondJvmWaitsForReleaseThenAcquires() throws Exception {
        Path out = tempDir.resolve("contender.out");
        Process contender;
        try (DesktopSessionLock held = DesktopSessionLock.acquire(
                Duration.ofSeconds(10), lockDir())) {
            contender = startContender(200, 15_000, out);
            // While we hold the lock the contender must NOT acquire.
            Thread.sleep(600);
            assertFalse(readIfExists(out).contains("ACQUIRED"),
                    "contender acquired while the session lock was held: "
                            + readIfExists(out));
            assertTrue(contender.isAlive(), "contender should still be waiting");
        } // release
        boolean exited = contender.waitFor(20, TimeUnit.SECONDS);
        assertTrue(exited, "contender did not finish");
        assertEquals(0, contender.exitValue());
        String output = readIfExists(out);
        assertTrue(output.contains("ACQUIRED"), "contender never acquired: " + output);
        assertTrue(output.contains("RELEASED"), "contender never released: " + output);
    }

    @Test
    void secondJvmFailsExplicitlyOnLockTimeout() throws Exception {
        Path out = tempDir.resolve("contender-timeout.out");
        try (DesktopSessionLock held = DesktopSessionLock.acquire(
                Duration.ofSeconds(10), lockDir())) {
            Process contender = startContender(0, 400, out);
            boolean exited = contender.waitFor(20, TimeUnit.SECONDS);
            assertTrue(exited);
            assertEquals(3, contender.exitValue(), "expected timeout exit: "
                    + readIfExists(out));
            assertTrue(readIfExists(out).contains("DESKTOP_SESSION_LOCK_TIMEOUT"),
                    "expected explicit lock-timeout error: " + readIfExists(out));
        }
    }

    @Test
    void releasedLockFileDoesNotStrandWaiters() throws Exception {
        // Acquire → release → a fresh contender acquires immediately.
        DesktopSessionLock first = DesktopSessionLock.acquire(
                Duration.ofSeconds(5), lockDir());
        first.close();
        Path out = tempDir.resolve("contender-free.out");
        Process contender = startContender(0, 10_000, out);
        boolean exited = contender.waitFor(20, TimeUnit.SECONDS);
        assertTrue(exited);
        assertEquals(0, contender.exitValue(), readIfExists(out));
        assertTrue(readIfExists(out).contains("ACQUIRED"));
    }

    // ================================================================ same JVM

    @Test
    void sameThreadAcquiresAreReentrant() {
        DesktopSessionLock outer = DesktopSessionLock.acquire(
                Duration.ofSeconds(5), lockDir());
        try {
            DesktopSessionLock inner = DesktopSessionLock.acquire(
                    Duration.ofSeconds(5), lockDir());
            assertTrue(inner.shared(), "same-thread acquire should nest");
            inner.close();
            // Outer still holds: same thread nests again rather than failing.
            DesktopSessionLock inner2 = DesktopSessionLock.acquire(
                    Duration.ofSeconds(5), lockDir());
            assertTrue(inner2.shared());
            inner2.close();
        } finally {
            outer.close();
        }
        // After full release the same thread acquires cleanly again.
        DesktopSessionLock again = DesktopSessionLock.acquire(
                Duration.ofSeconds(5), lockDir());
        again.close();
    }

    @Test
    void differentThreadInSameJvmContendsAndTimesOut() throws Exception {
        DesktopSessionLock held = DesktopSessionLock.acquire(
                Duration.ofSeconds(10), lockDir());
        try {
            // Same JVM, different thread → real contention, bounded failure.
            java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                    new java.util.concurrent.atomic.AtomicReference<>();
            Thread contender = new Thread(() -> {
                try {
                    DesktopSessionLock.acquire(Duration.ofMillis(300), lockDir());
                } catch (Throwable t) {
                    failure.set(t);
                }
            });
            contender.start();
            contender.join(10_000);
            assertFalse(contender.isAlive());
            assertInstanceOf(EnvironmentError.class, failure.get());
            assertEquals("DESKTOP_SESSION_LOCK_TIMEOUT",
                    ((EnvironmentError) failure.get()).platformErrorCode());
        } finally {
            held.close();
        }
    }

    @Test
    void differentThreadAcquiresAfterRelease() throws Exception {
        DesktopSessionLock held = DesktopSessionLock.acquire(
                Duration.ofSeconds(10), lockDir());
        Thread waiter = new Thread(() -> {
            try {
                DesktopSessionLock l = DesktopSessionLock.acquire(
                        Duration.ofSeconds(10), lockDir());
                l.close();
            } catch (EnvironmentError e) {
                throw new AssertionError(e);
            }
        });
        waiter.start();
        Thread.sleep(300);
        assertTrue(waiter.isAlive(), "waiter should block on the held lock");
        held.close();
        waiter.join(10_000);
        assertFalse(waiter.isAlive(), "waiter should acquire after release");
    }

    // ================================================================ config mapping

    @Test
    void independentStateDirsDoNotSubstituteForTheMutex() throws Exception {
        // Two case configs differing ONLY in agent-desktop state dir still
        // resolve to the same session lock file.
        E2eConfig a = configWith("state-a");
        E2eConfig b = configWith("state-b");
        assertNotEquals(a.agentDesktopStateDir(), b.agentDesktopStateDir());
        Path fa = DesktopSessionLock.lockFileFor(Paths.get(a.desktopSessionLockDir()));
        Path fb = DesktopSessionLock.lockFileFor(Paths.get(b.desktopSessionLockDir()));
        assertEquals(fa, fb, "state dir must not influence the lock file");

        // Functionally: the lock held via A blocks B on another thread, and
        // B proceeds once A releases — one mutex for both configs.
        DesktopSessionLock held = DesktopSessionLock.acquire(a);
        AtomicBoolean acquired = new AtomicBoolean(false);
        Thread t = new Thread(() -> {
            try (DesktopSessionLock l = DesktopSessionLock.acquire(b)) {
                acquired.set(true);
            }
        });
        t.start();
        Thread.sleep(400);
        assertFalse(acquired.get(), "B acquired while A held the session lock");
        held.close();
        t.join(10_000);
        assertTrue(acquired.get(), "B should acquire after A released");
    }

    @Test
    void lockFileLocationIsWellKnownPerSession() {
        Path file = DesktopSessionLock.lockFileFor(null);
        assertTrue(file.getFileName().toString().startsWith("session-"));
        assertTrue(file.getFileName().toString().endsWith(".lock"));
        assertEquals("e2e-desktop-session", file.getParent().getFileName().toString());
    }

    @Test
    void e2eConfigAcquireHonoursLockDir() {
        E2eConfig config = configWith("state-x");
        try (DesktopSessionLock lock = DesktopSessionLock.acquire(config)) {
            Path expectedDir = lockDir().toAbsolutePath().normalize();
            assertEquals(expectedDir, lock.lockFile().getParent());
            assertTrue(lock.lockFile().getFileName().toString().startsWith("session-"));
        }
    }

    private E2eConfig configWith(String stateDirName) {
        E2eConfig d = E2eConfig.defaults();
        return new E2eConfig(d.runTarget(), d.baseUrl(), d.browser(), d.mode(),
                d.appPath(), d.appArgs(), d.attachToExisting(), d.windowTitle(),
                d.windowAppName(), d.playwrightDriverPath(), javaBinary().toString(),
                tempDir.resolve(stateDirName).toString(), d.agentDesktopVersion(),
                d.agentDesktopProtocolVersions(), d.desktopForegroundInput(),
                Duration.ofSeconds(10), lockDir().toString(),
                Duration.ofSeconds(5), d.assertionTimeout(), d.caseTimeout(),
                d.cleanupTimeout(), d.maxConcurrency(), d.maxReruns(),
                d.resultsDirectory(), d.allureResultsDirectory(), d.attachmentPolicy(),
                d.webTrace(), d.webVideo(), d.allowEmptySelection(),
                d.sensitiveScreenshots());
    }
}
