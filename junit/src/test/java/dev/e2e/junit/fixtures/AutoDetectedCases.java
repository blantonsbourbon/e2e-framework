package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import org.junit.jupiter.api.Test;

/**
 * No {@code @ExtendWith}: relies on extension auto-detection via
 * {@code META-INF/services} + {@code junit.jupiter.extensions.autodetection.enabled=true}.
 */
public class AutoDetectedCases {

    @Test
    void autodetected(CaseContext context) {
        Recorder.EVENTS.add("body:autodetected");
    }
}
