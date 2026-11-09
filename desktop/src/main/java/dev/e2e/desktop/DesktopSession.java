package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.util.*;
import java.nio.file.Path;

/** Typed, case-bound desktop operations above the native process boundary. */
public final class DesktopSession {
    private final CaseScope scope;
    private final DesktopDiagnostics diagnostics;
    public DesktopSession(CaseScope scope, DesktopCli cli) {
        this.scope = Objects.requireNonNull(scope);
        diagnostics = DesktopDiagnostics.install(scope);
        diagnostics.driver(Objects.requireNonNull(cli));
    }
    /** Opens using the selected platform preflight and case-wide desktop lease. */
    public static DesktopSession open(CaseScope scope) { return new DesktopSessionProvider().create(scope); }
    /** Starts an actual process and registers its exact handle before any protocol operation. */
    public DesktopApplication launch(Path executable, List<String> arguments) {
        Objects.requireNonNull(executable);
        TimeoutBudget budget = scope.actionBudget();
        List<String> command = new ArrayList<>();
        command.add(executable.toAbsolutePath().normalize().toString());
        command.addAll(List.copyOf(arguments));
        Process process;
        try {
            process = new ProcessBuilder(WindowsProcessArguments.literal(command))
                    .directory(scope.config().get(ConfigKeys.DESKTOP_WORKING_DIRECTORY).toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (java.io.IOException failure) {
            throw new EnvironmentException("Cannot launch desktop application " + executable, failure);
        }
        scope.registerResource(new ResourceRegistration("desktop process " + process.pid(), Ownership.FRAMEWORK_OWNED,
                cleanup -> terminate(process, cleanup)));
        while (!budget.expired()) {
            if (!process.isAlive()) throw new DriverOperationException("Desktop application exited before attachment: " + process.pid());
            DesktopApplication app = findApplication(process.pid(), budget, Ownership.FRAMEWORK_OWNED);
            if (app != null) {
                if (!process.isAlive()) throw new DriverOperationException("Owned desktop process exited while attaching: " + process.pid());
                return app;
            }
            try { Thread.sleep(Math.min(25, Math.max(1, budget.remaining().toMillis()))); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new DriverOperationException("Desktop launch interrupted", interrupted);
            }
        }
        throw new LocatorTimeoutException("Launched application did not appear in the native inventory: " + process.pid());
    }
    private static void terminate(Process process, TimeoutBudget budget) throws InterruptedException {
        if (!process.isAlive()) return;
        process.destroy();
        long gentle = Math.min(250, Math.max(1, budget.requireRemaining("desktop process close").toMillis()));
        if (!process.waitFor(gentle, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            process.destroyForcibly();
            if (!process.waitFor(Math.max(1, budget.requireRemaining("desktop process reap").toMillis()), java.util.concurrent.TimeUnit.MILLISECONDS))
                throw new ResourceCleanupException("Desktop process did not terminate: " + process.pid());
        }
    }
    public DesktopApplication attach(long pid) {
        if (pid <= 0) throw new IllegalArgumentException("PID must be positive");
        DesktopApplication app = findApplication(pid, scope.actionBudget(), Ownership.USER_PROVIDED);
        if (app == null) throw new DriverOperationException("No running application for PID " + pid);
        return app;
    }
    private DesktopApplication findApplication(long pid, TimeoutBudget budget, Ownership ownership) {
        JsonNode data = execute("list-apps", List.of(), budget);
        if (!data.path("apps").isArray() || data.has("complete") && !data.path("complete").isBoolean())
            throw new DriverProtocolException("Invalid list-apps inventory");
        if (data.has("complete") && !data.path("complete").booleanValue())
            throw new DesktopObservationIncompleteException("Application inventory is incomplete", null, Map.of("pid", Long.toString(pid)));
        List<JsonNode> matches = new ArrayList<>();
        for (JsonNode app : data.path("apps")) {
            if (!app.path("pid").isIntegralNumber() || !app.path("pid").canConvertToLong() || app.path("pid").longValue() <= 0)
                throw new DriverProtocolException("Application inventory lacks a positive process ID");
            requiredText(app, "name"); requiredText(app, "process_instance");
            if (app.path("pid").longValue() == pid) matches.add(app);
        }
        if (matches.size() > 1) throw new LocatorAmbiguityException("Multiple application records for PID " + pid);
        if (matches.isEmpty()) return null;
        JsonNode app = matches.get(0);
        return new DesktopApplication(this, requiredText(app, "name"), pid, requiredText(app, "process_instance"), ownership);
    }
    JsonNode execute(String command, List<String> args, TimeoutBudget budget) {
        scope.checkActive();
        try { return diagnostics.execute(command, args, budget); }
        catch (DesktopCommandException failure) { throw DesktopFailures.translate(failure); }
    }
    CaseScope scope() { return scope; }
    static String requiredText(JsonNode node, String key) {
        if (!node.path(key).isTextual() || node.path(key).asText().isBlank())
            throw new DriverProtocolException("Missing desktop field " + key);
        return node.path(key).asText();
    }
}
