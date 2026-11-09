package dev.e2e.core;

import java.util.List;

/** Shared bounded evidence boundary: collect independent diagnostics without hiding other items. */
public final class EvidenceCapture {
    private EvidenceCapture() {}
    @FunctionalInterface public interface Capture { void run() throws Exception; }
    public static void attempt(List<Throwable> failures, TimeoutBudget budget, String operation, Capture capture) {
        try {
            budget.requireRemaining(operation);
            capture.run();
            budget.requireRemaining(operation);
        } catch (Exception | Error failure) { failures.add(failure); }
    }
}
