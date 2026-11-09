package dev.e2e.junit;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.resource.ResourceLedger;
import dev.e2e.core.scope.CaseScope;
import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.core.step.StepListener;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Per-test-attempt case context handed to test code through
 * {@link E2eExtension} (parameter injection or {@link #scope()}).
 *
 * <p>Exposes the frozen {@link E2eConfig} snapshot, the four timeout budgets,
 * the resource-ownership ledger, and the step/evidence APIs — all delegated to
 * the underlying {@link CaseScope} created during the init phase, before any
 * driver exists.
 *
 * <p>Session factories are lazy seams for the web and desktop modules: a
 * module installs a {@link SessionFactory} (typically from its own JUnit
 * integration) and the first {@link #webSession()}/{@link #desktopSession()}
 * call creates the session on the calling thread, registers it as a
 * framework-owned resource in the case ledger, and memoizes it. Sessions are
 * therefore created at most once per attempt and are always released by the
 * bounded cleanup phase — including on failure.
 */
public final class CaseContext implements AutoCloseable {

    private final String caseId;
    private final String paramKey;
    private final String displayName;
    private final String uniqueId;
    private final CaseOverrides overrides;
    private final CaseScope scope;

    private volatile SessionFactory webFactory;
    private volatile SessionFactory desktopFactory;
    private volatile AutoCloseable webSession;
    private volatile AutoCloseable desktopSession;
    private final List<FailureEvidenceHook> failureHooks = new CopyOnWriteArrayList<>();

    CaseContext(String caseId, String paramKey, String displayName, String uniqueId,
                CaseOverrides overrides, CaseScope scope) {
        this.caseId = caseId;
        this.paramKey = paramKey;
        this.displayName = displayName;
        this.uniqueId = uniqueId;
        this.overrides = overrides;
        this.scope = scope;
    }

    /** Stable case ID (explicit {@code @E2eCase(id=...)} or method name). */
    public String caseId() {
        return caseId;
    }

    /**
     * Stable parameter key for parameterized/repeated invocations
     * (argument-derived, from the JUnit invocation display name); {@code null}
     * for plain tests. Combined with {@link #caseId()} as
     * {@code caseId[paramKey]} it identifies one attempt's logical case.
     */
    public String paramKey() {
        return paramKey;
    }

    /** JUnit display name of this invocation. */
    public String displayName() {
        return displayName;
    }

    /** JUnit unique ID of this invocation (engine/class/method[/index]). */
    public String uniqueId() {
        return uniqueId;
    }

    /** The per-case overrides this attempt was resolved with. */
    public CaseOverrides overrides() {
        return overrides;
    }

    /** The underlying per-attempt scope (step/evidence/budget/ledger owner). */
    public CaseScope scope() {
        return scope;
    }

    /** Frozen, validated configuration snapshot for this attempt. */
    public E2eConfig config() {
        return scope.config();
    }

    /** Root budget for the whole attempt. */
    public TimeoutBudget caseBudget() {
        return scope.caseBudget();
    }

    /** Action budget: {@code min(case remaining, timeouts.action)}. */
    public TimeoutBudget actionBudget() {
        return scope.actionBudget();
    }

    /** Assertion budget: {@code min(case remaining, timeouts.assertion)}. */
    public TimeoutBudget assertionBudget() {
        return scope.assertionBudget();
    }

    /** Cleanup budget: independently bounded by {@code timeouts.cleanup}. */
    public TimeoutBudget cleanupBudget() {
        return scope.cleanupBudget();
    }

    /** Resource-ownership ledger for this attempt. */
    public ResourceLedger resources() {
        return scope.resources();
    }

    /** Starts a business step; finish via the returned {@link StepHandle}. */
    public StepHandle beginStep(Step step) {
        return scope.beginStep(step);
    }

    /** Publishes case-level evidence to all registered listeners. */
    public void attachEvidence(Evidence evidence) {
        scope.attachEvidence(evidence);
    }

    /** Registers a step/evidence listener for this attempt. */
    public void addStepListener(StepListener listener) {
        scope.addStepListener(listener);
    }

    /**
     * Registers a hook invoked on test failure <em>before</em> bounded
     * cleanup, so diagnostics (screenshots, snapshots, logs) are captured
     * while sessions are still alive. Hook failures are recorded as
     * diagnostics and never mask the primary failure.
     */
    public void addFailureEvidenceHook(FailureEvidenceHook hook) {
        if (hook != null) {
            failureHooks.add(hook);
        }
    }

    /** Snapshot of per-case failure-evidence hooks (package-private use). */
    List<FailureEvidenceHook> failureEvidenceHooks() {
        return failureHooks;
    }

    // ---- lazy session seams ----

    /** Installs the factory used by {@link #webSession()}; web module seam. */
    public void installWebSessionFactory(SessionFactory factory) {
        this.webFactory = factory;
    }

    /** Whether a web session factory has been installed for this attempt. */
    public boolean hasWebSessionFactory() {
        return webFactory != null;
    }

    /** Whether a desktop session factory has been installed for this attempt. */
    public boolean hasDesktopSessionFactory() {
        return desktopFactory != null;
    }

    /** Installs the factory used by {@link #desktopSession()}; desktop seam. */
    public void installDesktopSessionFactory(SessionFactory factory) {
        this.desktopFactory = factory;
    }

    /**
     * Returns the already-created Web session for this attempt, or
     * {@code null} when {@link #webSession()} has not been called yet. Never
     * creates a session — failure-evidence hooks use this to inspect live
     * sessions without launching a driver for a case that never used one.
     */
    public AutoCloseable webSessionIfPresent() {
        return webSession;
    }

    /**
     * Returns the already-created Desktop session for this attempt, or
     * {@code null} when {@link #desktopSession()} has not been called yet.
     * Never creates a session.
     */
    public AutoCloseable desktopSessionIfPresent() {
        return desktopSession;
    }

    /**
     * Lazily creates the Web session for this attempt via the installed
     * factory, registers it as a framework-owned resource, and memoizes it.
     *
     * @throws IllegalStateException if no web session factory is installed
     * @throws Exception whatever the installed factory throws
     */
    public AutoCloseable webSession() throws Exception {
        return session("web-session", webFactory, () -> webSession,
                s -> webSession = s);
    }

    /**
     * Lazily creates the Desktop session for this attempt via the installed
     * factory, registers it as a framework-owned resource, and memoizes it.
     *
     * @throws IllegalStateException if no desktop session factory is installed
     * @throws Exception whatever the installed factory throws
     */
    public AutoCloseable desktopSession() throws Exception {
        return session("desktop-session", desktopFactory, () -> desktopSession,
                s -> desktopSession = s);
    }

    private AutoCloseable session(String kind, SessionFactory factory,
                                  Supplier<AutoCloseable> current,
                                  Consumer<AutoCloseable> store)
            throws Exception {
        AutoCloseable existing = current.get();
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            existing = current.get();
            if (existing != null) {
                return existing;
            }
            if (factory == null) {
                throw new IllegalStateException(
                        "No " + kind + " factory installed for case '" + caseId
                                + "'; the corresponding driver module has not "
                                + "registered a session factory for this context");
            }
            AutoCloseable created = factory.create(scope);
            scope.resources().registerFrameworkOwned(kind, caseId, created);
            store.accept(created);
            return created;
        }
    }

    /** Closes the underlying scope (idempotent; normally run by the extension). */
    @Override
    public void close() {
        scope.close();
    }
}
