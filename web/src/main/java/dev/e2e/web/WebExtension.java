package dev.e2e.web;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import dev.e2e.junit.FailureEvidenceHooks;
import dev.e2e.junit.SessionFactory;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

import java.lang.reflect.Method;
import java.nio.file.Path;

/**
 * JUnit integration that auto-installs a {@link WebSessionFactory} into every
 * E2E case's {@link CaseContext}, so {@code @E2eCase} tests can call
 * {@code context.webSession()} (cast to {@link WebSession}) without manual
 * wiring.
 *
 * <p>Registration: declare {@code @ExtendWith({E2eExtension.class,
 * WebExtension.class})} on the test class, or enable JUnit extension
 * auto-detection ({@code junit.jupiter.extensions.autodetection.enabled=true})
 * — this extension is listed in {@code META-INF/services} and is a no-op for
 * invocations that have no E2E case context.
 *
 * <p>The factory is installed inside {@link #interceptTestMethod} — after
 * {@code @BeforeEach} callbacks and before parameter resolution/test body —
 * so it works regardless of extension callback ordering. An already-installed
 * web session factory (e.g. a custom one set in a test or {@code @BeforeEach})
 * is never overwritten.
 *
 * <p>Storage state for the auto-installed factory can be supplied globally via
 * the {@code e2e.web.storage-state} system property or the
 * {@code E2E_WEB_STORAGE_STATE} environment variable (path to a Playwright
 * storage-state JSON file, loaded read-only per case). For per-case storage
 * state, install {@code new WebSessionFactory(path)} explicitly before the
 * first {@code webSession()} call.
 */
public class WebExtension implements InvocationInterceptor {

    static {
        // Cross-cutting failure capture (screenshot, page URL, console/page
        // errors) for every failed case in this JVM. The hook is a no-op for
        // cases without a live web session.
        FailureEvidenceHooks.add(WebFailureEvidence.INSTANCE);
    }

    private final SessionFactory factory;

    /** Auto-detected/default constructor: storage state from sysprop/env. */
    public WebExtension() {
        this(defaultFactory());
    }

    /** Extension bound to a specific session factory. */
    public WebExtension(SessionFactory factory) {
        if (factory == null) {
            throw new IllegalArgumentException("factory must not be null");
        }
        this.factory = factory;
    }

    private static SessionFactory defaultFactory() {
        String configured = System.getProperty("e2e.web.storage-state");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("E2E_WEB_STORAGE_STATE");
        }
        return configured == null || configured.isBlank()
                ? new WebSessionFactory()
                : new WebSessionFactory(Path.of(configured.trim()));
    }

    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                     ReflectiveInvocationContext<Method> invocationContext,
                                     ExtensionContext extensionContext) throws Throwable {
        E2eExtension.currentContext(extensionContext).ifPresent(context -> {
            if (!context.hasWebSessionFactory()) {
                context.installWebSessionFactory(factory);
            }
        });
        invocation.proceed();
    }
}
