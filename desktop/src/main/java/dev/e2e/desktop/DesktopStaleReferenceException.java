package dev.e2e.desktop;

import dev.e2e.core.*;
import java.util.Map;

/** The snapshot ref or owning native window/process generation is no longer valid. */
public final class DesktopStaleReferenceException extends E2eException {
    public DesktopStaleReferenceException(String message, Throwable cause, String code, Map<String,String> context) {
        super(ErrorCategory.DRIVER_OPERATION, message, cause, code, context);
    }
}
