package dev.e2e.examples.slice;

import com.microsoft.playwright.Download;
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
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Web interaction acceptance cases (ticket #7, acceptance A3): iframe
 * content, popup/new-window, file upload, file download and conditional
 * waits against the deterministic loopback {@link FixtureServer}, driven
 * through the full framework stack so each case lands in the Allure shard
 * with a readable {@code trace.zip} attachment ({@code web.trace=true}).
 *
 * <p>Every wait is Playwright's own conditional waiting — no fixed sleeps.
 */
@ExtendWith({E2eExtension.class, WebExtension.class, AllureE2eExtension.class})
public class WebInteractionCases {

    private static FixtureServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = FixtureServer.start();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    @E2eCase(id = "examples.web.interaction.iframe",
            config = {"web.trace=true"})
    @Test
    void iframeContent(CaseContext context) throws Exception {
        Page page = session(context).page();
        page.navigate(server.baseUrl() + "/iframe");
        PlaywrightAssertions.assertThat(page.locator("#title"))
                .hasText("iframe host");
        PlaywrightAssertions.assertThat(
                        page.frameLocator("#frame").locator("#frame-marker"))
                .hasText("inside the iframe");
    }

    @E2eCase(id = "examples.web.interaction.popup",
            config = {"web.trace=true"})
    @Test
    void popupNewWindow(CaseContext context) throws Exception {
        WebSession session = session(context);
        Page page = session.page();
        page.navigate(server.baseUrl() + "/popup");

        Page popup = page.waitForPopup(() -> page.locator("#open-popup").click());
        try {
            PlaywrightAssertions.assertThat(popup.locator("#popup-title"))
                    .hasText("popup target");
            PlaywrightAssertions.assertThat(popup.locator("#popup-marker"))
                    .hasText("opened in a new page");
            assertTrue(popup.url().endsWith("/popup-target"),
                    "popup URL: " + popup.url());
            assertTrue(session.context().pages().contains(popup),
                    "popup must belong to the case's own BrowserContext");
        } finally {
            popup.close();
        }
    }

    @E2eCase(id = "examples.web.interaction.upload",
            config = {"web.trace=true"})
    @Test
    void fileUpload(CaseContext context) throws Exception {
        Page page = session(context).page();
        Path upload = Files.createTempFile("e2e-upload", ".txt");
        Files.writeString(upload, "upload-me-content");
        try {
            page.navigate(server.baseUrl() + "/upload");
            page.locator("#file").setInputFiles(upload);
            PlaywrightAssertions.assertThat(page.locator("#upload-result"))
                    .hasText(upload.getFileName() + "|" + Files.size(upload)
                            + "|upload-me-content");
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    @E2eCase(id = "examples.web.interaction.download",
            config = {"web.trace=true", "web.video=true"})
    @Test
    void fileDownload(CaseContext context) throws Exception {
        Page page = session(context).page();
        page.navigate(server.baseUrl() + "/download");

        Download download = page.waitForDownload(() -> page.locator("#dl").click());
        assertEquals("payload.txt", download.suggestedFilename());
        Path saved = Files.createTempFile("e2e-download", ".bin");
        try {
            download.saveAs(saved);
            assertEquals("e2e-download-payload\n", Files.readString(saved));
        } finally {
            Files.deleteIfExists(saved);
        }
    }

    @E2eCase(id = "examples.web.interaction.conditional-wait",
            config = {"web.trace=true"})
    @Test
    void conditionalWait(CaseContext context) throws Exception {
        Page page = session(context).page();
        page.navigate(server.baseUrl() + "/delayed");
        // #late does not exist at navigation time; Playwright's assertion
        // polls until the page's own timer inserts it — no Thread.sleep.
        PlaywrightAssertions.assertThat(page.locator("#late"))
                .hasText("late content");
        PlaywrightAssertions.assertThat(page.locator("#status"))
                .hasText("ready");
    }

    private static WebSession session(CaseContext context) throws Exception {
        return (WebSession) context.webSession();
    }
}
