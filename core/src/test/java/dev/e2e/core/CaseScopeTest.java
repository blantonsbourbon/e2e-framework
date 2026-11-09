package dev.e2e.core;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class CaseScopeTest {
    @Test void cleanupGetsOneIndependentBoundedBudgetAfterCaseExpiryOrCancellation() {
        AtomicLong time = new AtomicLong();
        CaseConfig config = CaseConfig.resolve(Map.of("timeout.case", "1000", "timeout.cleanup", "500"), new Properties(), Map.of(), Map.of());
        CaseScope scope = new CaseScope("case-1", "parameter-1", 1, config, time::get);
        time.set(Duration.ofSeconds(2).toNanos());
        scope.cancel();
        assertThrows(DriverOperationException.class, scope::checkActive);
        TimeoutBudget cleanup = scope.beginCleanup();
        assertEquals(Duration.ofMillis(500), cleanup.remaining());
        time.addAndGet(Duration.ofMillis(400).toNanos());
        assertSame(cleanup, scope.beginCleanup());
        assertEquals(Duration.ofMillis(100), cleanup.remaining());
        time.addAndGet(Duration.ofMillis(100).toNanos());
        assertTrue(cleanup.expired());
    }
    @Test void lazilyCreatesCaseLocalServicesAndKeepsExplicitResourceOwnership() {
        CaseScope first = new CaseScope("one", CaseConfig.defaults());
        CaseScope second = new CaseScope("two", CaseConfig.defaults());
        StringBuilder service = first.getOrCreate(StringBuilder.class, StringBuilder::new);
        assertSame(service, first.getOrCreate(StringBuilder.class, () -> { throw new AssertionError("duplicate"); }));
        assertNotSame(service, second.getOrCreate(StringBuilder.class, StringBuilder::new));
        first.registerResource(new ResourceRegistration("attached-app", Ownership.USER_PROVIDED, budget -> {}));
        assertEquals(Ownership.USER_PROVIDED, first.resources().get(0).ownership());
        assertThrows(UnsupportedOperationException.class, () -> first.resources().clear());
        first.beginCleanup();
        assertThrows(DriverOperationException.class, () -> first.getOrCreate(String.class, () -> "late"));
    }
    @Test void resourcesCreatedAtTheDeadlineCanStillBeRegisteredForCleanup() {
        AtomicLong time = new AtomicLong();
        CaseScope scope = new CaseScope("late-init", "", 1, CaseConfig.defaults(), time::get);
        time.set(Duration.ofMinutes(3).toNanos());
        scope.registerResource(new ResourceRegistration("initialized-driver", Ownership.FRAMEWORK_OWNED, budget -> {}));
        assertEquals(1, scope.resources().size());
        scope.beginCleanup();
        assertThrows(DriverOperationException.class, () -> scope.registerResource(new ResourceRegistration("too-late", Ownership.FRAMEWORK_OWNED, budget -> {})));
    }
    @Test void runtimeFactsAreCaseLocalOwnerWrittenSnapshotsThatSurviveCleanup() throws Exception {
        var scope = new CaseScope("runtime", CaseConfig.defaults());
        scope.recordRuntimeFact("browser.version", "130.4.2");
        var snapshot = scope.runtimeFacts();
        scope.recordRuntimeFact("desktop.protocol.version", "2.6");
        assertFalse(snapshot.containsKey("desktop.protocol.version"), "Earlier snapshots must not change");
        assertThrows(UnsupportedOperationException.class, () -> snapshot.put("browser.version", "mutated"));
        var rejected = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var other = new Thread(() -> {
            try { scope.recordRuntimeFact("browser.version", "wrong thread"); }
            catch (Throwable failure) { rejected.set(failure); }
        });
        other.start(); other.join();
        assertInstanceOf(DriverOperationException.class, rejected.get());
        scope.beginCleanup();
        assertEquals("130.4.2", scope.runtimeFacts().get("browser.version"));
        assertEquals("2.6", scope.runtimeFacts().get("desktop.protocol.version"));
        assertFalse(new CaseScope("other", CaseConfig.defaults()).runtimeFacts().containsKey("browser.version"));
    }
    @Test void scopeRejectsCrossThreadDriverAccess() throws Exception {
        CaseScope scope = new CaseScope("thread-bound", CaseConfig.defaults());
        java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
        Thread other = new Thread(() -> {
            try { scope.checkActive(); } catch (Throwable failure) { error.set(failure); }
        });
        other.start(); other.join();
        assertInstanceOf(DriverOperationException.class, error.get());
    }
}
