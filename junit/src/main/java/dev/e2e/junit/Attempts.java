package dev.e2e.junit;

/**
 * JVM-wide current rerun-attempt ordinal, maintained by {@link E2eExecution}
 * around each launcher round. {@link E2eExtension} stamps it into every
 * emitted {@link CaseResult#attempt()}.
 *
 * <p>A plain volatile (not a thread-local) is correct here: rerun rounds are
 * strictly sequential — {@link E2eExecution} sets the ordinal, runs the whole
 * launcher execution to completion, then either increments it or restores
 * {@code 1}. Every test executing inside a round belongs to that round,
 * including tests on JUnit parallel worker threads.
 */
final class Attempts {

    private static volatile int current = 1;

    private Attempts() {
    }

    static int current() {
        return current;
    }

    static void set(int attempt) {
        current = Math.max(1, attempt);
    }
}
