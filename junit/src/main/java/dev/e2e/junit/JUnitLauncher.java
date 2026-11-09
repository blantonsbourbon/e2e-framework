package dev.e2e.junit;

import dev.e2e.core.ConfigException;
import org.junit.platform.engine.*;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.*;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.junit.platform.engine.discovery.DiscoverySelectors.*;

/** Executes standard JUnit selections and owns explicit whole-case retries. No driver action is replayed. */
public final class JUnitLauncher {
    /** Request-local execution metadata; ordinary IDE/Gradle invocations default to attempt one. */
    public static final String ATTEMPT_PARAMETER = "e2e.attempt";
    private final List<DiscoverySelector> selectors;
    private final List<Filter<?>> filters;
    private final Map<String,String> parameters;
    private final int retries;
    private final int parallelism;
    private JUnitLauncher(Builder builder) {
        selectors = List.copyOf(builder.selectors); filters = List.copyOf(builder.filters);
        parameters = Map.copyOf(builder.parameters);
        retries = builder.retries == null ? policy("retry.count", 0, 0) : builder.retries;
        parallelism = builder.parallelism == null ? policy("parallelism", 1, 1) : builder.parallelism;
    }
    public static Builder builder() { return new Builder(); }
    public static final class Builder {
        private final List<DiscoverySelector> selectors = new ArrayList<>();
        private final List<Filter<?>> filters = new ArrayList<>();
        private final Map<String,String> parameters = new LinkedHashMap<>();
        private Integer retries;
        private Integer parallelism;
        public Builder selectors(DiscoverySelector... values) { selectors.addAll(List.of(values)); return this; }
        public Builder filters(Filter<?>... values) { filters.addAll(List.of(values)); return this; }
        public Builder configurationParameters(Map<String,String> values) { parameters.putAll(values); return this; }
        public Builder retries(int value) { if (value < 0) throw new IllegalArgumentException("Retries must be nonnegative"); retries = value; return this; }
        public Builder parallelism(int value) { if (value < 1) throw new IllegalArgumentException("Parallelism must be positive"); parallelism = value; return this; }
        public JUnitLauncher build() { return new JUnitLauncher(this); }
    }
    public record Invocation(String uniqueId, String displayName, TestExecutionResult.Status status, Throwable failure) {}
    public record Attempt(int number, long selected, List<Invocation> invocations, List<Throwable> containerFailures) {
        public Attempt { invocations = List.copyOf(invocations); containerFailures = List.copyOf(containerFailures); }
    }
    /** Earlier failed attempts remain available even if the final attempt recovers. */
    public record Result(List<Attempt> attempts, boolean successful) {
        public Result { attempts = List.copyOf(attempts); }
        public int exitCode() { return successful ? 0 : 1; }
    }
    public Result execute() {
        var attempts = new ArrayList<Attempt>();
        var latest = new LinkedHashMap<String,Invocation>();
        List<DiscoverySelector> selected = selectors;
        boolean containersPassed = true;
        try (var session = LauncherFactory.openSession()) {
            var launcher = session.getLauncher();
            for (int number = 1; ; number++) {
                var builder = LauncherDiscoveryRequestBuilder.request().selectors(selected).filters(filters.toArray(Filter[]::new))
                    .configurationParameters(parameters).configurationParameter(ATTEMPT_PARAMETER, Integer.toString(number))
                    .configurationParameter("e2e.execution.parallelism", Integer.toString(parallelism))
                    .configurationParameter("e2e.execution.retries", Integer.toString(retries));
                builder.configurationParameter("junit.jupiter.execution.parallel.enabled", Boolean.toString(parallelism > 1))
                    .configurationParameter("junit.jupiter.execution.parallel.mode.default", "concurrent")
                    .configurationParameter("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
                    .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                    .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", Integer.toString(parallelism))
                    .configurationParameter("junit.jupiter.execution.parallel.config.fixed.max-pool-size", Integer.toString(parallelism));
                var plan = launcher.discover(builder.build());
                // Templates have no discovered leaf invocations until execution. containsTests handles them.
                if (!plan.containsTests()) throw new IllegalStateException("Zero selected cases");
                var summary = new SummaryGeneratingListener();
                var invocations = new CopyOnWriteArrayList<Invocation>();
                var failures = new CopyOnWriteArrayList<Throwable>();
                Set<String> skippedTemplates = java.util.concurrent.ConcurrentHashMap.newKeySet();
                launcher.execute(plan, summary, new TestExecutionListener() {
                    @Override public void executionSkipped(TestIdentifier test, String reason) {
                        if (test.isTest()) invocations.add(new Invocation(test.getUniqueId(), test.getDisplayName(), TestExecutionResult.Status.ABORTED, null));
                        else skippedTemplates(test, plan, skippedTemplates, invocations, null);
                    }
                    @Override public void executionFinished(TestIdentifier test, TestExecutionResult outcome) {
                        if (test.isTest()) invocations.add(new Invocation(test.getUniqueId(), test.getDisplayName(), outcome.getStatus(), outcome.getThrowable().map(RenderedFailure::original).orElse(null)));
                        else if (outcome.getStatus() == TestExecutionResult.Status.FAILED)
                            failures.add(outcome.getThrowable().orElseGet(() -> new IllegalStateException("JUnit container failed")));
                        else if (outcome.getStatus() == TestExecutionResult.Status.ABORTED)
                            skippedTemplates(test, plan, skippedTemplates, invocations, outcome.getThrowable().map(RenderedFailure::original).orElse(null));
                    }
                });
                long count = summary.getSummary().getTestsFoundCount() + skippedTemplates.size();
                if (count == 0 && failures.isEmpty()) throw new IllegalStateException("Zero selected cases after JUnit execution");
                attempts.add(new Attempt(number, count, invocations, failures));
                invocations.forEach(invocation -> latest.put(invocation.uniqueId(), invocation));
                if (!failures.isEmpty()) containersPassed = false;
                var failed = invocations.stream().filter(invocation -> invocation.status() == TestExecutionResult.Status.FAILED).toList();
                if (number > retries || failed.isEmpty() || !failures.isEmpty()) break;
                selected = failed.stream().map(invocation -> (DiscoverySelector) selectUniqueId(invocation.uniqueId())).toList();
            }
        }
        return new Result(attempts, containersPassed && latest.values().stream().noneMatch(i -> i.status() == TestExecutionResult.Status.FAILED));
    }
    private static void skippedTemplates(TestIdentifier container, TestPlan plan, Set<String> skipped,
                                         List<Invocation> invocations, Throwable failure) {
        var candidates = new ArrayList<TestIdentifier>();
        candidates.add(container); candidates.addAll(plan.getDescendants(container));
        for (var candidate : candidates) {
            if (candidate.isContainer() && candidate.getSource().filter(MethodSource.class::isInstance).isPresent()
                    && plan.getDescendants(candidate).stream().noneMatch(TestIdentifier::isTest)
                    && skipped.add(candidate.getUniqueId())) {
                invocations.add(new Invocation(candidate.getUniqueId(), candidate.getDisplayName(), TestExecutionResult.Status.ABORTED, failure));
            }
        }
    }
    private static int policy(String name, int fallback, int minimum) {
        String value = System.getProperty("e2e." + name, System.getenv().getOrDefault("E2E_" + name.toUpperCase(Locale.ROOT).replace('.', '_'), Integer.toString(fallback)));
        try { int parsed = Integer.parseInt(value); if (parsed < minimum) throw new NumberFormatException(); return parsed; }
        catch (NumberFormatException failure) { throw new ConfigException("Invalid launcher " + name); }
    }
    /** Process boundary for CI: e.g. --class example.Checkout --tag smoke --retries 1. */
    public static void main(String[] args) {
        try {
            var builder = builder();
            for (int index = 0; index < args.length; index += 2) {
                if (index + 1 >= args.length) throw new IllegalArgumentException("Every launcher option requires a value");
                String value = args[index + 1];
                switch (args[index]) {
                    case "--class" -> builder.selectors(selectClass(value));
                    case "--method" -> builder.selectors(selectMethod(value));
                    case "--tag" -> builder.filters(TagFilter.includeTags(value));
                    case "--retries" -> builder.retries(Integer.parseInt(value));
                    case "--parallelism" -> builder.parallelism(Integer.parseInt(value));
                    default -> throw new IllegalArgumentException("Unknown launcher option");
                }
            }
            var result = builder.build().execute();
            System.out.println("E2E attempts: " + result.attempts().size() + "; successful: " + result.successful());
            System.exit(result.exitCode());
        } catch (RuntimeException failure) {
            System.err.println("E2E execution failed: " + dev.e2e.core.Privacy.process().redact(failure.getMessage()));
            System.exit(1);
        }
    }
}
