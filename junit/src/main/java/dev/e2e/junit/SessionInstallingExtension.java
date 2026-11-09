package dev.e2e.junit;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

import java.lang.reflect.Method;

/**
 * Shared base for driver-module JUnit extensions that lazily install a
 * {@link SessionFactory} into the in-flight {@link CaseContext} (web,
 * desktop). Handles the interception plumbing once:
 *
 * <ul>
 *   <li>{@code interceptTestMethod} — plain {@code @Test} invocations;</li>
 *   <li>{@code interceptTestTemplateMethod} — {@code @ParameterizedTest}/
 *       {@code @RepeatedTest} invocations (without this, template cases
 *       would reach {@code webSession()}/{@code desktopSession()} with no
 *       factory installed).</li>
 * </ul>
 *
 * <p>Installation happens inside the interceptor — after {@code @BeforeEach}
 * callbacks and before parameter resolution/test body — so it works
 * regardless of extension callback ordering, and an already-installed
 * factory (e.g. a custom one set in a test or {@code @BeforeEach}) is never
 * overwritten. Invocations without an E2E case context are a no-op.
 */
public abstract class SessionInstallingExtension implements InvocationInterceptor {

    private final SessionFactory factory;

    protected SessionInstallingExtension(SessionFactory factory) {
        if (factory == null) {
            throw new IllegalArgumentException("factory must not be null");
        }
        this.factory = factory;
    }

    /** The session factory installed into case contexts lacking one. */
    protected final SessionFactory factory() {
        return factory;
    }

    /** Whether {@code context} already has this module's session factory. */
    protected abstract boolean hasSessionFactory(CaseContext context);

    /** Installs {@code factory} on {@code context}. */
    protected abstract void installSessionFactory(CaseContext context,
                                                SessionFactory factory);

    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                     ReflectiveInvocationContext<Method> invocationContext,
                                     ExtensionContext extensionContext) throws Throwable {
        installIfAbsent(extensionContext);
        invocation.proceed();
    }

    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext,
                                            ExtensionContext extensionContext) throws Throwable {
        installIfAbsent(extensionContext);
        invocation.proceed();
    }

    private void installIfAbsent(ExtensionContext extensionContext) {
        E2eExtension.currentContext(extensionContext).ifPresent(context -> {
            if (!hasSessionFactory(context)) {
                installSessionFactory(context, factory);
            }
        });
    }
}
