package dev.e2e.web;

import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.junit.WebSupport;

/**
 * {@link WebSupport.Probe} implementation registered via
 * {@code META-INF/services} (see
 * {@code web/src/main/resources/META-INF/services/dev.e2e.junit.WebSupport$Probe}).
 * Runs the web module's early environment checks for cases that explicitly
 * declare {@code @E2eCase(requires = WEB)}:
 *
 * <ul>
 *   <li>{@code drivers.playwright.path}, when configured, must point at a
 *       usable preinstalled driver directory (validated before any session
 *       exists, per story 25);</li>
 *   <li>browser binaries themselves are resolved lazily by Playwright at
 *       session creation — a missing runtime fails the case with an
 *       actionable {@link EnvironmentError} from
 *       {@link WebSessionFactory}, not a silent skip.</li>
 * </ul>
 */
public final class WebSupportProbe implements WebSupport.Probe {

    /** Shared instance used by the service registration. */
    public static final WebSupportProbe INSTANCE = new WebSupportProbe();

    public WebSupportProbe() {
    }

    @Override
    public void check(E2eConfig config) throws EnvironmentError {
        String driverPath = config.playwrightDriverPath();
        if (driverPath != null && !driverPath.isBlank()) {
            WebErrors.checkDriverPath(driverPath);
        }
    }
}
