package dev.e2e.core.budget;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

class TimeoutBudgetTest {

    @Test
    void childTakesMinOfRemainingParentBudgetAndOwnCap() {
        TimeoutBudget parent = TimeoutBudget.bounded(Duration.ofSeconds(10));
        Duration parentRemaining = parent.remaining();
        TimeoutBudget child = parent.child(Duration.ofMillis(50));

        assertTrue(child.remaining().compareTo(Duration.ofMillis(50)) <= 0);
        assertTrue(child.remaining().compareTo(parentRemaining) <= 0);
        assertEquals(Duration.ofMillis(50), child.cap());
    }

    @Test
    void childNeverResetsTheTotalBudget() throws InterruptedException {
        TimeoutBudget parent = TimeoutBudget.bounded(Duration.ofMillis(120));
        parent.await(Duration.ofMillis(80));

        // Capture before the child exists: remaining() only shrinks, so this
        // comparison is race-free.
        Duration parentRemaining = parent.remaining();
        TimeoutBudget child = parent.child(Duration.ofSeconds(30));

        // The child must inherit the parent's nearly-spent deadline, not a fresh 30s.
        assertTrue(child.remaining().compareTo(Duration.ofMillis(120)) < 0);
        assertTrue(child.remaining().compareTo(parentRemaining) <= 0);
        assertTrue(child.remaining().compareTo(Duration.ofMillis(80)) < 0);
    }

    @Test
    void grandchildCannotExceedAncestorDeadline() {
        TimeoutBudget caseBudget = TimeoutBudget.bounded(Duration.ofMillis(200));
        Duration caseRemaining = caseBudget.remaining();
        TimeoutBudget action = caseBudget.child(Duration.ofSeconds(60));
        TimeoutBudget nested = action.child(Duration.ofSeconds(60));

        assertTrue(nested.remaining().compareTo(caseRemaining) <= 0);
        assertTrue(nested.remaining().compareTo(Duration.ofMillis(200)) <= 0);
    }

    @Test
    void expiredBudgetFailsCheckActive() throws InterruptedException {
        TimeoutBudget budget = TimeoutBudget.bounded(Duration.ofMillis(20));
        budget.await(Duration.ofSeconds(5)); // sleeps only the ~20ms remaining
        Thread.sleep(5); // ensure the deadline has fully passed

        assertTrue(budget.expired());
        BudgetExceededException error = assertThrows(BudgetExceededException.class,
                budget::checkActive);
        assertEquals(Duration.ofMillis(20), error.budget());
    }

    @Test
    void awaitNeverSleepsBeyondTheBudget() throws InterruptedException {
        TimeoutBudget budget = TimeoutBudget.bounded(Duration.ofMillis(80));
        long start = System.nanoTime();

        budget.await(Duration.ofSeconds(30));

        long elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        assertTrue(elapsedMillis < 10_000, "await slept " + elapsedMillis + "ms");
        assertTrue(elapsedMillis >= 70, "await returned too early: " + elapsedMillis + "ms");
    }

    @Test
    void callRunsTaskAndChecksBudgetAroundIt() throws Exception {
        TimeoutBudget budget = TimeoutBudget.bounded(Duration.ofSeconds(5));

        String result = assertDoesNotThrow(() -> budget.call(() -> "ok"));
        assertEquals("ok", result);
    }

    @Test
    void callPropagatesTaskFailureAndChecksExpiredBudget() throws InterruptedException {
        TimeoutBudget budget = TimeoutBudget.bounded(Duration.ofSeconds(5));

        RuntimeException boom = new RuntimeException("boom");
        Exception thrown = assertThrows(Exception.class,
                () -> budget.call((Callable<Object>) () -> { throw boom; }));
        assertSame(boom, thrown);

        TimeoutBudget expired = TimeoutBudget.bounded(Duration.ofNanos(1));
        Thread.sleep(2);
        assertThrows(BudgetExceededException.class,
                () -> expired.call(() -> "never"));
    }

    @Test
    void invalidCapsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> TimeoutBudget.bounded(null));
        assertThrows(IllegalArgumentException.class,
                () -> TimeoutBudget.bounded(Duration.ofMillis(-1)));
        assertThrows(IllegalArgumentException.class,
                () -> TimeoutBudget.bounded(Duration.ofMillis(10)).child(null));
    }
}
