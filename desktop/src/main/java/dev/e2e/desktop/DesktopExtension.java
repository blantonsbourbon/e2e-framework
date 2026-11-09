package dev.e2e.desktop;

import dev.e2e.core.scope.CaseScope;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import dev.e2e.junit.FailureEvidenceHooks;
import dev.e2e.junit.SessionFactory;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

import java.lang.reflect.Method;

/**
 * JUnit integration that auto-installs the {@link DesktopSession} factory
 * into every E2E case's {@link CaseContext}, so {@code @E2eCase} tests can
 * call {@code context.desktopSession()} (cast to {@link DesktopSession})
 * without manual wiring — the desktop counterpart of
 * {@code dev.e2e.web.WebExtension}.
 *
 * <p>Registration: declare
 * {@code @ExtendWith({E2eExtension.class, DesktopExtension.class})} on the
 * test class, or enable JUnit extension auto-detection
 * ({@code junit.jupiter.extensions.autodetection.enabled=true}) — this
 * extension is listed in {@code META-INF/services} and is a no-op for
 * invocations that have no E2E case context.
 *
 * <p>The factory creates one {@link DesktopSession} per case attempt from
 * the frozen {@code E2eConfig} snapshot: preflight, the cross-process
 * desktop session mutex and the CLI client are all handled inside
 * {@link DesktopSession#open(dev.e2e.core.config.E2eConfig)}. The session is
 * registered framework-owned, so bounded cleanup releases owned apps, the
 * client and the session lock on every outcome.
 *
 * <p>Requires {@code drivers.agent-desktop.path} (and optionally
 * {@code drivers.agent-desktop.state-dir}, {@code desktop.foreground-input},
 * {@code desktop.session-lock.*}) to be configured through the standard
 * config layers before the first {@code desktopSession()} call. Cases that
 * explicitly require Desktop ({@code @E2eCase(requires = DESKTOP)} or
 * {@code @Tag("desktop")}) additionally pass through
 * {@code DesktopSupport} preflight during init.
 */
public class DesktopExtension implements InvocationInterceptor {

    static {
        // Cross-cutting failure capture (action summary, driver stderr tail,
        // last UIA snapshots) for every failed case in this JVM. The hook is
        // a no-op for cases without a live desktop session.
        FailureEvidenceHooks.add(DesktopFailureEvidence.INSTANCE);
    }

    private final SessionFactory factory;

    /** Auto-detected/default constructor: sessions from the case config. */
    public DesktopExtension() {
        this(DesktopSession.junitSessionFactory());
    }

    /** Extension bound to a specific session factory (tests/custom setups). */
    public DesktopExtension(SessionFactory factory) {
        if (factory == null) {
            throw new IllegalArgumentException("factory must not be null");
        }
        this.factory = factory;
    }

    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                     ReflectiveInvocationContext<Method> invocationContext,
                                     ExtensionContext extensionContext) throws Throwable {
        E2eExtension.currentContext(extensionContext).ifPresent(context -> {
            if (!context.hasDesktopSessionFactory()) {
                context.installDesktopSessionFactory(factory);
            }
        });
        invocation.proceed();
    }

    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext,
                                            ExtensionContext extensionContext) throws Throwable {
        E2eExtension.currentContext(extensionContext).ifPresent(context -> {
            if (!context.hasDesktopSessionFactory()) {
                context.installDesktopSessionFactory(factory);
            }
        });
        invocation.proceed();
    }
}
