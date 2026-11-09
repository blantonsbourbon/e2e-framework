package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.util.*;
import java.nio.file.Path;

/** Typed, case-bound desktop operations above the native process boundary. */
public final class DesktopSession {
    private final CaseScope scope;
    private final DesktopCli cli;
    public DesktopSession(CaseScope scope, DesktopCli cli) {
        this.scope = Objects.requireNonNull(scope); this.cli = Objects.requireNonNull(cli);
    }
    /** Native --no-attach is mandatory so the returned process can be marked framework-owned. */
    public DesktopApplication launch(Path executable, List<String> arguments) {
        Objects.requireNonNull(executable);
        TimeoutBudget budget = scope.actionBudget();
        List<String> args = new ArrayList<>();
        args.add(executable.toAbsolutePath().normalize().toString());
        args.add("--no-attach");
        for (String argument : List.copyOf(arguments)) args.add("--arg=" + argument);
        args.add("--timeout"); args.add(Long.toString(Math.max(1, budget.requireRemaining("launch").toMillis())));
        JsonNode data = execute("launch", args, budget);
        if (!data.path("pid").isIntegralNumber() || !data.path("pid").canConvertToLong() || data.path("pid").longValue() <= 0)
            throw new DriverProtocolException("launch must return a positive process ID");
        return new DesktopApplication(this, requiredText(data, "app"), data.path("pid").longValue(),
                requiredText(data, "process_instance"), Ownership.FRAMEWORK_OWNED);
    }
    public DesktopApplication attach(long pid) {
        if (pid <= 0) throw new IllegalArgumentException("PID must be positive");
        JsonNode data = execute("list-apps", List.of(), scope.actionBudget());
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
        if (matches.isEmpty()) throw new DriverOperationException("No running application for PID " + pid);
        JsonNode app = matches.get(0);
        return new DesktopApplication(this, requiredText(app, "name"), pid, requiredText(app, "process_instance"), Ownership.USER_PROVIDED);
    }
    JsonNode execute(String command, List<String> args, TimeoutBudget budget) {
        scope.checkActive();
        try { return cli.execute(command, args, budget.requireRemaining(command), scope::cancelled).data(); }
        catch (DesktopCommandException failure) { throw DesktopFailures.translate(failure); }
    }
    CaseScope scope() { return scope; }
    static String requiredText(JsonNode node, String key) {
        if (!node.path(key).isTextual() || node.path(key).asText().isBlank())
            throw new DriverProtocolException("Missing desktop field " + key);
        return node.path(key).asText();
    }
}
