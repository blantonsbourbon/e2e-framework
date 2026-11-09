package dev.e2e.desktop;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import static org.junit.jupiter.api.Assertions.*;

class DesktopOwnershipTest {
    @TempDir Path temporary;
    static Path directory;
    static String scenario;
    static Process attached;
    @Test void junitTerminatesOwnedProcessEvenWhenNativeInventoryFailsDuringInitialization() throws Exception {
        directory = temporary;
        for (String mode : List.of("owned", "inventory-fails", "expired-case", "cancelled")) {
            scenario = mode;
            Files.deleteIfExists(directory.resolve("pid"));
            var summary = run(OwnedCase.class);
            assertEquals(mode.equals("owned") ? 1 : 0, summary.getTestsSucceededCount());
            assertEquals(mode.equals("owned") ? 0 : 1, summary.getTestsFailedCount());
            long pid = Long.parseLong(Files.readString(directory.resolve("pid")));
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "Owned child must be reaped");
        }
    }
    @Test void junitLeavesUserAttachedProcessRunning() throws Exception {
        directory = temporary; scenario = "owned";
        attached = new ProcessBuilder(childCommand()).start();
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (!Files.exists(directory.resolve("pid")) && System.nanoTime() < deadline) Thread.sleep(10);
            var summary = run(AttachedCase.class);
            assertEquals(1, summary.getTestsSucceededCount());
            assertTrue(attached.isAlive());
        } finally { attached.destroyForcibly(); assertTrue(attached.waitFor(3, TimeUnit.SECONDS)); }
    }
    static DesktopCli cli() {
        return new DesktopCli(new DesktopProcessConfig(List.of(java(), "-XX:ActiveProcessorCount=2", "-cp",
                System.getProperty("java.class.path"), FakeLifecycleCli.class.getName(), scenario), directory,
                directory, Duration.ofSeconds(3), 16384, 1024));
    }
    static String java() { return Path.of(System.getProperty("java.home"), "bin", "java").toString(); }
    static List<String> childCommand() {
        return List.of(java(), "-XX:ActiveProcessorCount=2", "-cp", System.getProperty("java.class.path"),
                OwnedChild.class.getName(), directory.resolve("pid").toString());
    }
    static org.junit.platform.launcher.listeners.TestExecutionSummary run(Class<?> type) {
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClass(type)).build(), listener);
        return listener.getSummary();
    }
    public static class OwnedCase {
        @RegisterExtension static E2eExtension extension = E2eExtension.builder()
                .overrides(Map.of("timeout.case", Duration.ofSeconds(2))).build();
        @BeforeEach void initialize(CaseContext context) {
            var command = childCommand();
            DesktopApplication app = new DesktopSession(context.scope(), cli())
                    .launch(Path.of(command.get(0)), command.subList(1, command.size()));
            assertEquals(Ownership.FRAMEWORK_OWNED, app.ownership());
        }
        @Test void running(CaseContext context) throws Exception {
            if (scenario.equals("expired-case")) Thread.sleep(2100);
            if (scenario.equals("cancelled")) context.cancel();
        }
    }
    public static class AttachedCase {
        @RegisterExtension static E2eExtension extension = E2eExtension.builder().build();
        @Test void attach(CaseContext context) {
            assertEquals(Ownership.USER_PROVIDED,
                    new DesktopSession(context.scope(), cli()).attach(attached.pid()).ownership());
        }
    }
    public static class OwnedChild {
        public static void main(String[] args) throws Exception {
            Files.writeString(Path.of(args[0]), Long.toString(ProcessHandle.current().pid()));
            Thread.sleep(20000);
        }
    }
}
