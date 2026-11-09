package dev.e2e.junit.fixtures;

import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cases for {@code E2eExecution} rerun verification: a flaky case that fails
 * only its first attempt, a permanently failing case, and a parameterized
 * case whose every invocation fails once then passes. Attempt awareness comes
 * from fixture-local state (same JVM across rerun rounds).
 */
@ExtendWith(E2eExtension.class)
public class RerunCases {

    public static final AtomicInteger FLAKY_ATTEMPTS = new AtomicInteger();
    public static final AtomicInteger ALWAYS_ATTEMPTS = new AtomicInteger();
    public static final Set<String> PARAM_SEEN = ConcurrentHashMap.newKeySet();

    public static void reset() {
        FLAKY_ATTEMPTS.set(0);
        ALWAYS_ATTEMPTS.set(0);
        PARAM_SEEN.clear();
    }

    @Test
    void flakyThenPassing() {
        if (FLAKY_ATTEMPTS.getAndIncrement() == 0) {
            throw new AssertionError("first attempt fails deliberately");
        }
    }

    @Test
    void alwaysFails() {
        ALWAYS_ATTEMPTS.incrementAndGet();
        throw new AssertionError("always fails deliberately");
    }

    @E2eCase(id = "rerun.param")
    @ParameterizedTest
    @ValueSource(strings = {"alpha", "beta"})
    void paramFlaky(String value) {
        // Each distinct parameter fails exactly its first attempt.
        if (PARAM_SEEN.add(value)) {
            throw new AssertionError("first attempt for " + value + " fails");
        }
    }
}
