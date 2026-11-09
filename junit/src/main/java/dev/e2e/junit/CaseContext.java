package dev.e2e.junit;
import dev.e2e.core.*;
import java.util.*;

/** Injected per-test context. Sessions and actions remain on the owning JUnit thread. */
public final class CaseContext {
    private final CaseScope scope;
    private final List<CaseListener> listeners;
    private final List<SessionProvider<?>> providers;
    private final Deque<String> steps = new ArrayDeque<>();
    CaseContext(CaseScope scope, List<CaseListener> listeners, List<SessionProvider<?>> providers) {
        this.scope = scope;
        this.listeners = List.copyOf(listeners);
        this.providers = List.copyOf(providers);
    }
    public CaseScope scope() { return scope; }
    public CaseConfig config() { return scope.config(); }
    public String caseId() { return scope.caseId(); }
    public String parameterKey() { return scope.parameterKey(); }
    public void cancel() { scope.cancel(); }
    public <T> T session(Class<T> type) {
        scope.checkActive();
        var matches = providers.stream().filter(provider -> provider.sessionType() == type).toList();
        if (matches.size() != 1) throw new EnvironmentException("Expected one session provider for " + type.getName() + ", found " + matches.size());
        var provider = matches.get(0);
        var target = config().get(ConfigKeys.RUN_TARGET);
        if (!selected(provider, target)) throw new ConfigException("Session target " + provider.target() + " is not selected by run.target=" + target);
        return session(type, owner -> type.cast(provider.create(owner)));
    }
    static boolean selected(SessionProvider<?> provider, RunTarget target) {
        return provider.target() == RunTarget.WEB ? target.usesWeb() : provider.target() == RunTarget.DESKTOP && target.usesDesktop();
    }
    public <T> T session(Class<T> type, SessionFactory<? extends T> factory) {
        return scope.getOrCreate(type, () -> factory.create(scope));
    }
    public void step(String name, StepBody body) throws Exception {
        scope.checkActive();
        var description = new StepDescription(UUID.randomUUID().toString(), name, steps.peek(), Map.of());
        listeners.forEach(listener -> listener.started(description));
        steps.push(description.id());
        Throwable failure = null;
        try { body.run(); }
        catch (Exception | Error thrown) { failure = thrown; throw thrown; }
        finally {
            steps.pop();
            RuntimeException reportingFailure = null;
            for (var listener : listeners) {
                try { listener.finished(description, failure); }
                catch (RuntimeException | Error diagnostic) {
                    if (failure != null) {
                        if (failure != diagnostic) failure.addSuppressed(diagnostic);
                    } else if (reportingFailure == null) {
                        reportingFailure = new DriverOperationException("Step reporting failed", diagnostic);
                    } else reportingFailure.addSuppressed(diagnostic);
                }
            }
            if (reportingFailure != null) throw reportingFailure;
        }
    }
    public void evidence(EvidenceDescription evidence) throws Exception {
        scope.checkOwner();
        for (var listener : listeners) listener.attach(evidence);
    }
    @FunctionalInterface public interface StepBody { void run() throws Exception; }
}
