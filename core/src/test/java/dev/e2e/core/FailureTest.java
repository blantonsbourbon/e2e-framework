package dev.e2e.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FailureTest {
    @Test void exposesEveryCategoryWithoutLosingOriginalDiagnostics() {
        Throwable cause = new IllegalStateException("native failure");
        Map<String,String> context = new HashMap<>(Map.of("window", "123"));
        List<FrameworkFailure> errors = List.of(
            new ConfigException("invalid", cause, "CONFIG", context),
            new EnvironmentException("unavailable", cause, "ENV", context),
            new LocatorAmbiguityException("ambiguous", cause, "MANY", context),
            new LocatorTimeoutException("timeout", cause, "TIME", context),
            new DriverProtocolException("protocol", cause, "PROTO", context),
            new DriverOperationException("operation", cause, "OP", context),
            new AssertionFailure("assertion", cause, "ASSERT", context),
            new ResourceCleanupException("cleanup", cause, "CLOSE", context));
        assertEquals(EnumSet.allOf(ErrorCategory.class), EnumSet.copyOf(errors.stream().map(FrameworkFailure::category).toList()));
        context.clear();
        for (FrameworkFailure error : errors) {
            assertSame(cause, ((Throwable)error).getCause());
            assertNotNull(error.platformCode());
            assertEquals(Map.of("window", "123"), error.context());
            assertThrows(UnsupportedOperationException.class, () -> error.context().put("x", "y"));
        }
        assertInstanceOf(AssertionError.class, errors.get(6));
    }
}
