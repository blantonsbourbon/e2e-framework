package dev.e2e.core.error;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class E2eErrorTest {

    @Test
    void everyTaxonomyKindHasAConcreteErrorType() {
        assertEquals(ErrorKind.CONFIG, new ConfigError("c").kind());
        assertEquals(ErrorKind.ENVIRONMENT, new EnvironmentError("e").kind());
        assertEquals(ErrorKind.LOCATOR_AMBIGUITY, new LocatorAmbiguityError("l1").kind());
        assertEquals(ErrorKind.LOCATOR_TIMEOUT, new LocatorTimeoutError("l2").kind());
        assertEquals(ErrorKind.DRIVER_PROTOCOL, new DriverProtocolError("d1").kind());
        assertEquals(ErrorKind.DRIVER_OPERATION, new DriverOperationError("d2").kind());
        assertEquals(ErrorKind.ASSERTION, new AssertionFailure("a").kind());
        assertEquals(ErrorKind.RESOURCE_CLEANUP, new ResourceCleanupError("r").kind());

        assertEquals(8, ErrorKind.values().length);
    }

    @Test
    void causePlatformCodeAndContextArePreserved() {
        RuntimeException cause = new RuntimeException("root");
        Map<String, String> context = Map.of("window", "Main", "attempt", "2");

        DriverProtocolError error = new DriverProtocolError(
                "protocol mismatch", cause, "PROTOCOL_VERSION", context);

        assertSame(cause, error.getCause());
        assertEquals("PROTOCOL_VERSION", error.platformErrorCode());
        assertEquals(context, error.context());
        assertEquals("protocol mismatch", error.getMessage());
        assertEquals(ErrorKind.DRIVER_PROTOCOL, error.kind());
    }

    @Test
    void contextIsCopiedAndUnmodifiable() {
        java.util.Map<String, String> mutable = new java.util.HashMap<>();
        mutable.put("k", "v");
        ConfigError error = new ConfigError("msg", null, null, mutable);

        mutable.put("k", "changed");
        mutable.put("extra", "x");

        assertEquals("v", error.context().get("k"));
        assertFalse(error.context().containsKey("extra"));
        assertThrows(UnsupportedOperationException.class,
                () -> error.context().put("z", "z"));
    }

    @Test
    void missingOptionalFieldsAreNullOrEmpty() {
        EnvironmentError error = new EnvironmentError("no binary");

        assertNull(error.getCause());
        assertNull(error.platformErrorCode());
        assertTrue(error.context().isEmpty());
    }

    @Test
    void resourceCleanupErrorAggregatesSuppressedFailures() {
        ResourceCleanupError aggregate = new ResourceCleanupError("cleanup failed");
        aggregate.addSuppressed(new RuntimeException("close a"));
        aggregate.addSuppressed(new RuntimeException("close b"));

        assertEquals(2, aggregate.getSuppressed().length);
    }
}
