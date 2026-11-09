package dev.e2e.desktop;

import dev.e2e.core.EnvironmentException;
import java.nio.file.*;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DesktopLockTest {
    @TempDir Path temporary;
    @Test void independentJvmsCannotEnterSameDesktopUntilOwnerReleases() throws Exception {
        Path lock = temporary.resolve("desktop.lock");
        Process child;
        try (var lease = DesktopLock.acquire(lock, Duration.ofSeconds(2), () -> false)) {
            child = child(lock, "timeout");
            assertTrue(child.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue(), new String(child.getInputStream().readAllBytes()));
            EnvironmentException failure = assertThrows(EnvironmentException.class,
                    () -> DesktopLock.acquire(lock, Duration.ofMillis(100), () -> false));
            assertEquals("DESKTOP_LOCK_TIMEOUT", failure.platformCode());
            // Closing a competing channel in this JVM must not release the owner's OS lock.
            child = child(lock, "timeout");
            assertTrue(child.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue(), new String(child.getInputStream().readAllBytes()));
        }
        child = child(lock, "acquire");
        assertTrue(child.waitFor(5, TimeUnit.SECONDS));
        assertEquals(0, child.exitValue(), new String(child.getInputStream().readAllBytes()));
    }
    private Process child(Path lock, String mode) throws Exception {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:ActiveProcessorCount=2", "-cp", System.getProperty("java.class.path"),
                LockChild.class.getName(), lock.toString(), mode).redirectErrorStream(true).start();
    }
    public static final class LockChild {
        public static void main(String[] args) throws Exception {
            try (var lease = DesktopLock.acquire(Path.of(args[0]), Duration.ofMillis(200), () -> false)) {
                if (args[1].equals("timeout")) throw new AssertionError("Interleaved desktop access");
            } catch (EnvironmentException expected) {
                if (!args[1].equals("timeout") || !"DESKTOP_LOCK_TIMEOUT".equals(expected.platformCode())) throw expected;
            }
        }
    }
}
