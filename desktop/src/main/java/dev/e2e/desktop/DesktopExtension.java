package dev.e2e.desktop;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.FailureEvidenceHooks;
import dev.e2e.junit.SessionFactory;
import dev.e2e.junit.SessionInstallingExtension;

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
 * desktop session mutex, the CLI client and the case-nested timeout budgets
 * are all handled inside {@link DesktopSession#open(dev.e2e.core.config.E2eConfig,
 * dev.e2e.core.budget.TimeoutBudgets)}. The session is registered
 * framework-owned, so bounded cleanup releases owned apps, the client and
 * the session lock on every outcome. Installation covers both plain and
 * template ({@code @ParameterizedTest}) invocations via the shared
 * {@link SessionInstallingExtension} base.
 *
 * <p>Requires {@code drivers.agent-desktop.path} (and optionally
 * {@code drivers.agent-desktop.state-dir}, {@code drivers.agent-desktop.version},
 * {@code drivers.agent-desktop.protocol-versions},
 * {@code desktop.foreground-input}, {@code desktop.session-lock.*},
 * {@code app.path}/{@code app.args}/{@code app.attach-existing}/
 * {@code window.title}/{@code window.app-name}) to be configured through the
 * standard config layers before the first {@code desktopSession()} call.
 * Cases that explicitly require Desktop ({@code @E2eCase(requires = DESKTOP)}
 * or {@code @Tag("desktop")}) additionally pass through
 * {@code DesktopSupport} preflight during init.
 */
public class DesktopExtension extends SessionInstallingExtension {

    static {
        // Cross-cutting failure capture (action summary, driver stderr tail,
        // last UIA snapshots) for every failed case in this JVM. The hook is
        // a no-op for cases without a live desktop session.
        FailureEvidenceHooks.add(DesktopFailureEvidence.INSTANCE);
    }

    /** Auto-detected/default constructor: sessions from the case config. */
    public DesktopExtension() {
        this(DesktopSession.junitSessionFactory());
    }

    /** Extension bound to a specific session factory (tests/custom setups). */
    public DesktopExtension(SessionFactory factory) {
        super(factory);
    }

    @Override
    protected boolean hasSessionFactory(CaseContext context) {
        return context.hasDesktopSessionFactory();
    }

    @Override
    protected void installSessionFactory(CaseContext context,
                                         SessionFactory factory) {
        context.installDesktopSessionFactory(factory);
    }
}
