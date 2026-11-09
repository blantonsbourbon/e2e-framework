package dev.e2e.allure;

import dev.e2e.core.scope.CaseScope;
import dev.e2e.junit.CaseContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * JUnit 5 extension that attaches an {@link AllureStepReporter} to every E2E
 * case scope, so business steps and evidence recorded through
 * {@link CaseContext}/{@link CaseScope} flow into the Allure report with no
 * annotation weaving and no changes to test code.
 *
 * <h2>Registration</h2>
 * The extension is service-registered
 * ({@code META-INF/services/org.junit.jupiter.api.extension.Extension}), so it
 * activates through JUnit extension auto-detection
 * ({@code junit.jupiter.extensions.autodetection.enabled=true}) — the same
 * mechanism {@code E2eExtension} uses. It is ordering-independent: it only
 * inspects resolved invocation arguments, which exist after parameter
 * resolution regardless of extension order.
 *
 * <h2>Mechanism</h2>
 * {@link InvocationInterceptor} callbacks ({@code interceptTestMethod},
 * {@code interceptTestTemplateMethod} for {@code @ParameterizedTest}, and the
 * {@code @BeforeEach}/{@code @AfterEach} variants) receive the fully resolved
 * arguments. Any {@link CaseContext} or {@link CaseScope} argument identifies
 * the attempt's scope; the reporter is attached once per scope (tracked in a
 * weak map so finished attempts are garbage-collected).
 *
 * <p>Cases that never inject {@code CaseContext}/{@code CaseScope} cannot
 * record steps anyway; their case-level result is still decorated by
 * {@link AllureCaseReporter}.
 */
public class AllureE2eExtension implements InvocationInterceptor {

    /** One reporter per live case scope; weak keys avoid leaking finished attempts. */
    private static final Map<CaseScope, AllureStepReporter> REPORTERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                    ReflectiveInvocationContext<Method> invocationContext,
                                    ExtensionContext extensionContext) throws Throwable {
        attachReporters(invocationContext);
        invocation.proceed();
    }

    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext,
                                            ExtensionContext extensionContext) throws Throwable {
        attachReporters(invocationContext);
        invocation.proceed();
    }

    @Override
    public void interceptBeforeEachMethod(Invocation<Void> invocation,
                                          ReflectiveInvocationContext<Method> invocationContext,
                                          ExtensionContext extensionContext) throws Throwable {
        attachReporters(invocationContext);
        invocation.proceed();
    }

    @Override
    public void interceptAfterEachMethod(Invocation<Void> invocation,
                                         ReflectiveInvocationContext<Method> invocationContext,
                                         ExtensionContext extensionContext) throws Throwable {
        attachReporters(invocationContext);
        invocation.proceed();
    }

    private static void attachReporters(ReflectiveInvocationContext<Method> invocationContext) {
        E2eAllure.install();
        List<Object> arguments = invocationContext.getArguments();
        if (arguments == null || arguments.isEmpty()) {
            return;
        }
        for (Object arg : arguments) {
            CaseScope scope = null;
            if (arg instanceof CaseContext context) {
                scope = context.scope();
            } else if (arg instanceof CaseScope caseScope) {
                scope = caseScope;
            }
            if (scope != null) {
                attach(scope);
            }
        }
    }

    private static void attach(CaseScope scope) {
        // WeakHashMap is not concurrent; guard the check-then-act so a scope
        // never gets two reporters (which would duplicate every step).
        synchronized (REPORTERS) {
            if (REPORTERS.containsKey(scope)) {
                return;
            }
            AllureStepReporter reporter = new AllureStepReporter();
            scope.addStepListener(reporter);
            REPORTERS.put(scope, reporter);
        }
    }
}
