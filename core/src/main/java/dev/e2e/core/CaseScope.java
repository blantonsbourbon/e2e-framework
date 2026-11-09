package dev.e2e.core;

import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Per-attempt state. Driver use and resource registration remain on the creating thread. */
public final class CaseScope {
    private final String caseId;
    private final String parameterKey;
    private final int attempt;
    private final UUID executionId = UUID.randomUUID();
    private final CaseConfig config;
    private final LongSupplier nanoClock;
    private final TimeoutBudget caseBudget;
    private final Thread owner = Thread.currentThread();
    private final Map<Class<?>,Object> services = new HashMap<>();
    private final List<ResourceRegistration> resources = new ArrayList<>();
    private final List<CaseLifecycle> lifecycles = new ArrayList<>();
    private final Map<String,String> runtimeFacts = new LinkedHashMap<>();
    private volatile boolean cancelled;
    private TimeoutBudget cleanupBudget;

    public CaseScope(String caseId, CaseConfig config) { this(caseId, "", 1, config, System::nanoTime); }
    public CaseScope(String caseId, String parameterKey, int attempt, CaseConfig config) {
        this(caseId, parameterKey, attempt, config, System::nanoTime);
    }
    public CaseScope(String caseId, String parameterKey, int attempt, CaseConfig config, LongSupplier nanoClock) {
        if (Objects.requireNonNull(caseId).isBlank()) throw new IllegalArgumentException("Case ID must be nonblank");
        if (attempt < 1) throw new IllegalArgumentException("Attempt is one-based");
        this.caseId = caseId;
        this.parameterKey = Objects.requireNonNull(parameterKey);
        this.attempt = attempt;
        this.config = Objects.requireNonNull(config);
        this.nanoClock = Objects.requireNonNull(nanoClock);
        this.caseBudget = TimeoutBudget.start(config.get(ConfigKeys.CASE_TIMEOUT), nanoClock);
        for (String property : List.of("os.name", "os.version", "os.arch")) {
            String observed = System.getProperty(property);
            if (observed != null && !observed.isBlank()) runtimeFacts.put(property, observed);
        }
    }
    public String caseId() { return caseId; }
    public String parameterKey() { return parameterKey; }
    public int attempt() { return attempt; }
    public UUID executionId() { return executionId; }
    public CaseConfig config() { return config; }
    /** Adapters record observed runtime identities on the owner thread, including partial startup.
     * Facts are diagnostic context, never stable case/history identity. */
    public void recordRuntimeFact(String name, String value) {
        checkOwner();
        if (Objects.requireNonNull(name).isBlank() || Objects.requireNonNull(value).isBlank())
            throw new IllegalArgumentException("Runtime facts require nonblank names and values");
        runtimeFacts.put(name, value);
    }
    /** Immutable snapshot retained independently of native handles, also readable after cleanup. */
    public Map<String,String> runtimeFacts() { checkOwner(); return Map.copyOf(runtimeFacts); }
    public TimeoutBudget caseBudget() { return caseBudget; }
    public TimeoutBudget actionBudget() { checkActive(); return caseBudget.nested(config.get(ConfigKeys.ACTION_TIMEOUT)); }
    public TimeoutBudget assertionBudget() { checkActive(); return caseBudget.nested(config.get(ConfigKeys.ASSERTION_TIMEOUT)); }
    /** May be called by a cancellation signal; subsequent work fails on the owner thread. */
    public void cancel() { cancelled = true; }
    public boolean cancelled() { return cancelled; }
    public void checkOwner() {
        if (Thread.currentThread() != owner)
            throw new DriverOperationException("Case scope must be used on its owning thread");
    }
    public void checkActive() {
        checkOwner();
        if (cancelled || Thread.currentThread().isInterrupted()) throw new DriverOperationException("Case execution cancelled");
        if (cleanupBudget != null) throw new DriverOperationException("Case cleanup has begun");
        caseBudget.requireRemaining("case");
    }
    /** Cleanup has its own deadline; repeated calls never reset it. Does not execute cleanup callbacks. */
    public TimeoutBudget beginCleanup() {
        checkOwner();
        if (cleanupBudget == null) cleanupBudget = TimeoutBudget.start(config.get(ConfigKeys.CLEANUP_TIMEOUT), nanoClock);
        return cleanupBudget;
    }
    public <T> T getOrCreate(Class<T> type, Supplier<? extends T> factory) {
        checkActive();
        Object value = services.get(Objects.requireNonNull(type));
        if (value == null) {
            value = type.cast(Objects.requireNonNull(factory.get(), "Service factory returned null"));
            services.put(type, value);
        }
        return type.cast(value);
    }
    /** Reads an existing service during evidence collection or cleanup without creating a new driver. */
    public <T> Optional<T> find(Class<T> type) { checkOwner(); return Optional.ofNullable(type.cast(services.get(type))); }
    /** Register even if initialization consumed the case budget, so its resources can still be released. */
    public void registerResource(ResourceRegistration resource) {
        checkOwner();
        if (cleanupBudget != null) throw new DriverOperationException("Cannot register resources during cleanup");
        resources.add(Objects.requireNonNull(resource));
    }
    /** Register before risky initialization so partial startup failures can still produce evidence. */
    public void registerLifecycle(CaseLifecycle lifecycle) {
        checkOwner();
        if (cleanupBudget != null) throw new DriverOperationException("Cannot register lifecycle during cleanup");
        lifecycles.add(Objects.requireNonNull(lifecycle));
    }
    public List<CaseLifecycle> lifecycles() { checkOwner(); return List.copyOf(lifecycles); }
    /** Registration order; lifecycle adapters clean up in reverse order. */
    public List<ResourceRegistration> resources() { checkOwner(); return List.copyOf(resources); }
}
