package dev.e2e.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test harness that points the REAL desktop stack
 * ({@code E2eExtension} → {@code DesktopSupport} probe →
 * {@code DesktopSessionLock} → {@code DesktopSession} →
 * {@link AgentDesktopClient} → {@code ProcessBuilder}) at the Java fake
 * {@link FakeAgentDesktop} UI double, so {@code @E2eCase(requires = DESKTOP)}
 * fixture cases exercise the full framework path on Linux.
 *
 * <p>Mechanism: a tiny executable wrapper script stands in for the
 * {@code agent-desktop} binary. It exports {@code FAKE_AGENT_DESKTOP_UI=1}
 * and execs {@code java -cp <test-classpath> dev.e2e.desktop.FakeAgentDesktop}.
 * The canonical fixture UIA trees (mirroring the real Windows fixture app,
 * see {@code fixtures/e2e-desktop-fixture}) are seeded into the fake's state
 * directory, and the standard config keys are bound through JVM system
 * properties — exactly the layer a consumer's {@code e2e.properties} would
 * use.
 *
 * <p>Install/uninstall are JVM-global (system properties); call
 * {@link #install()} once before running desktop fixture cases and
 * {@link #uninstall()} afterwards. On Windows the fake is not used: the
 * harness is a no-op and cases fall back to whatever real
 * {@code drivers.agent-desktop.path} the node provides (real-desktop
 * verification is deferred — see ticket #11).
 */
public final class FakeDesktopEnvironment {

    /** App path string used by fixture cases; fixtureKey → eedesktopfixture. */
    public static final String FIXTURE_APP = "E2eDesktopFixture.exe";

    /** Second fixture app with an intentionally incomplete observation. */
    public static final String PARTIAL_APP = "PartialFixture.exe";

    /** System property overriding the fixture app path (real Windows runs). */
    public static final String APP_PATH_PROPERTY = "e2e.fixture.app-path";

    private static final String[] SEEDED_FIXTURES = {
            "e2edesktopfixture.json", "partialfixture.json"};

    private static final String[] MANAGED_PROPERTIES = {
            "drivers.agent-desktop.path",
            "drivers.agent-desktop.state-dir",
            "desktop.session-lock.dir",
            "e2e.desktop.assume-interactive",
            "e2e.desktop.contract-test",
            "e2e.fixture.app-path"};

    private static Path root;
    private static Path lockDir;
    private static Path wrapper;
    private static Map<String, String> previous;

    private FakeDesktopEnvironment() {
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "")
                .toLowerCase(java.util.Locale.ROOT).contains("windows");
    }

    /** Fake state root ({@code AGENT_DESKTOP_HOME} for every CLI call). */
    public static Path stateRoot() {
        return root;
    }

    /** Directory holding the cross-process desktop session lock file. */
    public static Path sessionLockDir() {
        return lockDir;
    }

    /** The app path fixture cases launch (fake name or real exe override). */
    public static String fixtureAppPath() {
        String override = System.getProperty(APP_PATH_PROPERTY);
        return override == null || override.isBlank() ? FIXTURE_APP : override;
    }

    /**
     * Installs the fake driver environment: writes the wrapper executable,
     * seeds fixture UIA trees, binds config system properties. Idempotent.
     * No-op on Windows (real-desktop verification path).
     */
    public static synchronized void install() {
        if (root != null) {
            return;
        }
        if (isWindows()) {
            return; // real agent-desktop node: use configured driver path
        }
        try {
            root = Files.createDirectories(Path.of("build", "fake-desktop",
                    "state-" + System.nanoTime()).toAbsolutePath());
            lockDir = Files.createDirectories(root.resolve("locks"));
            seedFixtures();
            wrapper = writeWrapper();

            previous = new HashMap<>();
            for (String key : MANAGED_PROPERTIES) {
                previous.put(key, System.getProperty(key));
            }
            System.setProperty("drivers.agent-desktop.path",
                    wrapper.toAbsolutePath().toString());
            System.setProperty("drivers.agent-desktop.state-dir",
                    root.toAbsolutePath().toString());
            System.setProperty("desktop.session-lock.dir",
                    lockDir.toAbsolutePath().toString());
            // Headless Linux CI has no interactive Windows desktop; the
            // contract-test scope marker (JVM system property only) lets
            // DesktopPreflight exercise the fake driver — production Linux
            // desktop selection still fails (A13).
            System.setProperty("e2e.desktop.assume-interactive", "true");
            System.setProperty("e2e.desktop.contract-test", "true");
            System.setProperty(APP_PATH_PROPERTY, FIXTURE_APP);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot install fake desktop env", e);
        }
    }

    /** Restores system properties; leaves state files for post-mortem. */
    public static synchronized void uninstall() {
        if (previous == null) {
            return;
        }
        for (String key : MANAGED_PROPERTIES) {
            String old = previous.get(key);
            if (old == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, old);
            }
        }
        previous = null;
        root = null;
        lockDir = null;
        wrapper = null;
    }

    /**
     * An {@link AgentDesktopConfig} for ad-hoc (non-session) clients in test
     * code — e.g. launching a user-owned app the session must only attach
     * to. Mirrors what {@code AgentDesktopConfig.fromE2eConfig} produces
     * for the installed environment.
     */
    public static AgentDesktopConfig clientConfig() {
        if (isWindows() || wrapper == null) {
            throw new IllegalStateException(
                    "fake desktop environment is not installed");
        }
        return AgentDesktopConfig.of(javaBinary(), Duration.ofSeconds(15))
                .withPrefixArguments(List.of(
                        "-cp", System.getProperty("java.class.path"),
                        "dev.e2e.desktop.FakeAgentDesktop"))
                .withStateDirectory(root)
                .withEnvironment(Map.of("FAKE_AGENT_DESKTOP_UI", "1"))
                .withMaxStdoutBytes(256 * 1024)
                .withMaxStderrBytes(64 * 1024);
    }

    /** Writes {@code script.json} delayedOps into the fake state dir. */
    public static void writeScript(String json) throws IOException {
        Files.createDirectories(root);
        Files.writeString(root.resolve("script.json"), json);
    }

    // ---------- internals ----------

    private static void seedFixtures() throws IOException {
        Path fixtures = root.resolve("fixtures");
        Files.createDirectories(fixtures);
        for (String name : SEEDED_FIXTURES) {
            String resource = "/fake-desktop/" + name;
            try (InputStream in = FakeDesktopEnvironment.class
                    .getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IOException("missing test resource " + resource);
                }
                Files.copy(in, fixtures.resolve(name),
                        StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static Path writeWrapper() throws IOException {
        Path dir = Files.createDirectories(root.resolve("bin"));
        Path script = dir.resolve("fake-agent-desktop");
        String java = javaBinary().toAbsolutePath().toString();
        String cp = System.getProperty("java.class.path");
        String body = "#!/bin/sh\n"
                + "export FAKE_AGENT_DESKTOP_UI=1\n"
                + "exec \"" + java + "\" -cp \"" + cp + "\""
                + " dev.e2e.desktop.FakeAgentDesktop \"$@\"\n";
        Files.writeString(script, body);
        script.toFile().setExecutable(true, false);
        return script;
    }

    private static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin", "java");
    }
}
