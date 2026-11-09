package dev.e2e.junit;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Global registry of {@link CaseResultListener}s notified for every completed
 * case attempt. Until the Allure module supplies the real recorder, this is
 * how consumers (and the framework's own tests) observe outcomes.
 */
public final class CaseResults {

    private static final List<CaseResultListener> LISTENERS = new CopyOnWriteArrayList<>();

    private CaseResults() {
    }

    public static void addListener(CaseResultListener listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(CaseResultListener listener) {
        LISTENERS.remove(listener);
    }

    /** Removes all listeners; intended for test isolation. */
    public static void clear() {
        LISTENERS.clear();
    }

    static void notify(CaseResult result) {
        for (CaseResultListener listener : LISTENERS) {
            try {
                listener.onCaseResult(result);
            } catch (RuntimeException ignored) {
                // Reporting must never mask the test outcome.
            }
        }
    }
}
