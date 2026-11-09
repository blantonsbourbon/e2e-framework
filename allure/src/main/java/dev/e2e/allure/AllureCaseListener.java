package dev.e2e.allure;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import io.qameta.allure.Allure;
import io.qameta.allure.model.*;
import io.qameta.allure.util.ResultsUtils;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Enriches the official adapter's existing test; never schedules or writes another test. */
public final class AllureCaseListener implements CaseListener {
    static final Map<String, State> STATES = new ConcurrentHashMap<>();
    private static final ThreadLocal<Deque<State>> CURRENT = ThreadLocal.withInitial(ArrayDeque::new);

    @Override public void initialized(CaseContext context) {
        String uuid = uuid();
        var state = new State(uuid, context.config(), Privacy.from(context.config()));
        STATES.put(uuid, state);
        CURRENT.get().push(state);
        ShardResultsWriter.associate(uuid, state.directory);
    }
    @Override public void started(StepDescription step) {
        var state = current();
        var result = new StepResult().setName(step.name()).setParameters(new ArrayList<>(step.parameters().entrySet().stream()
            .filter(entry -> !state.sensitive.contains(entry.getKey().toLowerCase(Locale.ROOT)))
            .map(entry -> new Parameter().setName(entry.getKey()).setValue(entry.getValue())).toList()));
        state.steps.put(step.id(), result);
        Allure.getLifecycle().startStep(step.parentId() == null ? state.uuid : step.parentId(), step.id(), result);
    }
    @Override public void finished(StepDescription step, Throwable failure) {
        Allure.getLifecycle().updateStep(step.id(), result -> {
            result.setStatus(failure == null ? Status.PASSED : failure instanceof org.opentest4j.TestAbortedException
                ? Status.SKIPPED : ResultsUtils.getStatus(failure).orElse(Status.BROKEN));
            if (failure != null) ResultsUtils.getStatusDetails(failure).ifPresent(result::setStatusDetails);
        });
        Allure.getLifecycle().stopStep(step.id());
    }
    @Override public void attach(EvidenceDescription evidence) throws IOException {
        var state = current();
        if (!state.privacy.permits(evidence.mediaType())) return;
        var attachment = new Attachment().setName(state.privacy.redact(evidence.name())).setType(evidence.mediaType())
            .setSource(UUID.randomUUID() + "-attachment" + (evidence.extension().isBlank() ? "" : "." + evidence.extension().replaceFirst("^\\.", "")));
        if (evidence.stepId() == null) {
            Allure.getLifecycle().updateTestCase(state.uuid, result -> result.getAttachments().add(attachment));
        } else {
            var step = state.steps.get(evidence.stepId());
            if (step == null) throw new IllegalArgumentException("Unknown evidence step: " + evidence.stepId());
            // Retain the model reference: Allure removes finished steps from its active storage.
            step.getAttachments().add(attachment);
        }
        try (var input = Files.newInputStream(evidence.path())) { Allure.getLifecycle().writeAttachment(attachment.getSource(), input); }
    }
    @Override public void completed(CaseResult result) {
        var state = STATES.computeIfAbsent(uuid(), key -> new State(key, result.config(), result.privacy()));
        state.result = result;
        // Initialization can fail before initialized() established a reporting context.
        if (CURRENT.get().isEmpty() || CURRENT.get().peek() != state) CURRENT.get().push(state);
        ShardResultsWriter.associate(state.uuid, state.directory);
        if (result.failure() != null && result.failure().getSuppressed().length > 0) {
            var text = new StringWriter();
            for (var diagnostic : result.failure().getSuppressed()) diagnostic.printStackTrace(new PrintWriter(text));
            // Use an explicit case parent, even if a third-party runtime step is still active.
            var attachment = new Attachment().setName("Evidence and cleanup diagnostics").setType("text/plain")
                .setSource(UUID.randomUUID() + "-attachment.txt");
            Allure.getLifecycle().updateTestCase(state.uuid, test -> test.getAttachments().add(attachment));
            Allure.getLifecycle().writeAttachment(attachment.getSource(),
                new ByteArrayInputStream(text.toString().getBytes(StandardCharsets.UTF_8)));
        }
        if (!CURRENT.get().isEmpty() && CURRENT.get().peek() == state) CURRENT.get().pop();
        if (CURRENT.get().isEmpty()) CURRENT.remove();
    }
    static State current() {
        var stack = CURRENT.get();
        if (stack.isEmpty()) throw new IllegalStateException("No active E2E Allure case");
        return stack.peek();
    }
    static String uuid() {
        return Allure.getLifecycle().getCurrentTestCase().orElseThrow(
            () -> new IllegalStateException("Official Allure JUnit adapter is not active; keep JUnit listener auto-registration enabled"));
    }
    static Privacy currentPrivacy() {
        var stack = CURRENT.get();
        return stack.isEmpty() ? Privacy.process() : stack.peek().privacy;
    }
    static Path currentDirectory() {
        var stack = CURRENT.get();
        return stack.isEmpty() ? ShardResultsWriter.defaultDirectory() : stack.peek().directory;
    }
    static final class State {
        final String uuid;
        final CaseConfig config;
        final Path directory;
        final Set<String> sensitive = new HashSet<>();
        final Privacy privacy;
        final Map<String, StepResult> steps = new HashMap<>();
        final String shard = ShardResultsWriter.shard();
        final String node = System.getProperty("e2e.allure.node", System.getenv().getOrDefault("HOSTNAME", "unknown"));
        final String source = System.getProperty("e2e.allure.source", "junit");
        CaseResult result;
        State(String uuid, CaseConfig config, Privacy privacy) {
            this.uuid = uuid; this.config = config;
            this.privacy = privacy;
            directory = ShardResultsWriter.directory(config == null ? ShardResultsWriter.defaultBase() : config.get(ConfigKeys.RESULTS_DIRECTORY), shard);
            sensitive.addAll(privacy.parameterNames());
        }
        void apply(TestResult test) {
            if (result == null) return;
            // A later completion listener can fail after receiving an otherwise passed CaseResult.
            if (result.status() != CaseStatus.PASSED || test.getStatus() == null || test.getStatus() == Status.PASSED)
                test.setStatus(Status.valueOf(result.status().name()));
            if (result.failure() != null) ResultsUtils.getStatusDetails(result.failure()).ifPresent(test::setStatusDetails);
            String target = config == null ? "unknown" : config.get(ConfigKeys.RUN_TARGET).name();
            String browser = config == null || !config.get(ConfigKeys.RUN_TARGET).usesWeb() ? "none" : config.get(ConfigKeys.WEB_BROWSER).name();
            test.setTestCaseId(hash(result.caseId()));
            test.setHistoryId(hash(result.caseId(), result.parameterKey(), target, browser, platform()));
            label(test, "caseId", result.caseId()); label(test, "parameterKey", result.parameterKey());
            label(test, "attempt", Integer.toString(result.attempt())); label(test, "executionId", result.executionId().toString());
            label(test, "runId", ShardResultsWriter.RUN_ID); label(test, "shard", shard); label(test, "node", node); label(test, "source", source);
            label(test, "target", target); label(test, "browser", browser); label(test, "os", platform());
            result.runtimeFacts().forEach((name, value) -> label(test, "runtime." + name, value));
            if (result.failurePhase() != null) label(test, "failurePhase", result.failurePhase().name());
            test.getParameters().removeIf(parameter -> sensitive.contains(parameter.getName().toLowerCase(Locale.ROOT)));
            filter(test.getSteps());
        }
        void filter(List<StepResult> steps) {
            for (var step : steps) {
                step.getParameters().removeIf(parameter -> sensitive.contains(parameter.getName().toLowerCase(Locale.ROOT)));
                filter(step.getSteps());
            }
        }
    }
    private static String platform() {
        String os = System.getProperty("os.name", "unknown").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) return "windows";
        if (os.contains("linux")) return "linux";
        if (os.contains("mac") || os.contains("darwin")) return "macos";
        return os.replaceAll("[^a-z0-9]+", "-");
    }
    private static void label(TestResult test, String name, String value) {
        test.getLabels().removeIf(label -> label.getName().equals(name));
        test.getLabels().add(new Label().setName(name).setValue(value));
    }
    private static String hash(String... values) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var value : values) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) ':'); digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
