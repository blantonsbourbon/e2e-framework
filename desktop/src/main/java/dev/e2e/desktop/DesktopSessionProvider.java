package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

/** Lazy Core SPI. Construction performs no platform, filesystem or driver checks. */
public final class DesktopSessionProvider implements SessionProvider<DesktopSession> {
    private final DesktopEnvironment environment;
    private final Function<CaseScope, DesktopCli> cliFactory;
    private final Path lockFile;
    public DesktopSessionProvider() { environment = null; cliFactory = null; lockFile = null; }
    /** Explicit platform/process/lock-file boundary for portable protocol and lifecycle tests. */
    public DesktopSessionProvider(DesktopEnvironment environment, Function<CaseScope, DesktopCli> cliFactory, Path lockFile) {
        this.environment = Objects.requireNonNull(environment);
        this.cliFactory = Objects.requireNonNull(cliFactory);
        this.lockFile = Objects.requireNonNull(lockFile);
    }
    @Override public Class<DesktopSession> sessionType() { return DesktopSession.class; }
    @Override public RunTarget target() { return RunTarget.DESKTOP; }
    @Override public void preflight(CaseScope scope) { prepare(scope); }
    @Override public DesktopSession create(CaseScope scope) { return new DesktopSession(scope, prepare(scope).cli); }

    private Prepared prepare(CaseScope scope) {
        return scope.getOrCreate(Prepared.class, () -> {
            (environment == null ? DesktopEnvironment.current() : environment).requireInteractiveWindows();
            var budget = scope.caseBudget().nested(scope.config().get(ConfigKeys.DESKTOP_LOCK_TIMEOUT));
            var lock = DesktopLock.acquire(lockFile == null ? DesktopLock.defaultPath() : lockFile,
                    budget.requireRemaining("desktop lock"), scope::cancelled);
            // Release is independent of diagnostic/cleanup deadlines, including failed initialization.
            scope.registerLifecycle(new CaseLifecycle() {
                @Override public void release(CaseScope owner) { lock.close(); }
            });
            var diagnostics = DesktopDiagnostics.install(scope);
            DesktopCli cli = cliFactory == null ? configuredCli(scope) : cliFactory.apply(scope);
            diagnostics.driver(cli);
            JsonNode status = diagnostics.execute("status", List.of(), scope.actionBudget());
            validateStatus(status);
            return new Prepared(cli);
        });
    }
    private static DesktopCli configuredCli(CaseScope scope) {
        var config = scope.config();
        return new DesktopCli(new DesktopProcessConfig(config.get(ConfigKeys.DESKTOP_BINARY),
                config.get(ConfigKeys.DESKTOP_WORKING_DIRECTORY),
                config.get(ConfigKeys.DESKTOP_STATE_DIRECTORY).resolve(scope.executionId().toString()),
                config.get(ConfigKeys.ACTION_TIMEOUT)));
    }
    private static void validateStatus(JsonNode data) {
        if (!"windows".equals(data.path("platform").asText())
                || !DesktopCli.BINARY_VERSION.equals(data.path("version").asText()))
            throw new EnvironmentException("agent-desktop status must identify the supported Windows binary", null,
                    "DESKTOP_STATUS_INVALID", Map.of());
        JsonNode permissions = data.path("permissions");
        // Windows status permissions are strings, unlike the nested permission examples for other platforms.
        if (!permissions.path("accessibility").isTextual()
                || !"granted".equals(permissions.path("accessibility").textValue())
                || !permissions.path("automation").isTextual()
                || !Set.of("not_required", "granted").contains(permissions.path("automation").textValue()))
            throw new EnvironmentException("Windows UI Automation is unavailable; use an unlocked interactive user session at the application's integrity level",
                    null, "DESKTOP_PERMISSION_DENIED", Map.of());
        JsonNode surfaces = data.path("supported_surfaces");
        boolean windows = false;
        if (surfaces.isArray()) for (JsonNode surface : surfaces) if ("window".equals(surface.asText())) windows = true;
        if (!windows) throw new EnvironmentException("No accessible Windows surfaces; verify the interactive desktop and UIA service",
                null, "DESKTOP_NOT_INTERACTIVE", Map.of());
    }
    private record Prepared(DesktopCli cli) {}
}
