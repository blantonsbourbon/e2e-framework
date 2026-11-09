package dev.e2e.desktop.error;

import dev.e2e.core.error.E2eError;
import dev.e2e.core.error.ErrorKind;

import java.util.Map;

/**
 * A window selector matched no window ({@code WINDOW_NOT_FOUND}): the id is
 * unknown, the window closed, or the owning app no longer presents it.
 */
public final class WindowNotFoundError extends E2eError {

    public WindowNotFoundError(String message) {
        super(ErrorKind.DRIVER_OPERATION, message);
    }

    public WindowNotFoundError(String message, String platformErrorCode,
                               Map<String, String> context) {
        super(ErrorKind.DRIVER_OPERATION, message, platformErrorCode, context);
    }
}
