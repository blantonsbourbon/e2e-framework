package dev.e2e.desktop;

import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.DriverProtocolError;
import dev.e2e.core.error.EnvironmentError;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ticket #10 session-level guarantees exercised through the REAL process
 * layer ({@link AgentDesktopClient} → {@link ProcessBuilder} →
 * {@link FakeAgentDesktop} UI mode): owned-vs-attached cleanup, the
 * foreground-input gate, session preflight, and {@link DesktopSession}
 * lock lifecycle.
 */
class DesktopSessionTest {

    @TempDir
    Path tempDir;

    private static final String ASSUME = "e2e.desktop.assume-interactive";

    @BeforeAll
    static void assumeInteractive() {
        // Headless Linux CI has no DISPLAY; declare the session interactive
        // so preflight exercises the fake driver rather than the OS gate.
        System.setProperty(ASSUME, "true");
    }

    @AfterAll
    static void restoreInteractive() {
        System.clearProperty(ASSUME);
    }

    private static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin", "java");
    }

    private static String testClasspath() {
        return System.getProperty("java.class.path");
    }

    private Path stateDir() {
        return tempDir.resolve("state");
    }

    private Path lockDir() {
        return tempDir.resolve("locks");
    }

    private AgentDesktopConfig uiConfig(boolean foregroundInput) {
        return AgentDesktopConfig.of(javaBinary(), Duration.ofSeconds(15))
                .withPrefixArguments(List.of(
                        "-cp", testClasspath(),
                        "dev.e2e.desktop.FakeAgentDesktop"))
                .withStateDirectory(stateDir())
                .withEnvironment(Map.of("FAKE_AGENT_DESKTOP_UI", "1"))
                .withSessionLockDir(lockDir())
                .withSessionLockTimeout(Duration.ofSeconds(10))
                .withForegroundInput(foregroundInput)
                .withMaxStdoutBytes(256 * 1024)
                .withMaxStderrBytes(64 * 1024);
    }

    private void writeFixture(String app, String json) throws IOException {
        Path dir = stateDir().resolve("fixtures");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(app + ".json"), json);
    }

    private static final String CALC = """
            {"app":{"name":"fakecalc"},"windows":[{
              "id":"w1","title":"Calculator",
              "tree":{"role":"window","name":"Calculator","children":[
                {"role":"button","name":"OK","actions":["Click"]},
                {"role":"textfield","name":"Search","value":"",
                 "actions":["SetValue","Type","Clear","Focus"]},
                {"role":"statictext","name":"Result","value":"0"}
              ]}}]}
            """;

    // ================================================================ ownership

    @Test
    void sessionCloseKillsOwnedAppButAttachedAppSurvives() throws IOException {
        writeFixture("fakecalc", CALC);
        writeFixture("usercalc", CALC.replace("fakecalc", "usercalc"));
        AgentDesktopConfig config = uiConfig(false);

        // A user-provided app launched OUTSIDE the session stays running.
        AgentDesktopClient raw = new AgentDesktopClient(config);
        DesktopApp userApp = DesktopApp.launch(raw, LaunchSpec.of("usercalc"));
        assertTrue(userApp.owned()); // owned by ITS scope, not by our session

        DesktopSession session = DesktopSession.open(config);
        try {
            DesktopApp attached = session.attachApp("usercalc");
            assertFalse(attached.owned(), "attach must not claim ownership");
            DesktopApp owned = session.launchApp(LaunchSpec.of("fakecalc"));
            assertTrue(owned.owned());
        } finally {
            session.close();
        }

        // After session cleanup: attached app still listed, owned app gone.
        assertNotNull(DesktopApp.attach(raw, "usercalc"));
        assertThrows(EnvironmentError.class,
                () -> DesktopApp.attach(raw, "fakecalc"));

        // Fixture cleanup: close the user app through its own scope.
        userApp.close();
        raw.close();
    }

    @Test
    void sessionHoldsLockForWholeLifetime() throws IOException {
        writeFixture("fakecalc", CALC);
        AgentDesktopConfig config = uiConfig(false);

        DesktopSession session = DesktopSession.open(config);
        try {
            // Same thread → nested acquire succeeds (session reentrancy).
            DesktopSessionLock nested = DesktopSessionLock.acquire(
                    config.sessionLockTimeout(), config.sessionLockDir());
            assertTrue(nested.shared());
            nested.close();
        } finally {
            session.close();
        }
        // After close the lock is free again.
        DesktopSessionLock after = DesktopSessionLock.acquire(
                config.sessionLockTimeout(), config.sessionLockDir());
        after.close();
    }

    // ================================================================ foreground gating

    @Test
    void foregroundCommandsFailFastUnlessEnabled() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = new AgentDesktopClient(uiConfig(false));
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
            DesktopWindow w = app.primaryWindow();
            Locator search = w.byRoleAndName("textfield", "Search");
            ConfigError error = assertThrows(ConfigError.class,
                    () -> search.typeText("hello"));
            assertEquals("FOREGROUND_INPUT_DISABLED", error.platformErrorCode());
            // Semantic ops are NOT gated.
            assertDoesNotThrow(() -> search.setText("semantic"));
        }
    }

    @Test
    void foregroundCommandsPassWhenEnabledAndHeADEDReachesCli() throws IOException {
        writeFixture("fakecalc", CALC);
        AgentDesktopConfig config = uiConfig(true);
        assertTrue(config.prefixArguments().contains("--headed"));
        try (AgentDesktopClient client = new AgentDesktopClient(config);
             DesktopApp app = DesktopApp.launch(client, LaunchSpec.of("fakecalc"))) {
            DesktopWindow w = app.primaryWindow();
            Locator search = w.byRoleAndName("textfield", "Search");
            // The gate opens; the fake records headed mode in `version`.
            Object headed = client.execute(List.of("version")).data().get("headed");
            assertEquals(Boolean.TRUE, headed);
            assertDoesNotThrow(() -> search.typeText("hello"));
        }
    }

    @Test
    void headedFlagIsAbsentByDefault() throws IOException {
        writeFixture("fakecalc", CALC);
        try (AgentDesktopClient client = new AgentDesktopClient(uiConfig(false))) {
            Object headed = client.execute(List.of("version")).data().get("headed");
            assertEquals(Boolean.FALSE, headed);
        }
    }

    // ================================================================ preflight

    @Test
    void preflightFailsOnMissingBinary() {
        AgentDesktopConfig config = AgentDesktopConfig
                .of(tempDir.resolve("does-not-exist"), Duration.ofSeconds(5))
                .withSessionLockDir(lockDir());
        EnvironmentError error = assertThrows(EnvironmentError.class,
                () -> DesktopPreflight.INSTANCE.check(config));
        assertTrue(error.getMessage().contains("does-not-exist"));
    }

    @Test
    void preflightFailsOnNonExecutableBinary() throws IOException {
        Path fake = tempDir.resolve("not-executable");
        Files.writeString(fake, "#!/bin/sh\nexit 0\n");
        fake.toFile().setExecutable(false);
        AgentDesktopConfig config = AgentDesktopConfig
                .of(fake, Duration.ofSeconds(5))
                .withSessionLockDir(lockDir());
        EnvironmentError error = assertThrows(EnvironmentError.class,
                () -> DesktopPreflight.INSTANCE.check(config));
        assertTrue(error.getMessage().contains("not executable"));
    }

    @Test
    void preflightFailsOnUncreatableStateDir() throws IOException {
        Path blocker = tempDir.resolve("blocker");
        Files.writeString(blocker, "a file, not a dir");
        AgentDesktopConfig config = AgentDesktopConfig
                .of(javaBinary(), Duration.ofSeconds(5))
                .withStateDirectory(blocker.resolve("state"))
                .withSessionLockDir(lockDir());
        // The env check fires before any CLI call — state dir is unusable.
        EnvironmentError error = assertThrows(EnvironmentError.class,
                () -> DesktopPreflight.INSTANCE.check(config));
        assertTrue(error.getMessage().contains("state directory"));
    }

    @Test
    void preflightFailsOnIncompatibleProtocol() {
        AgentDesktopConfig config = uiConfig(false)
                .withSupportedProtocolVersions(Set.of("9.9"));
        DriverProtocolError error = assertThrows(DriverProtocolError.class,
                () -> DesktopPreflight.INSTANCE.check(config));
        assertEquals("UNSUPPORTED_VERSION", error.platformErrorCode());
    }

    @Test
    void preflightFailsOnBinaryVersionMismatch() {
        AgentDesktopConfig config = uiConfig(false)
                .withExpectedBinaryVersion("9.9.9");
        DriverProtocolError error = assertThrows(DriverProtocolError.class,
                () -> DesktopPreflight.INSTANCE.check(config));
        assertEquals("BINARY_VERSION_MISMATCH", error.platformErrorCode());
    }

    @Test
    void preflightPassesForFakeDriver() {
        assertDoesNotThrow(() -> DesktopPreflight.INSTANCE.check(uiConfig(false)));
    }

    @Test
    void interactiveDesktopGateIsExplicit() {
        // Windows Session 0 / undetectable → fail.
        assertThrows(EnvironmentError.class, () ->
                DesktopPreflight.checkInteractiveDesktop(
                        "Microsoft Windows 11", Map.of("SESSIONNAME", "Services"), false));
        assertThrows(EnvironmentError.class, () ->
                DesktopPreflight.checkInteractiveDesktop(
                        "Microsoft Windows 11", Map.of(), false));
        // Interactive Windows session → pass.
        assertDoesNotThrow(() -> DesktopPreflight.checkInteractiveDesktop(
                "Microsoft Windows 11", Map.of("SESSIONNAME", "Console"), false));
        // Non-Windows without display → fail; with display → pass.
        assertThrows(EnvironmentError.class, () ->
                DesktopPreflight.checkInteractiveDesktop("Linux", Map.of(), false));
        assertDoesNotThrow(() -> DesktopPreflight.checkInteractiveDesktop(
                "Linux", Map.of("DISPLAY", ":0"), false));
        // Explicit assume-interactive declaration always passes.
        assertDoesNotThrow(() -> DesktopPreflight.checkInteractiveDesktop(
                "Linux", Map.of(), true));
    }
}
