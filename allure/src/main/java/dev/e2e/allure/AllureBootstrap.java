package dev.e2e.allure;

import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import org.junit.platform.launcher.LauncherSessionListener;
import org.junit.platform.launcher.LauncherSession;
import java.util.concurrent.atomic.AtomicInteger;

/** Installs the writer before JUnit constructs the official Allure execution listener. */
public final class AllureBootstrap implements LauncherSessionListener {
    private static final AllureLifecycle LIFECYCLE = new AllureLifecycle(new ShardResultsWriter());
    private static final AtomicInteger SESSIONS = new AtomicInteger();
    public AllureBootstrap() { Allure.setLifecycle(LIFECYCLE); }
    @Override public void launcherSessionOpened(LauncherSession session) { SESSIONS.incrementAndGet(); }
    @Override public void launcherSessionClosed(LauncherSession session) {
        if (SESSIONS.decrementAndGet() == 0) {
            ShardResultsWriter.clear();
            AllureCaseListener.STATES.clear();
        }
    }
}
