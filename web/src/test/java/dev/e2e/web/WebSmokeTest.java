package dev.e2e.web;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.scope.CaseScope;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real-Chromium smoke cases: open a page on a loopback fixture, interact via
 * native Playwright locators, assert via Playwright assertions, and verify
 * explicit read-only storage state.
 *
 * <p>{@link WebExtension} auto-installs the web session factory, so
 * {@code context.webSession()} is available on every {@code @E2eCase} here.
 */
@E2eCase
class WebSmokeTest {

    private static FixtureServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = FixtureServer.start();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    @Test
    void openInteractAndAssert(CaseContext context) throws Exception {
        WebSession session = (WebSession) context.webSession();
        assertNotNull(session);
        assertNotNull(session.playwright());
        assertNotNull(session.browser());
        assertNotNull(session.context());

        Page page = session.page();
        page.navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(page.locator("#title"))
                .hasText("fixture");

        page.locator("#name").fill("devin");
        page.locator("#save").click();
        PlaywrightAssertions.assertThat(page.locator("#out"))
                .hasText("saved:devin");

        // The click wrote marker=devin to this case's isolated storage.
        Object marker = page.evaluate("() => localStorage.getItem('marker')");
        assertEquals("devin", marker);
    }

    @Test
    void explicitStorageStateIsLoadedReadOnly(CaseContext context) throws Exception {
        // A storage-state file produced the way BrowserContext.storageState()
        // emits it: cookies + localStorage origins for the fixture origin.
        Path state = Files.createTempFile("e2e-storage-state", ".json");
        Files.writeString(state, """
                {
                  "cookies": [
                    {"name": "session", "value": "s3cr3t",
                     "domain": "127.0.0.1", "path": "/",
                     "expires": -1, "httpOnly": false, "secure": false,
                     "sameSite": "Lax"}
                  ],
                  "origins": [
                    {"origin": "%s",
                     "localStorage": [
                       {"name": "marker", "value": "from-storage-state"}
                     ]}
                  ]
                }
                """.formatted(server.baseUrl()));
        try {
            // Explicit per-case factory: loaded read-only, never propagated.
            context.installWebSessionFactory(new WebSessionFactory(state));
            WebSession session = (WebSession) context.webSession();
            Page page = session.page();
            page.navigate(server.baseUrl() + "/");

            Object marker = page.evaluate("() => localStorage.getItem('marker')");
            assertEquals("from-storage-state", marker);
            String cookie = (String) page.evaluate("() => document.cookie");
            assertTrue(cookie.contains("session=s3cr3t"),
                    "storage-state cookie missing, got: " + cookie);
        } finally {
            Files.deleteIfExists(state);
        }
    }

    @Test
    void browserAndModeComeFromConfig(CaseContext context) throws Exception {
        // Default config: browser.name=chromium, mode=headless.
        WebSession session = (WebSession) context.webSession();
        assertEquals("chromium",
                session.browser().browserType().name().toLowerCase());
        // Sanity: the session works against the fixture.
        session.page().navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(session.page().locator("#title"))
                .hasText("fixture");
    }

    @Test
    void storageStateNeverPropagatesImplicitly(CaseContext context) throws Exception {
        // This case uses the default factory (no storage state). Even though a
        // sibling case loaded an explicit storage state, contexts are isolated
        // and state is never propagated implicitly.
        WebSession session = (WebSession) context.webSession();
        Page page = session.page();
        page.navigate(server.baseUrl() + "/");
        Object marker = page.evaluate("() => localStorage.getItem('marker')");
        assertEquals(null, marker,
                "storage leaked into a case that configured none");
        String cookie = (String) page.evaluate("() => document.cookie");
        assertTrue(cookie == null || !cookie.contains("session="),
                "storage-state cookie leaked: " + cookie);
    }

    @Test
    void sessionIsMemoizedAndLedgerRegistered(CaseContext context) throws Exception {
        AutoCloseable first = context.webSession();
        AutoCloseable second = context.webSession();
        assertTrue(first == second);
        assertEquals(1, context.resources().snapshot().stream()
                .filter(r -> r.frameworkOwned() && "web-session".equals(r.kind()))
                .count());
    }

    @Test
    void factoryRejectsMissingStorageStateFile() {
        CaseScope scope = CaseScope.open(CaseOverrides.empty());
        try {
            new WebSessionFactory(Path.of("/nonexistent/e2e-state.json"))
                    .create(scope);
        } catch (Exception e) {
            assertTrue(e instanceof dev.e2e.core.error.ConfigError,
                    "expected ConfigError, got " + e);
            return;
        } finally {
            scope.close();
        }
        throw new AssertionError("expected ConfigError for missing storage state");
    }

    @Test
    void factoryRejectsMissingDriverPath() {
        CaseScope scope = CaseScope.open(CaseOverrides.fromMap(
                java.util.Map.of("drivers.playwright.path", "/nonexistent/driver")));
        try {
            new WebSessionFactory().create(scope);
        } catch (Exception e) {
            assertTrue(e instanceof dev.e2e.core.error.ConfigError,
                    "expected ConfigError, got " + e);
            return;
        } finally {
            scope.close();
        }
        throw new AssertionError("expected ConfigError for missing driver path");
    }
}
