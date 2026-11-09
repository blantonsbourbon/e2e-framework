package dev.e2e.core.config;

import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.ErrorKind;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class E2eConfigTest {

    private static E2eConfig resolve(Map<String, String> env, Map<String, String> sys) {
        return ConfigResolver.of(env, Map.of(), sys).resolve();
    }

    @Test
    void defaultsAreSelfConsistent() {
        assertDoesNotThrow(E2eConfig.defaults()::validate);
        assertDoesNotThrow(() -> resolve(Map.of(), Map.of()).validate());
    }

    @Test
    void blankRunTargetFailsValidation() {
        ConfigError error = assertThrows(ConfigError.class, () ->
                ConfigResolver.of(Map.of("E2E_RUN_TARGET", ""), Map.of(), Map.of()).resolve());
        assertEquals(ErrorKind.CONFIG, error.kind());
    }

    @Test
    void blankRunTargetViaSystemPropertyFailsValidation() {
        assertThrows(ConfigError.class, () ->
                resolve(Map.of(), Map.of("run.target", "   ")).validate());
    }

    @Test
    void nonHttpBaseUrlSchemeIsRejected() {
        assertThrows(ConfigError.class, () ->
                resolve(Map.of(), Map.of("base.url", "ftp://example.com")).validate());
    }

    @Test
    void headedModeAllowsDesktopForegroundInput() {
        E2eConfig config = resolve(Map.of(
                "E2E_MODE", "headed",
                "E2E_DESKTOP_FOREGROUND_INPUT", "true"), Map.of());
        assertDoesNotThrow(config::validate);
    }
}
