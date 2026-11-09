package dev.e2e.web;

import com.microsoft.playwright.Page;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Two cases running concurrently (JUnit parallel execution is enabled in
 * {@code junit-platform.properties}) must each see only their own browser
 * storage. Both cases write the <em>same</em> localStorage key and cookie on
 * the shared fixture origin; if BrowserContexts leaked state across cases the
 * marker observed after reload could belong to the other case.
 */
@E2eCase
class ParallelIsolationTest {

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
    void caseAlphaKeepsOwnStorage(CaseContext context) throws Exception {
        assertOwnMarker(context, "alpha");
    }

    @Test
    void caseBetaKeepsOwnStorage(CaseContext context) throws Exception {
        assertOwnMarker(context, "beta");
    }

    private static void assertOwnMarker(CaseContext context, String marker)
            throws Exception {
        WebSession session = (WebSession) context.webSession();
        Page page = session.page();
        page.navigate(server.baseUrl() + "/");

        // Write this case's marker into the shared key on the shared origin.
        page.evaluate("""
                (v) => {
                  localStorage.setItem('marker', v);
                  document.cookie = 'marker=' + v + ';path=/';
                }
                """, marker);

        // Give the sibling case a chance to (wrongly) overwrite shared state,
        // then reload so storage is re-read from the context.
        Thread.sleep(400);
        page.reload();

        Object stored = page.evaluate("() => localStorage.getItem('marker')");
        assertEquals(marker, stored,
                "localStorage marker bled across case contexts");
        String cookie = (String) page.evaluate("() => document.cookie");
        assertEquals("marker=" + marker, cookie,
                "cookie marker bled across case contexts: " + cookie);
    }
}
