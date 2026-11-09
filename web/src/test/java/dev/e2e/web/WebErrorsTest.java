package dev.e2e.web;

import com.microsoft.playwright.PlaywrightException;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.ConfigError;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.error.ErrorKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Deterministic unit coverage for error mapping — no browser required. */
class WebErrorsTest {

    private static final E2eConfig CONFIG = E2eConfig.defaults();

    @Test
    void missingExecutableMapsToEnvironmentErrorWithInstallHint() {
        PlaywrightException pw = new PlaywrightException(
                "Executable doesn't exist at /home/u/.cache/ms-playwright/"
                        + "chromium-1228/chrome-linux/chrome\\n"
                        + "Please run the following command to download new browsers:\\n"
                        + "    npx playwright install");
        RuntimeException mapped = WebErrors.runtime("browser-launch", pw, CONFIG);
        EnvironmentError env = assertInstanceOf(EnvironmentError.class, mapped);
        assertEquals(ErrorKind.ENVIRONMENT, env.kind());
        assertTrue(env.getMessage().contains("installPlaywrightBrowsers"),
                env.getMessage());
        assertEquals(pw, env.getCause());
    }

    @Test
    void genericDriverFailureMapsToDriverOperationError() {
        PlaywrightException pw = new PlaywrightException(
                "Protocol error: Connection closed");
        RuntimeException mapped = WebErrors.runtime("context-create", pw, CONFIG);
        DriverOperationError op = assertInstanceOf(DriverOperationError.class, mapped);
        assertEquals(ErrorKind.DRIVER_OPERATION, op.kind());
        assertEquals(pw, op.getCause());
    }

    @Test
    void missingDriverPathIsConfigError(@TempDir Path dir) {
        ConfigError error = assertThrows(ConfigError.class,
                () -> WebErrors.checkDriverPath(dir.resolve("nope").toString()));
        assertEquals(ErrorKind.CONFIG, error.kind());
        assertTrue(error.context().containsKey("key"));
    }

    @Test
    void validDriverPathPasses(@TempDir Path dir) throws Exception {
        Path pkg = dir.resolve("package");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("cli.js"), "// stub");
        WebErrors.checkDriverPath(dir.toString()); // no exception
    }

    @Test
    void missingStorageStateIsConfigError(@TempDir Path dir) {
        ConfigError error = assertThrows(ConfigError.class,
                () -> WebErrors.checkStorageState(dir.resolve("absent.json")));
        assertEquals(ErrorKind.CONFIG, error.kind());
    }

    @Test
    void existingStorageStatePasses(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("state.json");
        Files.writeString(file, "{}");
        WebErrors.checkStorageState(file); // no exception
    }
}
