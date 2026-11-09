package dev.e2e.core;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/** A monotonic deadline; nested work can shorten, but never extend, its parent. */
public final class TimeoutBudget {
    private final LongSupplier nanoClock;
    private final long started;
    private final long capNanos;
    private final TimeoutBudget parent;
    private TimeoutBudget(Duration cap, LongSupplier nanoClock, TimeoutBudget parent) {
        Objects.requireNonNull(cap);
        if (cap.isZero() || cap.isNegative()) throw new IllegalArgumentException("Budget must be positive");
        this.capNanos = cap.toNanos();
        this.nanoClock = Objects.requireNonNull(nanoClock);
        this.started = nanoClock.getAsLong();
        this.parent = parent;
    }
    public static TimeoutBudget start(Duration cap) { return start(cap, System::nanoTime); }
    /** Clock injection supports deterministic consumers and monotonic time sources. */
    public static TimeoutBudget start(Duration cap, LongSupplier nanoClock) { return new TimeoutBudget(cap, nanoClock, null); }
    public TimeoutBudget nested(Duration cap) { return new TimeoutBudget(cap, nanoClock, this); }
    public Duration remaining() { return Duration.ofNanos(remainingAt(nanoClock.getAsLong())); }
    private long remainingAt(long now) {
        long elapsed = now - started;
        long own = elapsed < 0 || elapsed >= capNanos ? 0 : capNanos - elapsed;
        return parent == null ? own : Math.min(own, parent.remainingAt(now));
    }
    public boolean expired() { return remaining().isZero(); }
    /** Returns a positive remaining duration or fails; zero must never mean an unlimited driver timeout. */
    public Duration requireRemaining(String operation) {
        Duration remaining = remaining();
        if (remaining.isZero()) throw new LocatorTimeoutException("Timeout budget exhausted", null,
            "BUDGET_EXHAUSTED", Map.of("operation", operation));
        return remaining;
    }
}
