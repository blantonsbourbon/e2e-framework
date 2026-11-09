package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.nio.file.*;
import java.util.*;

/** Case-local diagnostics registered before native preflight, never creating business sessions. */
final class DesktopDiagnostics implements CaseLifecycle {
    private final CaseScope scope;
    private final Privacy privacy;
    private DesktopCli cli;
    private String snapshot;
    private String application;
    private String windowId;
    private final List<String> actions = new ArrayList<>();
    private final List<String> stderr = new ArrayList<>();

    private DesktopDiagnostics(CaseScope scope) {
        this.scope = scope;
        this.privacy = Privacy.from(scope.config());
        scope.registerLifecycle(this);
    }
    static DesktopDiagnostics install(CaseScope scope) {
        return scope.getOrCreate(DesktopDiagnostics.class, () -> new DesktopDiagnostics(scope));
    }
    void driver(DesktopCli driver) { cli = Objects.requireNonNull(driver); }

    JsonNode execute(String command, List<String> arguments, TimeoutBudget budget) {
        scope.checkActive();
        return invoke(command, arguments, budget, false);
    }
    private JsonNode invoke(String command, List<String> arguments, TimeoutBudget budget, boolean cleanup) {
        try {
            DesktopCommandResult result = cli.execute(command, arguments, budget.requireRemaining(command),
                    cleanup ? () -> false : scope::cancelled);
            record(actions, command + ": completed");
            record(stderr, result.output().stderr());
            if (command.equals("snapshot") && collect(ConfigKeys.EVIDENCE_SNAPSHOTS)) {
                JsonNode data = result.data();
                snapshot = privacy.redact(data.toString()); // Retain even a partial observation for diagnosis.
            }
            if (command.equals("snapshot") && collect(ConfigKeys.EVIDENCE_SCREENSHOTS)) {
                int appFlag = arguments.indexOf("--app"), windowFlag = arguments.indexOf("--window-id");
                if (appFlag >= 0 && windowFlag >= 0) {
                    application = arguments.get(appFlag + 1);
                    windowId = arguments.get(windowFlag + 1);
                }
            }
            return result.data();
        } catch (RuntimeException | Error failure) {
            record(actions, command + ": " + failure.getClass().getSimpleName());
            if (failure instanceof FrameworkFailure diagnostic) record(stderr, diagnostic.context().get("stderr"));
            throw failure;
        } finally {
            // execute() validates version lazily before the requested command; retain it even when
            // later status/schema/permission checks fail, without another native invocation.
            cli.verifiedVersion().ifPresent(identity -> {
                scope.recordRuntimeFact("desktop.binary.version", identity.version());
                scope.recordRuntimeFact("desktop.binary.target", identity.target());
                scope.recordRuntimeFact("desktop.binary.os", identity.os());
                cli.verifiedProtocolVersion().ifPresent(value -> scope.recordRuntimeFact("desktop.protocol.version", value));
            });
        }
    }
    private boolean collect(ConfigKey<Boolean> kind) {
        return scope.config().get(ConfigKeys.EVIDENCE_POLICY) != EvidencePolicy.NONE && scope.config().get(kind)
            && (kind != ConfigKeys.EVIDENCE_SCREENSHOTS || !privacy.sensitive());
    }
    private void record(List<String> buffer, String value) {
        if (!collect(ConfigKeys.EVIDENCE_LOGS) || value == null || value.isEmpty()) return;
        if (buffer.size() == 256) buffer.remove(0);
        value = privacy.redact(value);
        buffer.add(value.substring(0, Math.min(value.length(), 4096)));
    }
    @Override public void beforeCleanup(CaseScope owner, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
        scope.checkOwner();
        EvidencePolicy policy = scope.config().get(ConfigKeys.EVIDENCE_POLICY);
        if (policy == EvidencePolicy.NONE || policy == EvidencePolicy.FAILURE_ONLY && failure == null) return;
        List<Throwable> failures = new ArrayList<>();
        if (snapshot != null && collect(ConfigKeys.EVIDENCE_SNAPSHOTS)) EvidenceCapture.attempt(failures, budget, "desktop UIA snapshot", () ->
            materialize(sink, "Desktop UIA snapshot", "application/json", "json", path -> Files.writeString(path, snapshot)));
        if (collect(ConfigKeys.EVIDENCE_LOGS)) {
            EvidenceCapture.attempt(failures, budget, "desktop action summary", () -> materialize(sink, "Desktop action summary", "text/plain", "txt",
                path -> Files.writeString(path, String.join(System.lineSeparator(), actions))));
            EvidenceCapture.attempt(failures, budget, "desktop driver stderr", () -> materialize(sink, "Desktop driver stderr", "text/plain", "txt",
                path -> Files.writeString(path, String.join(System.lineSeparator(), stderr))));
        }
        if (cli != null && collect(ConfigKeys.EVIDENCE_SCREENSHOTS)) EvidenceCapture.attempt(failures, budget, "desktop screenshot", () ->
            materialize(sink, "Desktop screenshot", "image/png", "png", path -> {
                List<String> args = new ArrayList<>();
                args.add(path.toString());
                if (windowId != null) args.addAll(List.of("--app", application, "--window-id", windowId));
                else args.addAll(List.of("--screen", "0"));
                invoke("screenshot", args, budget, true);
                if (Files.size(path) == 0) throw new DriverProtocolException("Desktop screenshot produced no file bytes");
            }));
        if (!failures.isEmpty()) {
            var diagnostic = new ResourceCleanupException("Desktop evidence capture failed", failures.get(0));
            failures.stream().skip(1).forEach(diagnostic::addSuppressed);
            throw diagnostic;
        }
    }
    @FunctionalInterface private interface Materialize { void write(Path path) throws Exception; }

    /** The sink must consume synchronously; raw staging files never enter archived result directories. */
    private static void materialize(EvidenceSink sink, String name, String mediaType, String extension, Materialize producer) throws Exception {
        Path path = Files.createTempFile("e2e-desktop-evidence-", "." + extension);
        try {
            producer.write(path);
            sink.attach(new EvidenceDescription(name, mediaType, extension, path, null, Map.of("platform", "desktop")));
        } finally { Files.deleteIfExists(path); }
    }
}
