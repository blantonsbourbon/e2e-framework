package dev.e2e.desktop;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Real process protocol acceptance only; no native Windows certification claim. */
class DesktopPrivacyAcceptanceTest {
    @TempDir Path output;
    @Test void envSecretIsRemovedBeforeDesktopSnapshotAndStderrMaterializationAndScreenshotIsNotInvoked() throws Exception {
        String secret = "desktop-secret-" + UUID.randomUUID();
        Path archive = output.resolve("archive"); Path log = output.resolve("junit.log");
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-De2e.results.directory=" + archive,
            "-De2e.sensitive.environment=TICKET14_DESKTOP_PASSWORD", "-cp", System.getProperty("java.class.path"), Worker.class.getName());
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("TICKET14_DESKTOP_PASSWORD", secret);
        var process = builder.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Desktop privacy process timed out"); }
        assertEquals(0, process.exitValue(), Files.readString(log));
        assertFalse(Files.readString(log).contains(secret));
        assertTrue(Files.readString(archive.resolve("Desktop UIA snapshot.json")).contains("[REDACTED]"));
        assertTrue(Files.readString(archive.resolve("Desktop driver stderr.txt")).contains("[REDACTED]"));
        try (var files = Files.walk(archive)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                assertFalse(Files.readString(file).contains(secret), file.toString());
                assertFalse(file.getFileName().toString().contains("screenshot"));
            }
        }
    }
    public static class Worker {
        public static void main(String[] args) {
            var summary = new SummaryGeneratingListener();
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(SensitiveCase.class)).build(), summary);
            summary.getSummary().printFailuresTo(new PrintWriter(System.out, true));
            if (summary.getSummary().getTestsFailedCount() != 1 || SensitiveCase.original == null ||
                !SensitiveCase.original.failure().getMessage().contains(System.getenv("TICKET14_DESKTOP_PASSWORD"))) System.exit(2);
        }
    }
    public static class SensitiveCase {
        static CaseResult original;
        final Path directory = Path.of(System.getProperty("e2e.results.directory"));
        @RegisterExtension E2eExtension extension = E2eExtension.builder().overrides(Map.of("evidence.policy", "always"))
            .listener(new CaseListener() {
                public void attach(EvidenceDescription item) throws Exception {
                    Files.createDirectories(directory);
                    String bytes = Files.readString(item.path());
                    assertFalse(bytes.contains(System.getenv("TICKET14_DESKTOP_PASSWORD")), "producer staging is already safe before the sink");
                    Files.writeString(directory.resolve(item.name() + "." + item.extension()), bytes);
                }
                public void completed(CaseResult result) { original = result; }
            }).build();
        @Test @CaseId("SENSITIVE-DESKTOP") void failure(CaseContext context) {
            var provider = new DesktopSessionProvider(new DesktopEnvironment("Windows 11", "Console"), scope ->
                new DesktopCli(new DesktopProcessConfig(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-XX:ActiveProcessorCount=2", "-cp", System.getProperty("java.class.path"), FakeEvidenceCli.class.getName(), "sensitive"),
                    directory, directory.resolve("native-state"), Duration.ofSeconds(3), 16384, 1024)), directory.resolve("lease.lock"));
            try { Files.createDirectories(directory); } catch (IOException failure) { throw new RuntimeException(failure); }
            provider.preflight(context.scope());
            var desktop = context.session(DesktopSession.class, provider);
            assertEquals(System.getenv("TICKET14_DESKTOP_PASSWORD"), desktop.attach(42).window("Document").locator(DesktopQuery.role("textfield")).value());
            throw new AssertionError("original assertion " + System.getenv("TICKET14_DESKTOP_PASSWORD"));
        }
    }
}
