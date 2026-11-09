package dev.e2e.junit;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Global registry of {@link FailureEvidenceHook}s consulted for every failed
 * case, in addition to hooks registered per-context via
 * {@link CaseContext#addFailureEvidenceHook(FailureEvidenceHook)}. Driver
 * modules use this to install cross-cutting capture (screenshots, traces,
 * UIA snapshots) without touching user test code.
 *
 * <p> Primarily a framework seam; clearing is intended for tests.
 */
public final class FailureEvidenceHooks {

    private static final List<FailureEvidenceHook> HOOKS = new CopyOnWriteArrayList<>();

    private FailureEvidenceHooks() {
    }

    public static void add(FailureEvidenceHook hook) {
        if (hook != null) {
            HOOKS.add(hook);
        }
    }

    public static void remove(FailureEvidenceHook hook) {
        HOOKS.remove(hook);
    }

    /** Removes all registered hooks; intended for test isolation. */
    public static void clear() {
        HOOKS.clear();
    }

    static List<FailureEvidenceHook> all() {
        return HOOKS;
    }
}
