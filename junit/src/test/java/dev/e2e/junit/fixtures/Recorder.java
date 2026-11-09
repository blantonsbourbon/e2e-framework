package dev.e2e.junit.fixtures;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Shared recorders for fixture cases. Fixtures run inside the same JVM via
 * the JUnit Platform launcher, so runner tests can observe what the cases
 * did through these static lists.
 */
public final class Recorder {

    private Recorder() {
    }

    /** Ordered lifecycle markers ("init", "body", "evidence", "cleanup", ...). */
    public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    /** Names of framework-owned resources that were actually closed. */
    public static final List<String> CLOSED_RESOURCES = new CopyOnWriteArrayList<>();

    /** Body-execution flags for cases whose body must NOT run on init failure. */
    public static volatile boolean BODY_RAN;

    public static void reset() {
        EVENTS.clear();
        CLOSED_RESOURCES.clear();
        BODY_RAN = false;
    }

    /** AutoCloseable that records its closure. */
    public static AutoCloseable recordingCloseable(String name) {
        return () -> {
            CLOSED_RESOURCES.add(name);
            EVENTS.add("cleanup:" + name);
        };
    }

    /** AutoCloseable whose close always fails. */
    public static AutoCloseable failingCloseable(String name) {
        return () -> {
            CLOSED_RESOURCES.add(name);
            throw new IllegalStateException("close failed for " + name);
        };
    }
}
