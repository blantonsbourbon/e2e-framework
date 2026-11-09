package dev.e2e.desktop;

import dev.e2e.core.budget.BudgetExceededException;
import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.DriverProtocolError;
import dev.e2e.core.error.E2eError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.desktop.json.Json;
import dev.e2e.desktop.process.CliProcessRunner;
import dev.e2e.desktop.process.ProcessResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Process-layer client for the agent-desktop CLI.
 *
 * <p>Invokes the native executable through {@link ProcessBuilder} argument
 * lists only — no shell, no JNI/JNA, no bridge service. Every call is bounded
 * by {@code min(parent budget remaining, configured call timeout)}, drains
 * stdout/stderr concurrently under hard caps, kills the owned process tree on
 * timeout, and validates exit status AND the JSON envelope (success flag,
 * protocol version, result presence) — never the exit code alone.
 *
 * <p>Failure mapping: missing/unusable binary or state dir →
 * {@link EnvironmentError}; invalid configuration → {@link ConfigError};
 * malformed JSON, empty output, unsupported protocol version, inconsistent
 * exit/envelope state → {@link DriverProtocolError}; non-zero exits with a
 * valid {@code ok:false} envelope, call timeouts and output overflow →
 * {@link DriverOperationError}.
 */
public final class AgentDesktopClient implements AutoCloseable {

    private static final int STDERR_TAIL_CHARS = 500;

    /**
     * Commands that synthesize raw keyboard/mouse input rather than using
     * semantic UIA patterns. They are rejected before any process is spawned
     * unless {@link AgentDesktopConfig#foregroundInput()} is enabled (which
     * {@code desktop.foreground-input} maps to, together with the
     * {@code --headed} prefix). Semantic operations — {@code click} via the
     * UIA invoke pattern, {@code set-value}, {@code check}, window ops — are
     * never gated.
     */
    private static final Set<String> FOREGROUND_COMMANDS = Set.of(
            "type", "double-click", "triple-click", "right-click",
            "press", "key", "key-down", "key-up", "mouse-click", "mouse-move");

    private final AgentDesktopConfig config;
    private final CliProcessRunner runner;
    private final DesktopDiagnostics diagnostics = new DesktopDiagnostics();
    private volatile boolean closed;

    public AgentDesktopClient(AgentDesktopConfig config) {
        if (config == null) {
            throw new ConfigError("AgentDesktopConfig must not be null",
                    null, Map.of("key", "desktop.config"));
        }
        this.config = config;
        verifyEnvironment(config);
        this.runner = new CliProcessRunner();
    }

    /** Builds a client from the core {@link E2eConfig} snapshot. */
    public static AgentDesktopClient fromE2eConfig(E2eConfig e2eConfig) {
        return new AgentDesktopClient(AgentDesktopConfig.fromE2eConfig(e2eConfig));
    }

    /**
     * Runs one CLI invocation: {@code prefixArguments + arguments}, where
     * {@code arguments.get(0)} is the command name. Bounded by the configured
     * per-call timeout.
     */
    public CommandResult execute(List<String> arguments) {
        return execute(arguments, null);
    }

    /** Convenience varargs form of {@link #execute(List)}. */
    public CommandResult execute(String... arguments) {
        return execute(List.of(arguments));
    }

    /**
     * Runs one CLI invocation bounded by
     * {@code min(parentBudget remaining, configured call timeout)} — a nested
     * call can never extend the enclosing budget.
     */
    public CommandResult execute(List<String> arguments, TimeoutBudget parentBudget) {
        ensureOpen();
        try {
            return executeInternal(arguments, parentBudget);
        } catch (RuntimeException | Error e) {
            // Every attempted call lands in the diagnostics journal — success
            // is recorded inside executeInternal; failures (protocol,
            // operation, environment, budget, foreground gate) are recorded
            // here so the failure-evidence hook sees the full action summary.
            diagnostics.recordAction(commandNameOf(arguments), arguments,
                    false, errorCodeOf(e));
            throw e;
        }
    }

    private CommandResult executeInternal(List<String> arguments,
                                          TimeoutBudget parentBudget) {
        if (arguments == null || arguments.isEmpty()) {
            throw new IllegalArgumentException("arguments must contain a command");
        }
        for (String arg : arguments) {
            if (arg == null) {
                throw new IllegalArgumentException("arguments must not contain null");
            }
        }
        requireForegroundInput(arguments.get(0));

        TimeoutBudget budget;
        try {
            budget = parentBudget == null
                    ? TimeoutBudget.bounded(config.callTimeout())
                    : parentBudget.child(config.callTimeout());
            budget.checkActive();
        } catch (BudgetExceededException e) {
            throw new DriverOperationError(
                    "agent-desktop call budget exhausted before start",
                    e, "BUDGET_EXHAUSTED", baseContext(arguments.get(0)));
        }
        Duration remaining = budget.remaining();
        if (remaining.isZero() || remaining.isNegative()) {
            throw new DriverOperationError(
                    "agent-desktop call budget exhausted before start",
                    null, "BUDGET_EXHAUSTED", baseContext(arguments.get(0)));
        }

        boolean budgetBound = parentBudget != null
                && parentBudget.remaining().compareTo(config.callTimeout()) <= 0;

        List<String> command = new ArrayList<>(
                config.prefixArguments().size() + arguments.size() + 1);
        command.add(config.executable().toString());
        command.addAll(config.prefixArguments());
        command.addAll(arguments);

        ProcessResult process;
        try {
            process = runner.run(command, config.workingDirectory(), childEnvironment(),
                    remaining, config.maxStdoutBytes(), config.maxStderrBytes());
        } catch (IOException e) {
            throw new EnvironmentError(
                    "failed to start agent-desktop executable: " + config.executable(),
                    e, null, baseContext(arguments.get(0)));
        }

        // Driver stderr is retained (tail-bounded) for failure evidence.
        diagnostics.recordStderr(process.stderr());

        CommandResult result = interpret(arguments.get(0), process, remaining,
                budgetBound);
        diagnostics.recordAction(arguments.get(0), arguments, true, null);
        if ("snapshot".equals(arguments.get(0))) {
            // Keep the latest UIA observation per window for failure
            // evidence — the "last snapshot" the spec requires.
            diagnostics.recordSnapshot(snapshotKey(arguments), result.data());
        }
        return result;
    }

    /** {@code app/windowId} key for a snapshot call's retained observation. */
    private static String snapshotKey(List<String> arguments) {
        String app = null;
        String windowId = null;
        for (int i = 1; i + 1 < arguments.size(); i++) {
            if ("--app".equals(arguments.get(i))) {
                app = arguments.get(i + 1);
            } else if ("--window-id".equals(arguments.get(i))) {
                windowId = arguments.get(i + 1);
            }
        }
        return (app == null ? "?" : app) + "/" + (windowId == null ? "?" : windowId);
    }

    private static String commandNameOf(List<String> arguments) {
        return arguments == null || arguments.isEmpty() || arguments.get(0) == null
                ? "?" : arguments.get(0);
    }

    private static String errorCodeOf(Throwable e) {
        if (e instanceof E2eError e2e && e2e.platformErrorCode() != null) {
            return e2e.platformErrorCode();
        }
        return e.getClass().getSimpleName();
    }

    /**
     * Runs the {@code version} command and validates both version layers
     * independently: the envelope contract version against
     * {@code supportedProtocolVersions} (done for every call) and the binary
     * version inside {@code data.version} against
     * {@code expectedBinaryVersion} when configured.
     */
    public AgentDesktopVersion version() {
        CommandResult result = execute(List.of("version"));
        Map<String, Object> data = result.data();
        String binaryVersion = Json.str(data, "version");
        if (binaryVersion == null || binaryVersion.isBlank()) {
            throw new DriverProtocolError(
                    "version result is missing data.version (binary version)",
                    null, "MISSING_BINARY_VERSION", baseContext("version"));
        }
        String expected = config.expectedBinaryVersion();
        if (expected != null && !expected.equals(binaryVersion)) {
            throw new DriverProtocolError(
                    "agent-desktop binary version " + binaryVersion
                            + " does not match expected " + expected,
                    null, "BINARY_VERSION_MISMATCH",
                    withContext(baseContext("version"),
                            "binaryVersion", binaryVersion,
                            "expectedBinaryVersion", expected));
        }
        return new AgentDesktopVersion(
                result.envelope().version(), binaryVersion,
                Json.str(data, "os"), Json.str(data, "target"));
    }

    /**
     * The session diagnostics journal (action summary, stderr tail, last
     * snapshots). Read by {@link DesktopFailureEvidence}; cheap to call on a
     * closed client.
     */
    public DesktopDiagnostics diagnostics() {
        return diagnostics;
    }

    /** The immutable configuration this client was built with. */
    public AgentDesktopConfig config() {
        return config;
    }

    @Override
    public void close() {
        closed = true;
        runner.close();
    }

    // ---------- validation ----------

    private CommandResult interpret(String commandName, ProcessResult process,
                                    Duration timeout, boolean budgetBound) {
        Map<String, String> ctx = baseContext(commandName);
        ctx.put("exitCode", String.valueOf(process.exitCode()));
        ctx.put("timeoutMs", String.valueOf(timeout.toMillis()));
        if (budgetBound) {
            ctx.put("budgetBound", "true");
        }

        if (process.interrupted()) {
            throw new DriverOperationError(
                    "agent-desktop call interrupted: " + commandName,
                    null, "INTERRUPTED", ctx);
        }
        if (process.timedOut()) {
            Map<String, String> timeoutCtx = withContext(ctx,
                    "stderrTail", stderrTail(process.stderr()));
            throw new DriverOperationError(
                    "agent-desktop call timed out after " + timeout.toMillis()
                            + "ms: " + commandName,
                    null, "CALL_TIMEOUT", timeoutCtx);
        }
        if (process.stdoutOverflowed()) {
            throw new DriverProtocolError(
                    "agent-desktop stdout exceeded " + config.maxStdoutBytes()
                            + " bytes; envelope cannot be trusted",
                    null, "STDOUT_OVERFLOW", ctx);
        }
        if (process.stderrOverflowed()) {
            throw new DriverOperationError(
                    "agent-desktop stderr exceeded " + config.maxStderrBytes()
                            + " bytes",
                    null, "STDERR_OVERFLOW", ctx);
        }

        String stdout = process.stdout() == null ? "" : process.stdout().trim();
        if (stdout.isEmpty()) {
            throw new DriverProtocolError(
                    "agent-desktop produced empty stdout for '" + commandName
                            + "' (exit " + process.exitCode() + ")",
                    null, "EMPTY_OUTPUT", withContext(ctx,
                            "stderrTail", stderrTail(process.stderr())));
        }

        Map<String, Object> envelope;
        try {
            envelope = Json.parseObject(stdout);
        } catch (Json.ParseException e) {
            throw new DriverProtocolError(
                    "agent-desktop output is not a valid JSON envelope: "
                            + e.getMessage(),
                    e, "MALFORMED_JSON", withContext(ctx,
                            "stderrTail", stderrTail(process.stderr())));
        }

        String protocolVersion = Json.str(envelope, "version");
        if (protocolVersion == null) {
            throw new DriverProtocolError(
                    "envelope is missing required 'version' field",
                    null, "MISSING_VERSION", ctx);
        }
        if (!config.supportedProtocolVersions().contains(protocolVersion)) {
            throw new DriverProtocolError(
                    "unsupported agent-desktop protocol version '" + protocolVersion
                            + "' (supported: " + config.supportedProtocolVersions() + ")",
                    null, "UNSUPPORTED_VERSION", withContext(ctx,
                            "protocolVersion", protocolVersion));
        }

        Object okValue = envelope.get("ok");
        if (!(okValue instanceof Boolean ok)) {
            throw new DriverProtocolError(
                    "envelope 'ok' field is missing or not a boolean",
                    null, "INVALID_ENVELOPE", ctx);
        }

        Object commandField = envelope.get("command");
        if (commandField != null && !(commandField instanceof String)) {
            throw new DriverProtocolError(
                    "envelope 'command' field is not a string",
                    null, "INVALID_ENVELOPE", ctx);
        }

        if (ok) {
            if (process.exitCode() != 0) {
                throw inconsistent(commandName, process, ctx,
                        "ok:true envelope with non-zero exit " + process.exitCode());
            }
            Object data = envelope.get("data");
            Map<String, Object> dataMap;
            if (data instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) data;
                dataMap = m;
            } else if (data instanceof List) {
                // Some commands (e.g. list-windows) return a bare JSON array as
                // `data`. Normalize it so CommandResult.data() stays a map.
                @SuppressWarnings("unchecked")
                List<Object> items = (List<Object>) data;
                dataMap = Map.of("items", items);
            } else {
                throw new DriverProtocolError(
                        "successful envelope is missing required 'data' result object",
                        null, "MISSING_RESULT", ctx);
            }
            return new CommandResult(process, new Envelope(
                    protocolVersion, true, (String) commandField, dataMap, null));
        }

        // ok == false
        if (process.exitCode() == 0) {
            throw inconsistent(commandName, process, ctx,
                    "ok:false envelope with exit code 0");
        }
        Map<String, Object> errorObj = Json.obj(envelope, "error");
        String errorCode = Json.str(errorObj == null ? Map.of() : errorObj, "code");
        String errorMessage = Json.str(errorObj == null ? Map.of() : errorObj, "message");
        if (errorCode == null || errorMessage == null) {
            throw new DriverProtocolError(
                    "error envelope is missing required 'error.code'/'error.message'",
                    null, "MISSING_ERROR", ctx);
        }
        CliError cliError = new CliError(errorCode, errorMessage,
                Json.str(errorObj, "suggestion"), Json.obj(errorObj, "disposition"),
                Json.obj(errorObj, "details"), Json.obj(errorObj, "recovery"));
        Map<String, String> opCtx = withContext(ctx,
                "stderrTail", stderrTail(process.stderr()),
                "cliSuggestion", cliError.suggestion() == null ? "" : cliError.suggestion(),
                "cliDelivery", dispositionValue(cliError, "delivery"),
                "cliRetry", dispositionValue(cliError, "retry"),
                "cliDetailsKind", detailsKind(cliError),
                "cliRecoveryStrategy", recoveryStrategy(cliError));
        throw new DriverOperationError(
                "agent-desktop '" + commandName + "' failed ("
                        + errorCode + "): " + errorMessage
                        + (cliError.suggestion() == null ? "" : " — " + cliError.suggestion()),
                errorCode, opCtx);
    }

    private static String dispositionValue(CliError error, String key) {
        Map<String, Object> d = error.disposition();
        Object v = d == null ? null : d.get(key);
        return v instanceof String s ? s : "";
    }

    private static String detailsKind(CliError error) {
        Map<String, Object> d = error.details();
        Object v = d == null ? null : d.get("kind");
        return v instanceof String s ? s : "";
    }

    private static String recoveryStrategy(CliError error) {
        Map<String, Object> r = error.recovery();
        Object v = r == null ? null : r.get("strategy");
        return v instanceof String s ? s : "";
    }

    private DriverProtocolError inconsistent(String command, ProcessResult process,
                                             Map<String, String> ctx, String detail) {
        return new DriverProtocolError(
                "inconsistent agent-desktop state for '" + command + "': " + detail,
                null, "INCONSISTENT_STATE", ctx);
    }

    // ---------- helpers ----------

    private void requireForegroundInput(String command) {
        if (!FOREGROUND_COMMANDS.contains(command) || config.foregroundInput()) {
            return;
        }
        throw new ConfigError(
                "agent-desktop command '" + command + "' requires foreground "
                        + "keyboard/mouse input, which is disabled; set "
                        + "desktop.foreground-input=true (headed mode) to enable it",
                "FOREGROUND_INPUT_DISABLED",
                Map.of("command", command, "key", "desktop.foreground-input"));
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("AgentDesktopClient is closed");
        }
    }

    private static void verifyEnvironment(AgentDesktopConfig config) {
        Path exe = config.executable();
        if (!Files.exists(exe)) {
            throw new EnvironmentError(
                    "agent-desktop executable does not exist: " + exe,
                    null, Map.of("path", exe.toString()));
        }
        if (Files.isDirectory(exe)) {
            throw new EnvironmentError(
                    "agent-desktop executable is a directory: " + exe,
                    null, Map.of("path", exe.toString()));
        }
        // Files.isExecutable is unreliable on Windows (no exec bit); only
        // enforce it where the filesystem distinguishes executability.
        boolean windows = System.getProperty("os.name", "")
                .toLowerCase(java.util.Locale.ROOT).contains("windows");
        if (!windows && !Files.isExecutable(exe)) {
            throw new EnvironmentError(
                    "agent-desktop executable is not executable: " + exe,
                    null, Map.of("path", exe.toString()));
        }
        Path workDir = config.workingDirectory();
        if (workDir != null && !Files.isDirectory(workDir)) {
            throw new EnvironmentError(
                    "agent-desktop working directory does not exist: " + workDir,
                    null, Map.of("path", workDir.toString()));
        }
        Path stateDir = config.stateDirectory();
        if (stateDir != null) {
            try {
                Files.createDirectories(stateDir);
            } catch (IOException e) {
                throw new EnvironmentError(
                        "cannot create agent-desktop state directory: " + stateDir,
                        e, null, Map.of("path", stateDir.toString()));
            }
        }
    }

    private Map<String, String> childEnvironment() {
        if (config.stateDirectory() == null && config.environment().isEmpty()) {
            return Map.of();
        }
        Map<String, String> env = new LinkedHashMap<>(config.environment());
        if (config.stateDirectory() != null) {
            env.put("AGENT_DESKTOP_HOME",
                    config.stateDirectory().toAbsolutePath().toString());
        }
        return env;
    }

    private static Map<String, String> baseContext(String command) {
        Map<String, String> ctx = new LinkedHashMap<>();
        ctx.put("command", command);
        return ctx;
    }

    private static Map<String, String> withContext(Map<String, String> base,
                                                   String... kv) {
        Map<String, String> ctx = new LinkedHashMap<>(base);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            ctx.put(kv[i], kv[i + 1] == null ? "" : kv[i + 1]);
        }
        return ctx;
    }

    private static String stderrTail(String stderr) {
        if (stderr == null || stderr.isEmpty()) {
            return "";
        }
        return stderr.length() <= STDERR_TAIL_CHARS
                ? stderr : stderr.substring(stderr.length() - STDERR_TAIL_CHARS);
    }
}
