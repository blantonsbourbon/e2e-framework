package dev.e2e.junit;

import dev.e2e.core.Privacy;
import org.opentest4j.TestAbortedException;
import java.util.*;

/** A safe throwable graph for JUnit XML/Gradle rendering; the original stays in CaseResult. */
final class RenderedFailure {
    private RenderedFailure() {}
    private interface Original { Throwable original(); }
    static Throwable original(Throwable failure) { return failure instanceof Original safe ? safe.original() : failure; }
    static Throwable safe(Throwable failure, Privacy privacy) {
        return !privacy.sensitive() ? failure : copy(original(failure), privacy, new IdentityHashMap<>());
    }
    private static Throwable copy(Throwable failure, Privacy privacy, Map<Throwable,Throwable> seen) {
        if (seen.containsKey(failure)) return seen.get(failure);
        String message = privacy.redact(failure.getClass().getName() + ": " + failure.getMessage());
        Throwable safe = failure instanceof TestAbortedException ? new SafeAbort(message, failure)
            : failure instanceof AssertionError ? new SafeAssertion(message, failure) : new SafeException(message, failure);
        seen.put(failure, safe);
        safe.setStackTrace(Arrays.stream(failure.getStackTrace()).map(frame -> new StackTraceElement(
            privacy.redact(frame.getClassName()), privacy.redact(frame.getMethodName()), privacy.redact(frame.getFileName()), frame.getLineNumber())).toArray(StackTraceElement[]::new));
        if (failure.getCause() != null && failure.getCause() != failure) safe.initCause(copy(failure.getCause(), privacy, seen));
        for (Throwable diagnostic : failure.getSuppressed()) if (diagnostic != failure) safe.addSuppressed(copy(diagnostic, privacy, seen));
        return safe;
    }
    private static final class SafeException extends RuntimeException implements Original {
        private final Throwable original;
        SafeException(String message, Throwable original) { super(message); this.original = original; }
        public Throwable original() { return original; }
    }
    private static final class SafeAssertion extends AssertionError implements Original {
        private final Throwable original;
        SafeAssertion(String message, Throwable original) { super(message); this.original = original; }
        public Throwable original() { return original; }
    }
    private static final class SafeAbort extends TestAbortedException implements Original {
        private final Throwable original;
        SafeAbort(String message, Throwable original) { super(message); this.original = original; }
        public Throwable original() { return original; }
    }
}
