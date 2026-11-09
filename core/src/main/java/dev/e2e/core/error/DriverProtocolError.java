package dev.e2e.core.error;

import java.util.Map;

/** The driver spoke an incompatible or malformed protocol (bad JSON, version). */
public final class DriverProtocolError extends E2eError {

    public DriverProtocolError(String message) {
        super(ErrorKind.DRIVER_PROTOCOL, message);
    }

    public DriverProtocolError(String message, Throwable cause) {
        super(ErrorKind.DRIVER_PROTOCOL, message, cause);
    }

    public DriverProtocolError(String message, String platformErrorCode,
                               Map<String, String> context) {
        super(ErrorKind.DRIVER_PROTOCOL, message, platformErrorCode, context);
    }

    public DriverProtocolError(String message, Throwable cause, String platformErrorCode,
                               Map<String, String> context) {
        super(ErrorKind.DRIVER_PROTOCOL, message, cause, platformErrorCode, context);
    }
}
