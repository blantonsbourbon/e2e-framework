package dev.e2e.web;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.StepListener;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eCase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deterministic interaction fixtures (ticket #7, acceptance A3): iframe
 * content, popup/new-window, file upload, file download and conditional
 * waits against the loopback {@link FixtureServer}. Every wait is Playwright's
 * own conditional waiting — no fixed sleeps anywhere.
 *
 * <p>Two evidence cases prove the {@code web.trace} / {@code web.video}
 * config: the session is closed inside the test body so the attached
 * evidence can be asserted through a {@link StepListener} before the
 * framework's bounded cleanup runs (close is idempotent).
 */
@E2eCase
class WebInteractionFixturesTest {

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
    void iframeContentIsReachable(CaseContext context) throws Exception {
        Page page = session(context).page();
        page.navigate(server.baseUrl() + "/iframe");
        PlaywrightAssertions.assertThat(page.locator("#title"))
                .hasText("iframe host");
        // Frame content is addressed through the frame locator — the same
        // conditional waits apply inside the iframe document.
        PlaywrightAssertions.assertThat(
                        page.frameLocator("#frame").locator("#frame-marker"))
                .hasText("inside the iframe");
    }

    @Test
    void popupOpensNewPageInSameContext(CaseContext context) throws Exception {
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
            // The popup shares the case's isolated context — same origin
            // storage, still no cross-case leakage.
            assertTrue(session.context().pages().contains(popup),
                    "popup must belong to the case's own BrowserContext");
        } finally {
            popup.close();
        }
    }

    @Test
    void fileUploadDeliversContentToPage(CaseContext context) throws Exception {
        Page page = session(context).page();
        Path upload = Files.createTempFile("e2e-upload", ".txt");
        Files.writeString(upload, "upload-me-content");
        try {
            page.navigate(server.baseUrl() + "/upload");
            page.locator("#file").setInputFiles(upload);
            // The page's FileReader writes name|size|content once loaded.
            PlaywrightAssertions.assertThat(page.locator("#upload-result"))
                    .hasText(upload.getFileName() + "|" + Files.size(upload)
                            + "|upload-me-content");
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    @Test
    void fileDownloadProducesExpectedPayload(CaseContext context)
            throws Exception {
        Page page = session(context).page();
        page.navigate(server.baseUrl() + "/download");

        Download download = page.waitForDownload(
                () -> page.locator("#dl").click());
        assertEquals("payload.txt", download.suggestedFilename());
        Path saved = Files.createTempFile("e2e-download", ".bin");
        try {
            download.saveAs(saved);
            assertEquals("e2e-download-payload\n",
                    Files.readString(saved));
        } finally {
            Files.deleteIfExists(saved);
        }
    }

    @Test
    void conditionalWaitObservesDelayedElement(CaseContext context)
            throws Exception {
        Page page = session(context).page();
        page.navigate(server.baseUrl() + "/delayed");
        // #late does not exist at navigation time; Playwright's assertion
        // polls until the page's own timer inserts it — no Thread.sleep.
        PlaywrightAssertions.assertThat(page.locator("#late"))
                .hasText("late content");
        PlaywrightAssertions.assertThat(page.locator("#status"))
                .hasText("ready");
    }

    @E2eCase(id = "web.evidence.trace", config = {"web.trace=true"})
    @Test
    void traceIsAttachedAsEvidence(CaseContext context) throws Exception {
        List<Evidence> collected = new CopyOnWriteArrayList<>();
        context.addStepListener(evidenceListener(collected));

        WebSession session = session(context);
        session.page().navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(session.page().locator("#title"))
                .hasText("fixture");

        // Closing inside the body finalizes tracing while the case scope is
        // still open; the ledger's later close is a no-op.
        session.close();
        assertTrue(session.isClosed());

        Evidence trace = collected.stream()
                .filter(e -> "trace.zip".equals(e.name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "no trace.zip evidence attached; got "
                                + collected.stream().map(Evidence::name).toList()));
        byte[] bytes;
        try (var in = trace.openContent()) {
            bytes = in.readAllBytes();
        }
        assertTrue(bytes.length > 4
                        && bytes[0] == 'P' && bytes[1] == 'K',
                "trace.zip is not a zip archive");
    }

    @E2eCase(id = "web.evidence.video", config = {"web.video=true"})
    @Test
    void videoIsAttachedAsEvidence(CaseContext context) throws Exception {
        List<Evidence> collected = new CopyOnWriteArrayList<>();
        context.addStepListener(evidenceListener(collected));

        WebSession session = session(context);
        session.page().navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(session.page().locator("#title"))
                .hasText("fixture");
        session.close();

        Evidence video = collected.stream()
                .filter(e -> "video.webm".equals(e.name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "no video.webm evidence attached; got "
                                + collected.stream().map(Evidence::name).toList()));
        byte[] bytes;
        try (var in = video.openContent()) {
            bytes = in.readAllBytes();
        }
        // EBML header: 0x1A 0x45 0xDF 0xA3
        assertTrue(bytes.length > 4
                        && (bytes[0] & 0xFF) == 0x1A
                        && (bytes[1] & 0xFF) == 0x45
                        && (bytes[2] & 0xFF) == 0xDF
                        && (bytes[3] & 0xFF) == 0xA3,
                "video.webm is not a WebM/EBML file");
    }

    private static WebSession session(CaseContext context) throws Exception {
        return (WebSession) context.webSession();
    }

    private static StepListener evidenceListener(List<Evidence> sink) {
        return new StepListener() {
            @Override
            public void onEvidence(Evidence evidence) {
                sink.add(evidence);
            }
        };
    }
}
