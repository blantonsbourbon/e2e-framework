package dev.e2e.junit;

import dev.e2e.core.*;
import org.junit.jupiter.api.extension.*;
import org.opentest4j.TestAbortedException;
import java.util.*;
import java.util.concurrent.*;

/** JUnit entrypoint for case-local context, lifecycle and optional adapter discovery. */
public final class E2eExtension implements BeforeEachCallback, AfterEachCallback, ParameterResolver,
        TestExecutionExceptionHandler, LifecycleMethodExecutionExceptionHandler {
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(E2eExtension.class);
    private static final ScheduledThreadPoolExecutor DEADLINES = deadlines();
    private static ScheduledThreadPoolExecutor deadlines() {
        var executor = new ScheduledThreadPoolExecutor(1, task -> {
            Thread signal = new Thread(task, "e2e-case-deadline");
            signal.setDaemon(true);
            return signal;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }
    private final Map<String,?> overrides;
    private final Map<String,?> environmentConfig;
    private final List<CaseListener> listeners;
    private final List<SessionProvider<?>> providers;
    public E2eExtension() { this(new Builder()); }
    private E2eExtension(Builder builder) {
        overrides = Collections.unmodifiableMap(new LinkedHashMap<>(builder.overrides));
        environmentConfig = Collections.unmodifiableMap(new LinkedHashMap<>(builder.environmentConfig));
        var found = new ArrayList<CaseListener>();
        ServiceLoader.load(CaseListener.class).forEach(found::add);
        found.addAll(builder.listeners);
        listeners = List.copyOf(found);
        var sessionProviders = new ArrayList<SessionProvider<?>>();
        ServiceLoader.load(SessionProvider.class).forEach(sessionProviders::add);
        providers = List.copyOf(sessionProviders);
    }
    public static Builder builder() { return new Builder(); }
    public static final class Builder {
        private Map<String,?> overrides = Map.of();
        private Map<String,?> environmentConfig = Map.of();
        private final List<CaseListener> listeners = new ArrayList<>();
        public Builder overrides(Map<String,?> values) { overrides = values; return this; }
        public Builder environmentConfig(Map<String,?> values) { environmentConfig = values; return this; }
        public Builder listener(CaseListener listener) { listeners.add(Objects.requireNonNull(listener)); return this; }
        public E2eExtension build() { return new E2eExtension(this); }
    }
    @Override public void beforeEach(ExtensionContext junit) throws Exception {
        var state = new State();
        state.privacy = Privacy.fromSources(overrides, environmentConfig);
        junit.getStore(NAMESPACE).put(this, state);
        var method = junit.getRequiredTestMethod();
        var annotation = method.getAnnotation(CaseId.class);
        state.caseId = annotation == null ? method.toGenericString() : annotation.value();
        state.parameterKey = junit.getUniqueId().contains("test-template-invocation:") ? junit.getDisplayName() : "";
        try {
            String attempt = junit.getConfigurationParameter(JUnitLauncher.ATTEMPT_PARAMETER).orElse("1");
            try { state.attempt = Integer.parseInt(attempt); }
            catch (NumberFormatException invalid) { throw new ConfigException("Attempt must be a positive integer"); }
            if (state.attempt < 1) throw new ConfigException("Attempt must be a positive integer");
            var effective = new LinkedHashMap<String,Object>(overrides);
            junit.getConfigurationParameter("e2e.execution.parallelism").ifPresent(value -> effective.put("parallelism", value));
            junit.getConfigurationParameter("e2e.execution.retries").ifPresent(value -> effective.put("retry.count", value));
            var config = CaseConfig.resolve(effective, environmentConfig);
            state.context = new CaseContext(new CaseScope(state.caseId, state.parameterKey, state.attempt, config), listeners, providers);
            state.startDeadline();
            for (var listener : listeners) listener.initialized(state.context);
            var target = config.get(ConfigKeys.RUN_TARGET);
            if (target.usesDesktop() && providers.stream().noneMatch(provider -> provider.target() == RunTarget.DESKTOP))
                throw new EnvironmentException("Desktop selected but no Desktop SessionProvider is installed");
            for (var provider : providers) {
                if (CaseContext.selected(provider, target)) provider.preflight(state.context.scope());
            }
        } catch (Exception | Error failure) {
            state.record(failure, FailurePhase.INITIALIZATION);
            throwSafe(failure, state.privacy);
        }
    }
    @Override public boolean supportsParameter(ParameterContext parameter, ExtensionContext junit) {
        return parameter.getParameter().getType() == CaseContext.class;
    }
    @Override public Object resolveParameter(ParameterContext parameter, ExtensionContext junit) {
        var state = state(junit);
        if (state == null || state.context == null) throw new ParameterResolutionException("CaseContext is available in test and per-test lifecycle methods only");
        return state.context;
    }
    @Override public void handleTestExecutionException(ExtensionContext junit, Throwable failure) throws Throwable {
        state(junit).record(failure, FailurePhase.BODY); throw RenderedFailure.safe(failure, state(junit).privacy);
    }
    @Override public void handleBeforeEachMethodExecutionException(ExtensionContext junit, Throwable failure) throws Throwable {
        state(junit).record(failure, FailurePhase.INITIALIZATION); throw RenderedFailure.safe(failure, state(junit).privacy);
    }
    @Override public void handleAfterEachMethodExecutionException(ExtensionContext junit, Throwable failure) throws Throwable {
        var diagnostic = new ResourceCleanupException("User teardown failed", failure);
        state(junit).record(diagnostic, FailurePhase.CLEANUP);
        throw RenderedFailure.safe(diagnostic, state(junit).privacy);
    }
    @Override public void afterEach(ExtensionContext junit) throws Exception {
        var state = state(junit);
        if (state == null) return;
        state.stopDeadline(); // No deadline signal may race independent owner-thread cleanup.
        junit.getExecutionException().ifPresent(failure -> state.record(failure, FailurePhase.BODY));
        var context = state.context;
        boolean hadFailure = state.failure != null;
        boolean interrupted = Thread.interrupted();
        if (context != null) {
            var scope = context.scope();
            if (interrupted) scope.cancel();
            if (state.failure == null) {
                try { scope.checkActive(); }
                catch (Exception failure) { state.record(failure, FailurePhase.BODY); }
            }
            var lifecycles = scope.lifecycles();
            try {
                var budget = scope.beginCleanup();
                // Every evidence callback shares one child deadline; reserve the remainder for resources.
                var evidenceBudget = budget.nested(java.time.Duration.ofNanos(Math.max(1, budget.remaining().toNanos() / 2)));
                for (var lifecycle : lifecycles) {
                    try {
                        evidenceBudget.requireRemaining("failure evidence");
                        lifecycle.beforeCleanup(scope, state.failure, evidenceBudget, context::evidence);
                        evidenceBudget.requireRemaining("failure evidence");
                    } catch (Exception | Error diagnostic) { state.record(new ResourceCleanupException("Lifecycle evidence failed", diagnostic), FailurePhase.CLEANUP); }
                }
                var resources = scope.resources();
                for (int index = resources.size() - 1; index >= 0; index--) {
                    var resource = resources.get(index);
                    try {
                        budget.requireRemaining("cleanup " + resource.name());
                        resource.cleanup().cleanup(budget);
                        budget.requireRemaining("cleanup " + resource.name());
                    } catch (Exception | Error failure) {
                        var diagnostic = new ResourceCleanupException("Cannot clean up " + resource.name(), failure);
                        state.record(diagnostic, FailurePhase.CLEANUP);
                    }
                }
                for (var lifecycle : lifecycles) {
                    try {
                        budget.requireRemaining("after-cleanup evidence");
                        lifecycle.afterCleanup(scope, budget, context::evidence);
                        budget.requireRemaining("after-cleanup evidence");
                    } catch (Exception | Error diagnostic) { state.record(new ResourceCleanupException("Lifecycle evidence failed", diagnostic), FailurePhase.CLEANUP); }
                }
            } catch (Exception | Error diagnostic) {
                state.record(new ResourceCleanupException("Cleanup orchestration failed", diagnostic), FailurePhase.CLEANUP);
            } finally {
                for (int index = lifecycles.size() - 1; index >= 0; index--) {
                    try { lifecycles.get(index).release(scope); }
                    catch (Exception | Error diagnostic) {
                        state.record(new ResourceCleanupException("Lifecycle release failed", diagnostic), FailurePhase.CLEANUP);
                    }
                }
            }
        }
        var result = new CaseResult(state.caseId, state.parameterKey, state.attempt,
            context == null ? UUID.randomUUID() : context.scope().executionId(),
            context == null ? null : context.config(), status(state.failure), state.phase, state.failure, state.privacy, context == null ? Map.of() : context.scope().runtimeFacts());
        for (var listener : listeners) {
            try { listener.completed(result); }
            catch (Exception | Error diagnostic) { state.record(new ResourceCleanupException("Result completion failed", diagnostic), FailurePhase.CLEANUP); }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (!hadFailure && state.failure != null) {
            throwSafe(state.failure, state.privacy);
        }
    }
    private static void throwSafe(Throwable failure, Privacy privacy) throws Exception {
        Throwable safe = RenderedFailure.safe(failure, privacy);
        if (safe instanceof Exception exception) throw exception;
        if (safe instanceof Error error) throw error;
        throw new ResourceCleanupException("Case failed", safe);
    }
    private State state(ExtensionContext junit) { return junit.getStore(NAMESPACE).get(this, State.class); }
    private static CaseStatus status(Throwable failure) {
        if (failure == null) return CaseStatus.PASSED;
        if (failure instanceof TestAbortedException) return CaseStatus.SKIPPED;
        if (failure instanceof AssertionError) return CaseStatus.FAILED;
        return CaseStatus.BROKEN;
    }
    private static final class State {
        String caseId;
        String parameterKey;
        int attempt = 1;
        Privacy privacy;
        CaseContext context;
        Throwable failure;
        FailurePhase phase;
        private boolean running;
        private ScheduledFuture<?> deadline;
        synchronized void startDeadline() {
            running = true;
            Thread owner = Thread.currentThread();
            deadline = DEADLINES.schedule(() -> {
                synchronized (this) {
                    if (!running) return;
                    context.scope().cancel();
                    owner.interrupt();
                }
            }, Math.max(0, context.scope().caseBudget().remaining().toNanos()), TimeUnit.NANOSECONDS);
        }
        synchronized void stopDeadline() {
            running = false;
            if (deadline != null) deadline.cancel(false);
        }
        void record(Throwable thrown, FailurePhase at) {
            thrown = RenderedFailure.original(thrown);
            if (failure == null) { failure = thrown; phase = at; }
            else if (failure != thrown) failure.addSuppressed(thrown);
        }
    }
}
