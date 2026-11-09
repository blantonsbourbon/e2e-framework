package dev.e2e.allure;

import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.config.ConfigResolver;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.junit.CaseResults;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.FileSystemResultsWriter;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bootstrap and shared state for the Allure integration.
 *
 * <h2>Result directories</h2>
 * Every run writes into an isolated shard directory
 * {@code <results.allure-directory>/<run-uuid>/}. The run UUID is generated
 * once per JVM, so parallel shards (separate JVMs / Gradle test workers) never
 * share result or attachment file names. The directory is published to the
 * official adapter through the {@code allure.results.directory} system
 * property before the Allure lifecycle is first created — the same mechanism
 * the upstream adapter uses — so result JSONs, attachment payloads and
 * containers all land under the shard directory.
 *
 * <h2>Wiring</h2>
 * {@link #install()} is idempotent and invoked automatically by
 * {@link E2eAllureTestExecutionListener} (service-loaded before the first
 * test executes) and lazily by {@link AllureE2eExtension}. It resolves the
 * run-level {@link E2eConfig} (standard sources; per-case overrides cannot
 * retarget the shard directory — see package docs), points
 * {@code allure.results.directory} at the shard directory when the user has
 * not set it explicitly, and registers {@link AllureCaseReporter} on
 * {@link CaseResults} exactly once.
 *
 * <p>Allure runtime calls are deliberately defensive: reporting must never
 * mask the primary test outcome, so every bridge method swallows its own
 * failures.
 */
public final class E2eAllure {

    /** Allure system property read by the official adapter's default writer. */
    public static final String RESULTS_DIRECTORY_PROPERTY = "allure.results.directory";

    /** UUID identifying this JVM's execution shard; distinguishes result files across runs. */
    public static final String RUN_ID = UUID.randomUUID().toString();

    private static final AtomicBoolean INSTALLING = new AtomicBoolean();
    private static final AllureCaseReporter REPORTER = new AllureCaseReporter();
    private static volatile boolean reporterRegistered;
    /** Whether a results-writing lifecycle has been bound explicitly. */
    private static volatile boolean lifecycleBound;

    private E2eAllure() {
    }

    /**
     * The shard directory for a resolved config:
     * {@code <allureResultsDirectory>/<run-uuid>}.
     */
    public static Path shardDirectory(E2eConfig config) {
        return Paths.get(config.allureResultsDirectory()).resolve(RUN_ID);
    }

    private static volatile E2eConfig runConfig;

    /**
     * Resolves the run-level configuration once (standard sources; per-case
     * overrides cannot retarget the shard directory — see package docs).
     * Falls back to framework defaults when the environment config cannot be
     * resolved — reporting setup must never break test execution.
     */
    public static E2eConfig runConfig() {
        E2eConfig cached = runConfig;
        if (cached == null) {
            synchronized (E2eAllure.class) {
                cached = runConfig;
                if (cached == null) {
                    try {
                        cached = ConfigResolver.standard().resolve(CaseOverrides.empty());
                    } catch (RuntimeException | Error e) {
                        cached = E2eConfig.defaults();
                    }
                    runConfig = cached;
                }
            }
        }
        return cached;
    }

    /**
     * Installs the integration: points the official adapter at the shard
     * directory (unless {@code allure.results.directory} was set explicitly)
     * and registers the case reporter. Idempotent; safe to call from any
     * thread at any time before or during a run.
     */
    public static void install() {
        if (!INSTALLING.compareAndSet(false, true)) {
            return;
        }
        try {
            String explicit = System.getProperty(RESULTS_DIRECTORY_PROPERTY);
            if (explicit == null) {
                System.setProperty(RESULTS_DIRECTORY_PROPERTY,
                        shardDirectory(runConfig()).toString());
            }
            // Install the lifecycle ourselves so every serialized result and
            // attachment passes through SecretMaskingResultsWriter — secrets
            // are masked at the last point before they reach disk (A16).
            // The directory is the shard dir we just published, or the
            // explicitly configured allure.results.directory. An
            // already-bound lifecycle (useResultsDirectory / a previous
            // install) is never replaced.
            if (!lifecycleBound) {
                Path resultsDir = explicit != null
                        ? Paths.get(explicit)
                        : shardDirectory(runConfig());
                Allure.setLifecycle(new AllureLifecycle(
                        new SecretMaskingResultsWriter(
                                new FileSystemResultsWriter(resultsDir, false, true))));
                lifecycleBound = true;
            }
        } finally {
            INSTALLING.set(false);
        }
        registerReporter();
    }

    private static void registerReporter() {
        if (!reporterRegistered) {
            synchronized (E2eAllure.class) {
                if (!reporterRegistered) {
                    CaseResults.addListener(REPORTER);
                    reporterRegistered = true;
                }
            }
        }
    }

    /**
     * Identity of the machine that produced this shard's results, recorded as
     * the {@code e2e.node} label on every case so merged multi-node reports
     * keep per-node source attribution (A14). Resolution order:
     * {@code e2e.node.name} system property → {@code E2E_NODE_NAME} /
     * {@code CI_NODE_NAME} / {@code NODE_NAME} env vars → OS hostname →
     * {@code "unknown"}.
     */
    public static String nodeName() {
        String configured = System.getProperty("e2e.node.name");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("E2E_NODE_NAME");
        }
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("CI_NODE_NAME");
        }
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("NODE_NAME");
        }
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            host = System.getenv("COMPUTERNAME");
        }
        if (host != null && !host.isBlank()) {
            return host.trim();
        }
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * Test/embedding hook: binds the shared {@link AllureLifecycle} to a
     * {@link FileSystemResultsWriter} rooted at {@code directory}, so a single
     * launcher session writes into an isolated directory. Must be called
     * <em>before</em> the JUnit {@code Launcher} creates its listeners (the
     * official adapter captures the lifecycle at construction time).
     */
    public static void useResultsDirectory(Path directory) {
        Allure.setLifecycle(new AllureLifecycle(
                new SecretMaskingResultsWriter(
                        new FileSystemResultsWriter(directory, false, true))));
        lifecycleBound = true;
    }

    /** Test hook: restores default lifecycle wiring and reporter registration. */
    public static void resetForTesting() {
        Allure.setLifecycle(null);
        synchronized (E2eAllure.class) {
            if (reporterRegistered) {
                CaseResults.removeListener(REPORTER);
                reporterRegistered = false;
            }
        }
        INSTALLING.set(false);
        runConfig = null;
        lifecycleBound = false;
    }
}
