package dev.e2e.core.resource;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.ErrorKind;
import dev.e2e.core.error.ResourceCleanupError;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResourceLedgerTest {

    private static TimeoutBudget budget() {
        return TimeoutBudget.bounded(Duration.ofSeconds(5));
    }

    @Test
    void recordsDistinguishFrameworkOwnedFromUserProvided() {
        ResourceLedger ledger = new ResourceLedger();

        ledger.registerFrameworkOwned("browser", "chromium-1", () -> { });
        ledger.registerUserProvided("application", "notepad.exe");

        List<ResourceRecord> records = ledger.snapshot();
        assertEquals(2, records.size());

        ResourceRecord owned = records.get(0);
        assertEquals(Ownership.FRAMEWORK_OWNED, owned.ownership());
        assertTrue(owned.frameworkOwned());
        assertEquals("browser", owned.kind());
        assertEquals("chromium-1", owned.name());

        ResourceRecord user = records.get(1);
        assertEquals(Ownership.USER_PROVIDED, user.ownership());
        assertFalse(user.frameworkOwned());
    }

    @Test
    void closeAllOnlyClosesFrameworkOwnedResources() {
        ResourceLedger ledger = new ResourceLedger();
        AtomicInteger ownedClosed = new AtomicInteger();
        AtomicInteger userClosed = new AtomicInteger();

        ledger.registerFrameworkOwned("browser", "b1", ownedClosed::incrementAndGet);
        ledger.registerUserProvided("app", "external",
                (AutoCloseable) userClosed::incrementAndGet);

        ledger.closeAll(budget());

        assertEquals(1, ownedClosed.get());
        assertEquals(0, userClosed.get(), "user-provided resources must never be auto-closed");
    }

    @Test
    void closeAllContinuesPastFailuresAndAggregatesThem() {
        ResourceLedger ledger = new ResourceLedger();
        AtomicInteger secondClosed = new AtomicInteger();

        ledger.registerFrameworkOwned("a", "first", () -> { throw new Exception("close a"); });
        ledger.registerFrameworkOwned("b", "second", secondClosed::incrementAndGet);

        ResourceCleanupError error = assertThrows(ResourceCleanupError.class,
                () -> ledger.closeAll(budget()));

        assertEquals(ErrorKind.RESOURCE_CLEANUP, error.kind());
        assertEquals(1, error.getSuppressed().length);
        assertEquals(1, secondClosed.get(), "cleanup must continue after a failure");
    }

    @Test
    void closeAllIsBoundedByTheGivenBudget() {
        ResourceLedger ledger = new ResourceLedger();
        AtomicInteger closed = new AtomicInteger();
        ledger.registerFrameworkOwned("browser", "b1", closed::incrementAndGet);

        // An already-expired budget must prevent any close work.
        TimeoutBudget expired = TimeoutBudget.bounded(Duration.ofNanos(1));
        try {
            Thread.sleep(2);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        assertThrows(ResourceCleanupError.class, () -> ledger.closeAll(expired));
        assertEquals(0, closed.get());
    }

    @Test
    void userProvidedResourcesWithoutCloseableAreIgnoredOnCleanup() {
        ResourceLedger ledger = new ResourceLedger();
        ledger.registerUserProvided("app", "calc.exe");

        assertDoesNotThrow(() -> ledger.closeAll(budget()));
        assertEquals(1, ledger.snapshot().size(), "records are kept for reporting");
    }

    @Test
    void closedFrameworkResourcesAreRemovedFromTheLedger() {
        ResourceLedger ledger = new ResourceLedger();
        ledger.registerFrameworkOwned("browser", "b1", () -> { });
        ledger.registerUserProvided("app", "external");

        ledger.closeAll(budget());

        List<ResourceRecord> remaining = ledger.snapshot();
        assertEquals(1, remaining.size());
        assertEquals(Ownership.USER_PROVIDED, remaining.get(0).ownership());
    }
}
