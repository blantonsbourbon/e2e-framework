package dev.e2e.desktop;

import java.util.Map;

/**
 * The structured error object inside a {@code ok:false} envelope
 * ({@code error.code}, {@code error.message}, optional {@code suggestion} and
 * {@code disposition}). Unknown optional fields are ignored.
 */
public record CliError(
        String code,
        String message,
        String suggestion,
        Map<String, Object> disposition) {
}
