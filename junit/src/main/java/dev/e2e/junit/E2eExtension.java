package dev.e2e.junit;

import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.config.ConfigResolver;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ErrorKind;
import dev.e2e.core.scope.CaseScope;
import dev.e2e.core.session.DesktopSessionGuard;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.jupiter.api.extension.TestWatcher;
import org.opentest4j.TestAbortedException;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * JUnit 5 extension that turns each test method invocation into a managed E2E
 * case attempt.
 *
 * <p>Register via {@code @ExtendWith(E2eExtension.class)} on a test class or
 * method, or enable auto-detection
 * ({@code junit.jupiter.extensions.autodetection.enabled=true}) — the
 * extension is listed in {@code META-INF/services}.
 *
 * <h2>Lifecycle</h2>
 * <ol>
 *   <li><b>Init</b> ({@link BeforeEachCallback}): resolve the case ID,
 *       parameter key and per-case config overrides; freeze and validate the
 *       {@link E2eConfig} snapshot via core {@link ConfigResolver}; open the
 *       {@link CaseScope}; run explicitly-required environment gates
 *       (Desktop). Any failure here is recorded as an {@code INIT}-phase
 *       case failure and rethrown so JUnit fails the test attributably.</li>
 *   <li><b>Body</b>: the test (and its {@code @BeforeEach}/{@code @AfterEach})
 *       runs with an injectable {@link CaseContext}.</li>
 *   <li><b>Failure evidence</b> ({@link TestWatcher}): on failure, registered
 *       {@link FailureEvidenceHook}s run while sessions are still alive.</li>
 *   <li><b>Bounded cleanup</b>: {@link CaseScope#close()} releases all
 *       framework-owned resources under the cleanup budget — on success,
 *       failure and assumption-skip alike.</li>
 *   <li><b>Result completion</b>: a {@link CaseResult} with outcome, classified
 *       {@link ErrorKind}, failure phase and secondary diagnostics is emitted
 *       to {@link CaseResults} listeners.</li>
 * </ol>
 *
 * <p>JUnit's {@code TestWatcher} fires after {@code @AfterEach} and still fires
 * when init fails, which is why the whole post-body lifecycle lives there.
 * Per-attempt state is kept in the {@link ExtensionContext.Store} — the
 * extension instance itself is shared and holds no per-test fields.
 *
 * <h2>Selection conventions</h2>
 * Standard JUnit mechanisms apply unchanged: {@code @Tag}, class/method
 * selectors and {@code @ParameterizedTest} filtering all work through the
 * platform. Desktop dependency checks run only for cases that explicitly
 * require Desktop ({@code @E2eCase(requires = DESKTOP)} or
 * {@code @Tag("desktop")}); selecting such a case on an unsupported OS fails
 * the case instead of skipping to green.
 */
public class E2eExtension implements BeforeEachCallback, ParameterResolver, TestWatcher {

    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(E2eExtension.class);
    private static final String EXECUTION_KEY = "e2e.execution";
    private static final String DESKTOP_TAG = "desktop";

    /**
     * Cross-process desktop session guard, discovered via
     * {@link java.util.ServiceLoader} (the desktop module registers the real
     * file-lock mutex). {@code null} until first desktop case; a no-op when
     * no provider is on the classpath.
     */
    private static volatile DesktopSessionGuard sessionGuard;
    private static volatile boolean sessionGuardLoaded;

    // ---- init ----

    @Override
    public void beforeEach(ExtensionContext context) throws Exception {
        Method method = context.getRequiredTestMethod();
        E2eCase annotation = resolveAnnotation(context);
        String caseId = resolveCaseId(method, annotation);
        String paramKey = resolveParamKey(context);

        // The execution record exists before ANY init work so that even
        // override-parsing failures are attributable to this case.
        Execution execution = new Execution(caseId, paramKey,
                context.getDisplayName(), context.getUniqueId(),
                null, Instant.now());
        context.getStore(NAMESPACE).put(EXECUTION_KEY, execution);

        try {
            CaseOverrides overrides = parseOverrides(annotation, context);
            execution.overrides = overrides;

            // Freeze + validate the snapshot BEFORE any driver/session exists.
            E2eConfig config = ConfigResolver.standard().resolve(overrides);

            // Explicitly-required environment gates run before scope/driver
            // init; unselected requirements are never checked.
            if (hasRequirement(annotation, CaseRequirement.WEB)) {
                WebSupport.check(config);
            }
            if (requiresDesktop(context, annotation)) {
                DesktopSupport.check(config);
                // Cross-process desktop session mutex: held for the WHOLE
                // case lifecycle — acquired before any desktop session can
                // be created, released only after bounded cleanup. A second
                // JVM contending for the same interactive session waits up
                // to desktop.session-lock.timeout, then fails this case
                // during INIT instead of interleaving input (A12).
                execution.sessionLock = sessionGuard().acquireSession(config);
            }

            CaseScope scope = CaseScope.open(ConfigResolver.standard(), overrides);
            CaseContext caseContext = new CaseContext(caseId, paramKey,
                    context.getDisplayName(), context.getUniqueId(),
                    overrides, scope);
            execution.scope = scope;
            execution.context = caseContext;
        } catch (RuntimeException | Error failure) {
            // Init-phase failure: attributable to this case, still cleaned up
            // and completed by the TestWatcher path.
            execution.initFailure = failure;
            throw failure;
        }
    }

    // ---- parameter injection ----

    @Override
    public boolean supportsParameter(ParameterContext parameterContext,
                                     ExtensionContext extensionContext) {
        Class<?> type = parameterContext.getParameter().getType();
        return type == CaseContext.class || type == CaseScope.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext,
                                   ExtensionContext extensionContext) {
        Execution execution = execution(extensionContext);
        if (execution == null || execution.context == null) {
            throw new ParameterResolutionException(
                    "No E2E case context is available: case init did not "
                            + "complete for this invocation");
        }
        return parameterContext.getParameter().getType() == CaseContext.class
                ? execution.context
                : execution.scope;
    }

    // ---- outcome / lifecycle completion ----

    @Override
    public void testSuccessful(ExtensionContext context) {
        finish(context, CaseResult.Outcome.PASSED, null);
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        finish(context, CaseResult.Outcome.FAILED, cause);
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        finish(context, CaseResult.Outcome.SKIPPED, cause);
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        // Disabled tests never reach beforeEach; record a minimal skipped
        // result so reporting sees the full selected set.
        try {
            Method method = context.getTestMethod().orElse(null);
            E2eCase annotation = method == null ? null : method.getAnnotation(E2eCase.class);
            String caseId = method == null ? "<unknown>"
                    : (annotation != null && !annotation.id().isBlank()
                            ? annotation.id().trim() : method.getName());
            CaseResult result = new CaseResult(caseId, resolveParamKey(context),
                    context.getDisplayName(), context.getUniqueId(),
                    Attempts.current(),
                    CaseResult.Outcome.SKIPPED, null, null, null, List.of(),
                    Instant.now(), Instant.now());
            CaseResults.notify(result);
        } catch (RuntimeException ignored) {
            // Reporting must never break execution.
        }
    }

    /**
     * Runs failure evidence → bounded cleanup → result completion. Invoked by
     * every {@link TestWatcher} callback; idempotent per invocation.
     */
    private void finish(ExtensionContext context, CaseResult.Outcome outcome,
                        Throwable watcherFailure) {
        try {
            Execution execution = execution(context);
            if (execution == null) {
                return;
            }
            synchronized (execution) {
                if (execution.finished) {
                    return;
                }
                execution.finished = true;
            }

            Throwable primary = execution.initFailure;
            CaseResult.FailurePhase phase = null;
            if (primary != null) {
                // Init failed before/around scope creation: attributable INIT
                // failure regardless of what the watcher reported.
                outcome = CaseResult.Outcome.FAILED;
                phase = CaseResult.FailurePhase.INIT;
            } else if (outcome == CaseResult.Outcome.FAILED) {
                primary = watcherFailure;
                phase = primary == null ? null : CaseResult.FailurePhase.BODY;
            }

            List<Throwable> diagnostics = new ArrayList<>();

            // Failure/cancellation evidence while sessions/resources are
            // still alive. Aborted (cancelled/assumption-skipped) cases get
            // best-effort evidence too — the spec requires 尽力采证 on every
            // non-clean path before bounded cleanup.
            Throwable evidenceFailure = primary;
            if (evidenceFailure == null
                    && outcome == CaseResult.Outcome.SKIPPED) {
                evidenceFailure = watcherFailure;
            }
            if (evidenceFailure != null) {
                runFailureEvidenceHooks(execution, evidenceFailure, diagnostics);
            }

            // Bounded cleanup on every path: success, failure, assumption-skip.
            Throwable cleanupFailure = null;
            if (execution.scope != null) {
                try {
                    execution.scope.close();
                } catch (Throwable t) {
                    cleanupFailure = t;
                }
            }
            // Release the desktop session mutex only AFTER cleanup — no
            // desktop input may be in flight once the lock drops.
            if (execution.sessionLock != null) {
                try {
                    execution.sessionLock.close();
                } catch (Throwable t) {
                    if (cleanupFailure == null) {
                        cleanupFailure = t;
                    } else {
                        cleanupFailure.addSuppressed(t);
                    }
                }
            }
            if (cleanupFailure != null) {
                if (primary == null) {
                    // Cleanup-only failure: broken-equivalent, classified.
                    primary = cleanupFailure;
                    outcome = CaseResult.Outcome.FAILED;
                    phase = CaseResult.FailurePhase.CLEANUP;
                } else {
                    // Never mask the primary failure with cleanup problems.
                    diagnostics.add(cleanupFailure);
                }
            }

            ErrorKind kind = outcome == CaseResult.Outcome.FAILED
                    ? ErrorClassifier.classify(primary)
                    : null;
            CaseResult result = new CaseResult(execution.caseId, execution.paramKey,
                    execution.displayName, execution.uniqueId, Attempts.current(),
                    outcome, kind,
                    phase, primary, diagnostics, execution.startedAt, Instant.now());
            CaseResults.notify(result);
        } catch (Throwable ignored) {
            // Lifecycle completion must never mask the test outcome.
        }
    }

    private void runFailureEvidenceHooks(Execution execution, Throwable failure,
                                         List<Throwable> diagnostics) {
        List<FailureEvidenceHook> hooks = new ArrayList<>(
                FailureEvidenceHooks.all());
        if (execution.context != null) {
            hooks.addAll(execution.context.failureEvidenceHooks());
        }
        for (FailureEvidenceHook hook : hooks) {
            try {
                if (execution.context != null) {
                    hook.onFailure(execution.context, failure);
                }
            } catch (Throwable t) {
                diagnostics.add(t);
            }
        }
    }

    /**
     * Returns the {@link CaseContext} of the in-flight case attempt for the
     * given extension context, or empty when init has not produced one yet
     * (e.g. before {@link #beforeEach} ran or after init failure). Driver
     * modules use this from their own JUnit integration (e.g. an
     * {@code InvocationInterceptor}) to install session factories without
     * relying on extension callback ordering.
     */
    public static Optional<CaseContext> currentContext(ExtensionContext context) {
        Execution execution = execution(context);
        return execution == null ? Optional.empty()
                : Optional.ofNullable(execution.context);
    }

    // ---- case identity ----

    private static E2eCase resolveAnnotation(ExtensionContext context) {
        Optional<Method> method = context.getTestMethod();
        if (method.isPresent()) {
            E2eCase onMethod = method.get().getAnnotation(E2eCase.class);
            if (onMethod != null) {
                return onMethod;
            }
        }
        return context.getTestClass()
                .map(c -> c.getAnnotation(E2eCase.class))
                .orElse(null);
    }

    private static String resolveCaseId(Method method, E2eCase annotation) {
        if (annotation != null && !annotation.id().isBlank()) {
            return annotation.id().trim();
        }
        return method.getName();
    }

    /**
     * Parameter key for template invocations (parameterized/repeated tests).
     * JUnit gives each invocation a unique-ID suffix —
     * {@code [test-template-invocation:#n]} for {@code @ParameterizedTest}/
     * {@code @RepeatedTest} — and puts the rendered arguments into the
     * display name (e.g. {@code "[1] 1, 'x'"}). We strip a leading
     * {@code "[n] "} index prefix so the key stays argument-derived and
     * stable across runs.
     */
    private static String resolveParamKey(ExtensionContext context) {
        String uniqueId = context.getUniqueId();
        boolean templateInvocation = uniqueId.matches(
                ".*(\\[test-template-invocation:#\\d+\\]|\\]\\[\\d+\\])$");
        if (!templateInvocation) {
            return null;
        }
        String displayName = context.getDisplayName();
        String stripped = displayName.replaceFirst("^\\[\\d+\\]\\s*", "");
        return stripped.isBlank() ? displayName : stripped;
    }

    // ---- config overrides ----

    private static CaseOverrides parseOverrides(E2eCase annotation,
                                                ExtensionContext context) {
        if (annotation == null || annotation.config().length == 0) {
            return CaseOverrides.empty();
        }
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (String entry : annotation.config()) {
            int eq = entry == null ? -1 : entry.indexOf('=');
            if (eq <= 0) {
                throw new ConfigError(
                        "Malformed @E2eCase config entry (expected key=value): '"
                                + entry + "' on " + context.getDisplayName(),
                        null, Map.of("key", String.valueOf(entry)));
            }
            values.put(entry.substring(0, eq).trim(), entry.substring(eq + 1).trim());
        }
        return CaseOverrides.fromMap(values);
    }

    // ---- desktop requirement ----

    private static boolean requiresDesktop(ExtensionContext context,
                                           E2eCase annotation) {
        if (hasRequirement(annotation, CaseRequirement.DESKTOP)) {
            return true;
        }
        return hasTag(context, DESKTOP_TAG);
    }

    private static boolean hasRequirement(E2eCase annotation,
                                          CaseRequirement required) {
        if (annotation == null) {
            return false;
        }
        for (CaseRequirement r : annotation.requires()) {
            if (r == required) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasTag(ExtensionContext context, String tag) {
        Optional<Method> method = context.getTestMethod();
        if (method.isPresent()
                && method.get().isAnnotationPresent(Tag.class)
                && hasTagValue(method.get().getAnnotation(Tag.class), tag)) {
            return true;
        }
        Optional<Class<?>> testClass = context.getTestClass();
        return testClass.isPresent()
                && testClass.get().isAnnotationPresent(Tag.class)
                && hasTagValue(testClass.get().getAnnotation(Tag.class), tag);
    }

    private static boolean hasTagValue(Tag tag, String value) {
        return value.equals(tag.value());
    }

    // ---- desktop session guard ----

    private static DesktopSessionGuard sessionGuard() {
        DesktopSessionGuard guard = sessionGuard;
        if (guard == null && !sessionGuardLoaded) {
            synchronized (E2eExtension.class) {
                if (!sessionGuardLoaded) {
                    sessionGuardLoaded = true;
                    try {
                        for (DesktopSessionGuard provider : java.util.ServiceLoader
                                .load(DesktopSessionGuard.class)) {
                            sessionGuard = provider;
                            break;
                        }
                    } catch (Throwable ignored) {
                        // No usable provider: desktop cases still run; the
                        // driver-level session lock remains the backstop.
                    }
                }
                guard = sessionGuard;
            }
        }
        return guard == null ? DesktopSessionGuard.NOOP : guard;
    }

    // ---- per-invocation state ----

    private static Execution execution(ExtensionContext context) {
        return context.getStore(NAMESPACE).get(EXECUTION_KEY, Execution.class);
    }

    /** Per-attempt state; lives in the ExtensionContext.Store, not the extension. */
    private static final class Execution {
        final String caseId;
        final String paramKey;
        final String displayName;
        final String uniqueId;
        volatile CaseOverrides overrides;
        final Instant startedAt;
        volatile CaseScope scope;
        volatile CaseContext context;
        volatile AutoCloseable sessionLock;
        volatile Throwable initFailure;
        volatile boolean finished;

        Execution(String caseId, String paramKey, String displayName,
                  String uniqueId, CaseOverrides overrides, Instant startedAt) {
            this.caseId = caseId;
            this.paramKey = paramKey;
            this.displayName = displayName;
            this.uniqueId = uniqueId;
            this.overrides = overrides;
            this.startedAt = startedAt;
        }
    }
}
