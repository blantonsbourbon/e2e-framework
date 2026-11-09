package dev.e2e.web;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.config.RunMode;
import dev.e2e.core.error.E2eError;
import dev.e2e.core.scope.CaseScope;
import dev.e2e.junit.SessionFactory;

import java.nio.file.Path;

/**
 * {@link SessionFactory} implementation that builds a per-case
 * {@link WebSession} from the frozen {@link E2eConfig} snapshot.
 *
 * <p>Lifecycle and thread affinity: {@link #create(CaseScope)} runs on the
 * JUnit worker thread executing the case. It creates the Playwright instance,
 * launches the configured browser, opens an isolated {@code BrowserContext}
 * (with the optional explicit storage state) and a primary page — all on that
 * thread. The returned {@link WebSession} is registered as a framework-owned
 * resource by {@code CaseContext} and closed during the bounded cleanup phase,
 * again on the owning thread. Each case gets its own Playwright + browser +
 * context: no Playwright object is shared across cases or worker threads.
 *
 * <p>Configuration consumed from {@link E2eConfig}:
 * <ul>
 *   <li>{@code browser.name} — chromium / firefox / webkit</li>
 *   <li>{@code mode} — headed vs headless launch</li>
 *   <li>{@code drivers.playwright.path} — optional preinstalled driver
 *       directory (must contain {@code package/cli.js}); mapped to Playwright's
 *       {@code playwright.cli.dir} before driver creation</li>
 *   <li>{@code timeouts.action} — applied as the context default timeout</li>
 * </ul>
 *
 * <p>Storage state: pass a Playwright storage-state JSON file (cookies +
 * localStorage origins, as produced by {@code BrowserContext.storageState()})
 * to the constructor. It is loaded <em>read-only</em> into each case's context
 * — the file is never written back and state never propagates implicitly
 * between cases. For per-case variation install a dedicated factory via
 * {@code CaseContext#installWebSessionFactory} before the first
 * {@code webSession()} call; {@link WebExtension} honors an already-installed
 * factory.
 */
public final class WebSessionFactory implements SessionFactory {

    private final Path storageStatePath;

    /** Factory with no storage state; browser/mode/driver come from config. */
    public WebSessionFactory() {
        this((Path) null);
    }

    /**
     * Factory loading the given storage-state file read-only into every case
     * context this factory creates.
     *
     * @param storageStatePath Playwright storage-state JSON file, or
     *                         {@code null} for a clean context
     */
    public WebSessionFactory(Path storageStatePath) {
        this.storageStatePath = storageStatePath;
    }

    /** The configured storage-state path, or {@code null}. */
    public Path storageStatePath() {
        return storageStatePath;
    }

    @Override
    public AutoCloseable create(CaseScope scope) throws Exception {
        E2eConfig config = scope.config();
        applyDriverPath(config);
        if (storageStatePath != null) {
            WebErrors.checkStorageState(storageStatePath);
        }

        Playwright playwright;
        try {
            playwright = Playwright.create();
        } catch (RuntimeException e) {
            if (e instanceof E2eError) {
                throw e;
            }
            throw WebErrors.runtime("playwright-create", e, config);
        }

        Browser browser = null;
        BrowserContext context = null;
        try {
            browser = launch(playwright, config);
            context = newContext(browser, config);
            long timeoutMillis = config.actionTimeout().toMillis();
            context.setDefaultTimeout(timeoutMillis);
            context.setDefaultNavigationTimeout(timeoutMillis);
            Page page = context.newPage();
            WebSession session = new WebSession(playwright, browser, context, page);
            attachDiagnostics(page, session);
            return session;
        } catch (RuntimeException e) {
            closeQuietly(context);
            closeQuietly(browser);
            closeQuietly(playwright);
            throw e;
        }
    }

    /** JVM-wide property Playwright's Driver reads for a preinstalled driver. */
    private static final String CLI_DIR_PROPERTY = "playwright.cli.dir";

    /**
     * Value the property had before the framework touched it (usually unset).
     * Cases without {@code drivers.playwright.path} restore this so a
     * per-case driver path never leaks into a sibling case.
     */
    private static final String ORIGINAL_CLI_DIR = System.getProperty(CLI_DIR_PROPERTY);

    private static void applyDriverPath(E2eConfig config) {
        String configured = config.playwrightDriverPath();
        if (configured == null || configured.isBlank()) {
            if (ORIGINAL_CLI_DIR == null) {
                System.clearProperty(CLI_DIR_PROPERTY);
            } else {
                System.setProperty(CLI_DIR_PROPERTY, ORIGINAL_CLI_DIR);
            }
            return;
        }
        WebErrors.checkDriverPath(configured);
        System.setProperty(CLI_DIR_PROPERTY, configured);
    }

    private Browser launch(Playwright playwright, E2eConfig config) {
        BrowserType type = switch (config.browser()) {
            case CHROMIUM -> playwright.chromium();
            case FIREFOX -> playwright.firefox();
            case WEBKIT -> playwright.webkit();
        };
        try {
            return type.launch(new BrowserType.LaunchOptions()
                    .setHeadless(config.mode() == RunMode.HEADLESS));
        } catch (RuntimeException e) {
            if (e instanceof E2eError) {
                throw e;
            }
            throw WebErrors.launchFailure(e, config);
        }
    }

    private BrowserContext newContext(Browser browser, E2eConfig config) {
        Browser.NewContextOptions options = new Browser.NewContextOptions();
        if (storageStatePath != null) {
            options.setStorageStatePath(storageStatePath);
        }
        try {
            return browser.newContext(options);
        } catch (RuntimeException e) {
            if (e instanceof E2eError) {
                throw e;
            }
            throw WebErrors.runtime("context-create", e, config);
        }
    }

    /**
     * Records console messages and page errors on the primary page into the
     * session's bounded buffers so {@link WebFailureEvidence} can attach them
     * when a case fails. Listeners are attached before the session is handed
     * to test code, so the whole case lifetime is covered. Only the primary
     * page is observed — popups and extra pages opened by the test are not.
     */
    private static void attachDiagnostics(Page page, WebSession session) {
        page.onConsoleMessage(message ->
                session.recordConsoleMessage(message.type(), message.text()));
        page.onPageError(session::recordPageError);
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Throwable ignored) {
            // Best-effort cleanup on a failed create; the original error wins.
        }
    }
}
