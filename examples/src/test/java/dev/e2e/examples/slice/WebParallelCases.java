package dev.e2e.examples.slice;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import dev.e2e.allure.AllureE2eExtension;
import dev.e2e.core.step.Evidence;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import dev.e2e.junit.E2eExtension;
import dev.e2e.web.WebExtension;
import dev.e2e.web.WebSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parallel isolation acceptance cases (ticket #7, acceptance A4): two
 * {@code @E2eCase} methods run concurrently (JUnit parallel execution is
 * enabled for this shard) and must each see only their own cookies,
 * storage, page data and evidence attachments.
 *
 * <p>The cases use <em>different</em> cookies, localStorage keys, fixture
 * pages and marker values. A shared {@link CountDownLatch} rendezvous proves
 * both cases are genuinely in-flight at the same time — if execution were
 * serialized the second case would time out waiting for the first.
 *
 * <p>Each case attaches a uniquely named evidence file; the Allure report
 * verification asserts each result carries only its own attachment.
 * Framework-owned sessions are closed by the bounded cleanup phase (the
 * resource ledger), releasing the browser/context/driver per case.
 */
@ExtendWith({E2eExtension.class, WebExtension.class, AllureE2eExtension.class})
public class WebParallelCases {

    /** Rendezvous: both parallel cases must arrive before either proceeds. */
    private static final CountDownLatch RENDEZVOUS = new CountDownLatch(2);

    private static FixtureServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = FixtureServer.start();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    @E2eCase(id = "examples.web.parallel.alpha")
    @Test
    void parallelCaseAlpha(CaseContext context) throws Exception {
        runIsolatedCase(context, "alpha", "/", "fixture", "pm_alpha", "pm.alpha");
    }

    @E2eCase(id = "examples.web.parallel.beta")
    @Test
    void parallelCaseBeta(CaseContext context) throws Exception {
        runIsolatedCase(context, "beta", "/about", "about the fixture",
                "pm_beta", "pm.beta");
    }

    private static void runIsolatedCase(CaseContext context, String name,
                                        String path, String expectedTitle,
                                        String cookieName,
                                        String storageKey) throws Exception {
        WebSession session = (WebSession) context.webSession();
        Page page = session.page();
        page.navigate(server.baseUrl() + path);
        PlaywrightAssertions.assertThat(page.locator("h1").first())
                .hasText(expectedTitle);

        // This case's own cookie + localStorage entry on the shared origin.
        page.evaluate("""
                ([cookie, key, value]) => {
                  document.cookie = cookie + '=' + value + ';path=/';
                  localStorage.setItem(key, value);
                }
                """, new String[]{cookieName, storageKey, "value-" + name});

        // Prove real concurrency: both cases must be in-flight together.
        // This is a rendezvous, not a fixed sleep — a serialized run fails.
        RENDEZVOUS.countDown();
        assertTrue(RENDEZVOUS.await(30, TimeUnit.SECONDS),
                "parallel sibling case never arrived — cases did not "
                        + "actually run concurrently");

        // Reload so storage is re-read from this case's own context.
        page.reload();
        Object stored = page.evaluate(
                "(k) => localStorage.getItem(k)", storageKey);
        assertEquals("value-" + name, stored,
                "localStorage bled across parallel case contexts");
        String cookie = (String) page.evaluate("() => document.cookie");
        assertTrue(cookie.contains(cookieName + "=value-" + name),
                "cookie marker missing or crossed contexts: " + cookie);
        // The sibling's keys must be absent from this context.
        String siblingKey = "pm." + ("alpha".equals(name) ? "beta" : "alpha");
        Object sibling = page.evaluate(
                "(k) => localStorage.getItem(k)", siblingKey);
        assertEquals(null, sibling,
                "sibling case storage leaked into this context");

        // Per-case evidence attachment: uniquely named so the Allure
        // results prove attachments do not cross between parallel cases.
        context.attachEvidence(Evidence.of(
                "parallel-marker-" + name + ".txt", "text/plain",
                ("case=" + name + "\ncookie=" + cookieName
                        + "\nstorage=" + storageKey + "=" + stored + "\n")
                        .getBytes(StandardCharsets.UTF_8)));

        assertTrue(session.context().pages().contains(page),
                "primary page must belong to the case's own context");
    }
}
