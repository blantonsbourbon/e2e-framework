package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** Disabled case: no execution, reported as skipped. */
@ExtendWith(E2eExtension.class)
public class DisabledCases {

    @Test
    void plainButDisabled() {
    }

    @Disabled("not today")
    @Test
    void disabledCase(CaseContext context) {
    }
}
