package dev.e2e.core.error;

import java.util.Map;

/** A driver call failed at the operation level (launch, click, transport). */
public final class DriverOperationError extends E2eError {

    public DriverOperationError(String message) {
        super(ErrorKind.DRIVER_OPERATION, message);
    }

    public DriverOperationError(String message, Throwable cause) {
        super(ErrorKind.DRIVER_OPERATION, message, cause);
    }

    public DriverOperationError(String message, String platformErrorCode,
                                Map<String, String> context) {
        super(ErrorKind.DRIVER_OPERATION, message, platformErrorCode, context);
    }

    public DriverOperationError(String message, Throwable cause, String platformErrorCode,
                                Map<String, String> context) {
        super(ErrorKind.DRIVER_OPERATION, message, cause, platformErrorCode, context);
    }
}
