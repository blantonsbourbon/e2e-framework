package dev.e2e.desktop;

import dev.e2e.core.error.EnvironmentError;

import java.nio.file.Path;
import java.time.Duration;

/**
 * Cross-process contender for {@link DesktopSessionLockTest}: a real second
 * JVM that tries to acquire the same session lock file. Prints one status
 * line per phase to stdout so the parent can observe exactly when (or
 * whether) it acquired:
 *
 * <pre>
 *   ACQUIRED &lt;epochMillis&gt;   — lock obtained
 *   RELEASED &lt;epochMillis&gt;   — lock released after the hold period
 *   TIMEOUT &lt;code&gt;           — bounded wait expired (exit 3)
 *   ERROR &lt;class&gt;: &lt;msg&gt; — unexpected failure (exit 4)
 * </pre>
 *
 * <p>Args: {@code <lockDir> <holdMillis> <timeoutMillis>}.
 */
public final class LockContender {

    private LockContender() {
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        long holdMillis = Long.parseLong(args[1]);
        long timeoutMillis = Long.parseLong(args[2]);
        try {
            DesktopSessionLock lock = DesktopSessionLock.acquire(
                    Duration.ofMillis(timeoutMillis), dir);
            System.out.println("ACQUIRED " + System.currentTimeMillis());
            System.out.flush();
            Thread.sleep(holdMillis);
            lock.close();
            System.out.println("RELEASED " + System.currentTimeMillis());
            System.out.flush();
        } catch (EnvironmentError e) {
            System.out.println("TIMEOUT " + e.platformErrorCode());
            System.out.flush();
            System.exit(3);
        } catch (Throwable t) {
            System.out.println("ERROR " + t.getClass().getName() + ": " + t.getMessage());
            System.out.flush();
            System.exit(4);
        }
    }
}
