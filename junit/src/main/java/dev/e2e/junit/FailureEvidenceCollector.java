package dev.e2e.junit;

import dev.e2e.core.step.Evidence;

import java.util.List;

/**
 * Shared best-effort failure-evidence collector used by the driver modules'
 * {@link FailureEvidenceHook} implementations (web, desktop).
 *
 * <p>Each artifact is captured independently: a failing supplier is recorded
 * in {@code problems} and never loses the artifacts already attached, and
 * capture errors can never mask the primary case failure. After all
 * artifacts were attempted, {@link #rethrowIfAny} aggregates the problems
 * into one {@link IllegalStateException} (suppressed chain) for the
 * extension to record as a diagnostic.
 */
public final class FailureEvidenceCollector {

    private FailureEvidenceCollector() {
    }

    /** Source of artifact bytes; may throw — the failure is collected. */
    @FunctionalInterface
    public interface ThrowingBytes {
        byte[] get() throws Exception;
    }

    /** Captures one artifact with the default {@code "other"} evidence kind. */
    public static void capture(CaseContext context, List<Throwable> problems,
                               String name, String mediaType,
                               ThrowingBytes supplier) {
        capture(context, problems, name, mediaType, "other", supplier);
    }

    /** Captures one artifact, best-effort, into the case's evidence list. */
    public static void capture(CaseContext context, List<Throwable> problems,
                               String name, String mediaType, String kind,
                               ThrowingBytes supplier) {
        try {
            context.attachEvidence(Evidence.of(name, mediaType, kind,
                    supplier.get(), false));
        } catch (Throwable t) {
            problems.add(t);
        }
    }

    /**
     * Throws an {@link IllegalStateException} aggregating every collected
     * capture problem (each as a suppressed cause), or returns normally when
     * {@code problems} is empty.
     */
    public static void rethrowIfAny(List<Throwable> problems, String owner) {
        if (problems.isEmpty()) {
            return;
        }
        IllegalStateException aggregate = new IllegalStateException(
                owner + " failure evidence partially captured ("
                        + problems.size() + " artifact(s) failed)");
        problems.forEach(aggregate::addSuppressed);
        throw aggregate;
    }
}
