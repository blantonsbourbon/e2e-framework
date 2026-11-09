package dev.e2e.examples.slice;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import dev.e2e.allure.AllureE2eExtension;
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

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Web end-to-end slice cases (ticket #6): real Chromium via Playwright
 * against the deterministic loopback {@link FixtureServer}, driven entirely
 * through {@code @E2eCase} + the framework stack — {@link E2eExtension}
 * (case lifecycle), {@link WebExtension} (auto-installed
 * {@code WebSessionFactory}), {@link AllureE2eExtension} (step/evidence
 * bridge) and the service-loaded Allure platform listener.
 *
 * <p>One case passes; {@link #deliberateAssertionFailure} fails on purpose
 * so the slice proves failure reporting and evidence capture. The class is
 * executed by the dedicated {@code webSliceTest} Gradle task (which tolerates
 * the deliberate failure) and excluded from the plain {@code test} task —
 * see {@code examples/build.gradle}.
 *
 * <p>No {@code requires} is declared: the slice must run without any desktop
 * binary (acceptance A1).
 */
@ExtendWith({E2eExtension.class, WebExtension.class, AllureE2eExtension.class})
public class WebSliceCases {

    private static FixtureServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = FixtureServer.start();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    @E2eCase(id = "examples.web.form-round-trip")
    @Test
    void formRoundTrip(CaseContext context) throws Exception {
        WebSession session = (WebSession) context.webSession();
        Page page = session.page();

        page.navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(page.locator("#title")).hasText("fixture");

        // Form interaction through native Playwright locators.
        page.locator("#name").fill("devin");
        page.locator("#save").click();
        PlaywrightAssertions.assertThat(page.locator("#out")).hasText("saved:devin");

        // Follow the link to the second fixture page.
        page.locator("#about-link").click();
        PlaywrightAssertions.assertThat(page.locator("#about-title"))
                .hasText("about the fixture");
        PlaywrightAssertions.assertThat(page.locator("#about-body"))
                .hasText("deterministic about content");
        assertTrue(page.url().endsWith("/about"),
                "expected /about URL, got " + page.url());
    }

    @E2eCase(id = "examples.web.deliberate-failure",
            config = {"timeouts.action=PT5S", "web.trace=true"})
    @Test
    void deliberateAssertionFailure(CaseContext context) throws Exception {
        WebSession session = (WebSession) context.webSession();
        Page page = session.page();

        page.navigate(server.baseUrl() + "/");
        page.locator("#name").fill("devin");
        page.locator("#save").click();
        PlaywrightAssertions.assertThat(page.locator("#out")).hasText("saved:devin");

        // Move to the /errors fixture, which emits a console.error and an
        // uncaught page error, so the failure evidence below must contain
        // both console and page-error entries.
        page.navigate(server.baseUrl() + "/errors");
        PlaywrightAssertions.assertThat(page.locator("#title")).hasText("errors");

        // Deliberate assertion failure: the Allure result must be 'failed'
        // and carry the web failure evidence (screenshot, page URL, console
        // log) captured by WebFailureEvidence before cleanup.
        PlaywrightAssertions.assertThat(page.locator("#out"))
                .hasText("saved:mallory");
    }
}
