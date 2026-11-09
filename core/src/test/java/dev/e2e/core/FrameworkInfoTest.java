package dev.e2e.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class FrameworkInfoTest {

    @Test
    void frameworkInfoReportsNameAndVersion() {
        FrameworkInfo info = FrameworkInfo.current();

        assertNotNull(info);
        assertEquals("e2e-framework", info.name());
        assertEquals("0.1.0-SNAPSHOT", info.version());
        assertEquals(17, info.javaBaseline());
    }
}
