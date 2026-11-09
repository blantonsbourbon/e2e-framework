package dev.e2e.core.step;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Description of a diagnostic attachment (screenshot, trace, log, UIA snapshot,
 * ...). Core defines the contract only; capture policy and serialization are
 * implemented by the reporting modules. {@link #sensitive()} marks content that
 * may contain credentials so reporters can redact or drop it.
 */
public interface Evidence {

    /** File/report name of the attachment, e.g. "screenshot.png". */
    String name();

    /** MIME type, e.g. "image/png", "application/zip". */
    String mediaType();

    /** Coarse kind for filtering, e.g. "screenshot", "trace", "log", "snapshot". */
    default String kind() {
        return "other";
    }

    /** Whether the content may contain secrets and needs redaction or exclusion. */
    default boolean sensitive() {
        return false;
    }

    /** Opens the attachment content; may be called more than once. */
    InputStream openContent() throws IOException;

    static Evidence of(String name, String mediaType, byte[] content) {
        return of(name, mediaType, content, false);
    }

    static Evidence of(String name, String mediaType, byte[] content, boolean sensitive) {
        return of(name, mediaType, "other", content, sensitive);
    }

    /**
     * Evidence with an explicit {@link #kind()} — e.g. {@code "screenshot"},
     * {@code "snapshot"} or {@code "dom"} — so attachment policies can
     * distinguish artifacts that may capture sensitive on-screen data.
     */
    static Evidence of(String name, String mediaType, String kind,
                       byte[] content, boolean sensitive) {
        byte[] copy = content == null ? new byte[0] : content.clone();
        String effectiveKind = kind == null || kind.isBlank() ? "other" : kind;
        return new Evidence() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String mediaType() {
                return mediaType;
            }

            @Override
            public String kind() {
                return effectiveKind;
            }

            @Override
            public boolean sensitive() {
                return sensitive;
            }

            @Override
            public InputStream openContent() {
                return new ByteArrayInputStream(copy);
            }
        };
    }
}
