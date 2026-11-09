package dev.e2e.desktop;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.junit.DesktopSupport;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Real preflight probe for explicitly-required Desktop cases, installed into
 * the JUnit seam via {@code META-INF/services} (see
 * {@code desktop/src/main/resources/META-INF/services/dev.e2e.junit.DesktopSupport$Probe}).
 * Fails fast — before any case body — with actionable errors when:
 *
 * <ul>
 *   <li>{@code drivers.agent-desktop.path} is missing/blank
 *       ({@link dev.e2e.core.error.ConfigError});</li>
 *   <li>the binary does not exist, is a directory, or is not executable
 *       ({@link EnvironmentError});</li>
 *   <li>the working/state directories are unusable
 *       ({@link EnvironmentError});</li>
 *   <li>the envelope protocol version or pinned binary version is
 *       incompatible ({@link dev.e2e.core.error.DriverProtocolError});</li>
 *   <li>no interactive desktop session is detectable
 *       ({@link EnvironmentError}).</li>
 * </ul>
 *
 * <p>The {@code version} handshake is memoized per distinct driver
 * configuration so repeated desktop cases do not respawn the CLI; the memo
 * only caches <em>successes</em> — a fixed environment recovers on the next
 * case.
 *
 * <p><b>Interactive-desktop detection</b> is best-effort by design: on Windows
 * it rejects Session 0 / service sessions ({@code SESSIONNAME=Services} or
 * undetectable). agent-desktop desktop automation targets Windows only, so
 * selecting Desktop cases on any other OS <b>always fails</b> (acceptance
 * A13) — a {@code DISPLAY} variable or a stray environment hint does not
 * make Linux/macOS a supported desktop target.
 *
 * <p>The single exception is the framework's own contract-test scope: the
 * {@code FakeAgentDesktop} Java double lets the test-suite exercise the real
 * stack on headless Linux CI. It is enabled <em>only</em> by the JVM system
 * property {@code -De2e.desktop.contract-test=true} (deliberately not an
 * environment variable — env vars are the production config channel). This
 * flag must never be set for real desktop runs; it declares that the
 * configured {@code drivers.agent-desktop.path} points at a test double.
 * {@code -De2e.desktop.assume-interactive=true} /
 * {@code E2E_DESKTOP_ASSUME_INTERACTIVE=true} additionally bypasses the
 * Windows session check for nodes where the session type cannot be
 * enumerated. Locked-screen and UAC-secure-desktop states cannot be
 * detected portably and surface later as driver errors with diagnostics,
 * per spec.
 */
public final class DesktopPreflight implements DesktopSupport.Probe {

    /** System property / env var escape hatch for declared interactive sessions. */
    public static final String ASSUME_INTERACTIVE_PROPERTY =
            "e2e.desktop.assume-interactive";
    public static final String ASSUME_INTERACTIVE_ENV = "E2E_DESKTOP_ASSUME_INTERACTIVE";

    /**
     * JVM-system-property-only marker for the framework's contract-test
     * scope (the {@code FakeAgentDesktop} double on non-Windows hosts).
     * Intentionally has no environment-variable form.
     */
    public static final String CONTRACT_TEST_PROPERTY =
            "e2e.desktop.contract-test";

    private static final ConcurrentHashMap<String, AgentDesktopVersion> VERSIONS =
            new ConcurrentHashMap<>();

    /** Shared instance used by the service registration. */
    public static final DesktopPreflight INSTANCE = new DesktopPreflight();

    public DesktopPreflight() {
    }

    /** {@link DesktopSupport.Probe} entry point (JUnit seam). */
    @Override
    public void check(E2eConfig config) {
        check(AgentDesktopConfig.fromE2eConfig(config));
    }

    /**
     * Runs every preflight stage against an already-mapped driver config.
     * Throws typed framework errors; returns normally when the environment
     * can plausibly serve desktop cases.
     */
    public void check(AgentDesktopConfig config) {
        // 1. Binary presence/executability + state/workdir usability.
        //    The client constructor performs verifyEnvironment and is
        //    closed immediately — no session is created here.
        try (AgentDesktopClient client = new AgentDesktopClient(config)) {
            // 2. Protocol + binary version handshake (memoized on success).
            verifiedVersion(client, config);
        }
        // 3. Interactive desktop suitability, where detectable.
        checkInteractiveDesktop(System.getProperty("os.name", ""),
                System.getenv(), assumeInteractive(), contractTestMode());
    }

    private static AgentDesktopVersion verifiedVersion(AgentDesktopClient client,
                                                       AgentDesktopConfig config) {
        String key = config.executable() + "|" + config.stateDirectory()
                + "|" + config.prefixArguments() + "|"
                + config.supportedProtocolVersions() + "|"
                + config.expectedBinaryVersion();
        AgentDesktopVersion cached = VERSIONS.get(key);
        if (cached != null) {
            return cached;
        }
        AgentDesktopVersion version = client.version();
        VERSIONS.put(key, version);
        return version;
    }

    /**
     * Interactive-session suitability check, factored for direct testing.
     * Package-visible entry used by {@link #check}.
     *
     * @param assumeInteractive  caller declared an interactive session
     *                           (bypasses the Windows session-type check)
     * @param contractTest       caller is the framework's contract-test
     *                           scope running a driver double on a
     *                           non-Windows host — the ONLY way a
     *                           non-Windows desktop selection may pass
     */
    static void checkInteractiveDesktop(String osName, Map<String, String> env,
                                        boolean assumeInteractive,
                                        boolean contractTest) {
        String os = osName == null ? "" : osName.toLowerCase(java.util.Locale.ROOT);
        if (!os.contains("win")) {
            // agent-desktop targets Windows interactive desktops only
            // (A13): Linux/macOS selections fail in production. The single
            // escape is the contract-test scope — a JVM system property, not
            // an env var, so production configuration cannot enable it.
            if (!contractTest) {
                throw new EnvironmentError(
                        "Desktop cases require a supported Windows interactive "
                                + "desktop; agent-desktop does not support os.name='"
                                + osName + "'. (DISPLAY/WAYLAND_DISPLAY do not "
                                + "change this — only the framework's own "
                                + "contract-test scope, enabled with -D"
                                + CONTRACT_TEST_PROPERTY + "=true, may run the "
                                + "driver double on non-Windows hosts.)",
                        "NO_INTERACTIVE_DESKTOP",
                        Map.of("os.name", osName == null ? "" : osName));
            }
            return;
        }
        if (assumeInteractive) {
            return;
        }
        // Windows: SESSIONNAME identifies the session. "Console"/"RDP-Tcp#n"
        // are interactive; "Services" is Session 0 where UI automation
        // cannot reach the user desktop.
        String session = env == null ? null : env.get("SESSIONNAME");
        if (session == null || session.isBlank()
                || session.trim().equalsIgnoreCase("Services")) {
            throw new EnvironmentError(
                    "no interactive Windows desktop session detected "
                            + "(SESSIONNAME='" + session + "'); desktop cases "
                            + "require a logged-on, unlocked interactive "
                            + "session — Session 0 services cannot automate "
                            + "the user desktop",
                    "NO_INTERACTIVE_DESKTOP",
                    Map.of("os.name", osName == null ? "" : osName,
                            "SESSIONNAME", session == null ? "" : session));
        }
    }

    private static boolean assumeInteractive() {
        if (Boolean.getBoolean(ASSUME_INTERACTIVE_PROPERTY)) {
            return true;
        }
        String env = System.getenv(ASSUME_INTERACTIVE_ENV);
        return env != null && env.equalsIgnoreCase("true");
    }

    /** Contract-test scope marker: JVM system property only, never env. */
    private static boolean contractTestMode() {
        return Boolean.getBoolean(CONTRACT_TEST_PROPERTY);
    }
}
