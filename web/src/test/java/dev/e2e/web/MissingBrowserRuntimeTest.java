package dev.e2e.web;

import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.error.ErrorKind;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Missing-runtime behavior end to end: launching a browser whose binaries are
 * not installed must fail the case with an {@link EnvironmentError} carrying
 * actionable install instructions — never a silent skip or a bare driver
 * stack trace.
 *
 * <p>This class is excluded from the main {@code test} task and run by the
 * dedicated {@code missingBrowserRuntimeTest} Gradle task, which points
 * {@code PLAYWRIGHT_BROWSERS_PATH} at an empty directory and
 * {@code PLAYWRIGHT_DOWNLOAD_HOST} at an unreachable address so the browser
 * runtime is genuinely absent.
 */
@E2eCase(config = "browser.name=firefox")
class MissingBrowserRuntimeTest {

    @Test
    void missingBrowserBinaryProducesActionableEnvironmentError(
            CaseContext context) {
        try {
            context.webSession();
        } catch (Exception e) {
            assertTrue(e instanceof EnvironmentError,
                    "expected EnvironmentError, got " + e);
            EnvironmentError env = (EnvironmentError) e;
            assertEquals(ErrorKind.ENVIRONMENT, env.kind());
            assertTrue(env.getMessage().contains("installPlaywrightBrowsers")
                            || env.getMessage().contains("playwright install"),
                    "error must carry install instructions: " + env.getMessage());
            return;
        }
        throw new AssertionError("expected EnvironmentError for missing browser");
    }
}
