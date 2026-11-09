package dev.e2e.desktop;

import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.error.LocatorAmbiguityError;
import dev.e2e.desktop.error.StaleRefError;
import dev.e2e.desktop.error.WindowNotFoundError;

import java.util.Map;
import java.util.Set;

/**
 * Maps agent-desktop CLI failure codes onto the framework error taxonomy and
 * decides — strictly from {@code error.disposition} and
 * {@code error.code}/{@code recovery}, never from message text — whether a
 * failed call provably delivered nothing and may be retried.
 */
final class DesktopErrors {

    private DesktopErrors() {
    }

    /**
     * Codes the protocol marks as recoverable before delivery: a stale or
     * missing snapshot means nothing was sent, and a {@code TIMEOUT}/
     * {@code APP_UNRESPONSIVE} with {@code not_delivered}+{@code safe}
     * disposition likewise proves no input landed.
     */
    private static final Set<String> RETRYABLE_CODES = Set.of(
            "STALE_REF", "SNAPSHOT_NOT_FOUND", "TIMEOUT", "APP_UNRESPONSIVE");

    /**
     * True only when the failure provably happened before delivery
     * ({@code delivery=not_delivered}, {@code retry=safe}) AND the code is one
     * the protocol considers recoverable. Anything with
     * {@code delivery_uncertain}, {@code delivered_unverified},
     * {@code delivered_verified} or {@code unknown} — and any
     * {@code retry=unsafe/unknown} — is never auto-replayed.
     */
    static boolean safelyRetryable(DriverOperationError error) {
        String code = error.platformErrorCode();
        if (code == null || !RETRYABLE_CODES.contains(code)) {
            return false;
        }
        Map<String, String> ctx = error.context();
        return "not_delivered".equals(ctx.get("cliDelivery"))
                && "safe".equals(ctx.get("cliRetry"));
    }

    /**
     * True when a call timed out only because the enclosing budget truncated
     * the call deadline ({@code budgetBound} context set by
     * {@link AgentDesktopClient}). The budget is effectively exhausted, so
     * polling loops should keep waiting — the next {@code checkBudget} then
     * reports the proper {@code LocatorTimeoutError}/{@code BudgetExceeded}
     * instead of a transport-looking {@code CALL_TIMEOUT}.
     */
    static boolean budgetBoundTimeout(DriverOperationError error) {
        return "CALL_TIMEOUT".equals(error.platformErrorCode())
                && "true".equals(error.context().get("budgetBound"));
    }

    /**
     * Translates a {@link DriverOperationError} carrying a CLI error code into
     * the distinct typed error for that condition. Non-CLI failures pass
     * through unchanged.
     */
    static RuntimeException map(DriverOperationError error, String scope) {
        String code = error.platformErrorCode();
        Map<String, String> ctx = error.context();
        if (code == null) {
            return error;
        }
        return switch (code) {
            case "STALE_REF", "SNAPSHOT_NOT_FOUND" -> new StaleRefError(
                    scope + ": " + error.getMessage(), code, ctx);
            case "AMBIGUOUS_TARGET" -> new LocatorAmbiguityError(
                    scope + ": " + error.getMessage(), code, ctx);
            case "WINDOW_NOT_FOUND" -> new WindowNotFoundError(
                    scope + ": " + error.getMessage(), code, ctx);
            case "APP_NOT_FOUND" -> new EnvironmentError(
                    scope + ": " + error.getMessage(), code, ctx);
            default -> error;
        };
    }
}
