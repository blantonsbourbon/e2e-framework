package dev.e2e.core;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class TimeoutBudgetTest {
    @Test void nestedCallsShareTheParentDeadlineEvenWhenOwnCapIsLonger() {
        AtomicLong time = new AtomicLong();
        TimeoutBudget parent = TimeoutBudget.start(Duration.ofSeconds(10), time::get);
        time.set(Duration.ofSeconds(7).toNanos());
        TimeoutBudget action = parent.nested(Duration.ofSeconds(8));
        assertEquals(Duration.ofSeconds(3), action.remaining());
        TimeoutBudget shorter = action.nested(Duration.ofMillis(500));
        time.addAndGet(Duration.ofMillis(500).toNanos());
        assertTrue(shorter.expired());
        assertEquals(Duration.ofMillis(2500), action.remaining());
        time.set(Duration.ofSeconds(10).toNanos());
        assertTrue(action.expired());
        assertThrows(LocatorTimeoutException.class, () -> action.requireRemaining("click"));
        assertEquals(Duration.ZERO, parent.nested(Duration.ofSeconds(2)).remaining());
    }
    @Test void monotonicClockWrapDoesNotExtendTheBudget() {
        AtomicLong time = new AtomicLong(Long.MAX_VALUE - 10);
        TimeoutBudget budget = TimeoutBudget.start(Duration.ofNanos(20), time::get);
        time.addAndGet(15);
        assertEquals(Duration.ofNanos(5), budget.remaining());
        time.addAndGet(5);
        assertTrue(budget.expired());
    }
}
