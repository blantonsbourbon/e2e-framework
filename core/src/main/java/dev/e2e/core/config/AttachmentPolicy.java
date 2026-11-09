package dev.e2e.core.config;

import java.util.Locale;

/** Policy controlling which diagnostic attachments are captured for a case. */
public enum AttachmentPolicy {
    /** Capture all configured evidence for every case. */
    ALWAYS,
    /** Capture evidence only when a case fails. */
    ON_FAILURE,
    /** Never capture attachments. */
    DISABLED;

    public static AttachmentPolicy parse(String raw) {
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
