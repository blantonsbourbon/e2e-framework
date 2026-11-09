package dev.e2e.desktop;

import dev.e2e.core.E2eException;
import dev.e2e.core.ErrorCategory;
import java.util.Map;

/** An ok=false native result; no operation is automatically replayed. */
public final class DesktopCommandException extends E2eException {
    private final DesktopNativeError error;
    private final DesktopProcessOutput output;
    public DesktopCommandException(String command, DesktopNativeError error, DesktopProcessOutput output) {
        super(ErrorCategory.DRIVER_OPERATION, "agent-desktop " + command + ": " + error.message(), null,
                error.code(), Map.of("command", command, "exitCode", Integer.toString(output.exitCode()),
                        "stderr", output.stderr(), "delivery", error.delivery(), "retry", error.retry()));
        this.error = error;
        this.output = output;
    }
    public DesktopNativeError error() { return error; }
    public DesktopProcessOutput output() { return output; }
}
