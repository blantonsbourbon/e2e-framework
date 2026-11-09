package dev.e2e.junit.fixtures;

import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Parameterized cases: stable case ID + per-invocation param key. */
@ExtendWith(E2eExtension.class)
public class ParameterizedCases {

    @E2eCase(id = "math.add")
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void addsUp(int value, CaseContext context) {
        Recorder.EVENTS.add("body:addsUp:" + value);
        org.junit.jupiter.api.Assertions.assertTrue(value > 0);
    }
}
