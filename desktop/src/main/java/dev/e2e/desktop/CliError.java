package dev.e2e.desktop;

import java.util.Map;

/**
 * The structured error object inside a {@code ok:false} envelope
 * ({@code error.code}, {@code error.message}, optional {@code suggestion},
 * {@code disposition}, {@code details} and {@code recovery}). Unknown optional
 * fields are ignored; {@code disposition}, {@code details} and
 * {@code recovery} are preserved verbatim so callers can honor the protocol's
 * delivery/retry semantics instead of parsing message text.
 */
public record CliError(
        String code,
        String message,
        String suggestion,
        Map<String, Object> disposition,
        Map<String, Object> details,
        Map<String, Object> recovery) {

    /** Compatibility constructor for callers that only know the original fields. */
    public CliError(String code, String message, String suggestion,
                    Map<String, Object> disposition) {
        this(code, message, suggestion, disposition, Map.of(), Map.of());
    }
}
