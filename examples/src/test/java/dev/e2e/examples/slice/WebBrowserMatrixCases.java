package dev.e2e.examples.slice;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import dev.e2e.allure.AllureE2eExtension;
import dev.e2e.core.config.BrowserName;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import dev.e2e.web.WebExtension;
import dev.e2e.web.WebSession;
import dev.e2e.web.WebSessionFactory;
import io.qameta.allure.Allure;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Browser acceptance matrix (ticket #7, acceptance A2): the same core
 * business smoke runs once per enabled engine — chromium, firefox, webkit —
 * as a {@code @ParameterizedTest} so each invocation gets its own
 * {@code caseId[engine]} identity: the engine lands in the Allure
 * {@code case.param} parameter/label, the display name and therefore the
 * {@code historyId} ({@code caseId[engine]@runTarget/browser}), plus an
 * explicit {@code browser} label added in the body.
 *
 * <p>Engine selection: the {@code e2e.web.matrix.browsers} system property
 * or {@code E2E_WEB_MATRIX_BROWSERS} environment variable holds a
 * comma-separated engine list; the default is all three engines. A node
 * that can only certify a subset (e.g. missing browser binaries) narrows
 * the list instead of silently skipping — every listed engine must
 * genuinely launch and pass, and a launch failure fails that invocation
 * with the engine identity preserved.
 *
 * <p>Each invocation installs a {@link WebSessionFactory} pinned to its
 * engine via {@link WebSessionFactory#WebSessionFactory(dev.e2e.core.config.BrowserName)}
 * before the first {@code webSession()} call; the frozen case config is
 * untouched.
 */
@ExtendWith({E2eExtension.class, WebExtension.class, AllureE2eExtension.class})
public class WebBrowserMatrixCases {

    private static FixtureServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = FixtureServer.start();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    /** Enabled engines, lower-case, in configured order. */
    static Stream<String> engines() {
        String configured = System.getProperty("e2e.web.matrix.browsers");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("E2E_WEB_MATRIX_BROWSERS");
        }
        if (configured == null || configured.isBlank()) {
            configured = "chromium,firefox,webkit";
        }
        List<String> engines = Arrays.stream(configured.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .toList();
        // Fail fast on typos instead of silently dropping an engine.
        for (String engine : engines) {
            BrowserName.parse(engine); // throws IllegalArgumentException
        }
        return engines.stream();
    }

    @E2eCase(id = "examples.web.browser-matrix-smoke",
            config = {"web.trace=true"})
    @ParameterizedTest(name = "{0}")
    @MethodSource("engines")
    void coreSmokeOnEngine(String engine, CaseContext context) throws Exception {
        BrowserName browser = BrowserName.parse(engine);
        context.installWebSessionFactory(new WebSessionFactory(browser));
        WebSession session = (WebSession) context.webSession();

        // The launched engine must be the parameter — engine identity is
        // part of the observable result, not just a label.
        assertEquals(browser.name().toLowerCase(Locale.ROOT),
                session.browser().browserType().name().toLowerCase(Locale.ROOT),
                "launched engine does not match matrix parameter '" + engine + "'");

        Page page = session.page();
        page.navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(page.locator("#title")).hasText("fixture");
        page.locator("#name").fill("devin-" + engine);
        page.locator("#save").click();
        PlaywrightAssertions.assertThat(page.locator("#out"))
                .hasText("saved:devin-" + engine);
        Object marker = page.evaluate("() => localStorage.getItem('marker')");
        assertEquals("devin-" + engine, marker);

        // Explicit engine identity in the Allure result (labels/parameters),
        // complementing the case.param/historyId identity from the param key.
        Allure.label("browser", engine);
        Allure.parameter("browser.name", engine);
    }
}
