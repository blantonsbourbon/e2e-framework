package dev.e2e.web;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;

/**
 * A per-case Web session: one Playwright instance, one {@link Browser}, one
 * isolated {@link BrowserContext} and its primary {@link Page}.
 *
 * <p>The session is a thin owner around native Playwright objects — tests use
 * {@link Page}, {@link com.microsoft.playwright.Locator} and
 * {@code com.microsoft.playwright.assertions.PlaywrightAssertions} directly;
 * the framework adds no DOM abstraction and no parallel wait/retry engine.
 *
 * <p>Thread affinity: every Playwright call must happen on the thread that
 * created the session (the JUnit worker running the case). {@link #close()}
 * releases the context, browser and Playwright driver in order and is
 * idempotent; it is normally invoked by the case's bounded cleanup phase via
 * the {@code CaseContext} resource ledger — always on the owning thread.
 */
public final class WebSession implements AutoCloseable {

    private final Playwright playwright;
    private final Browser browser;
    private final BrowserContext context;
    private final Page page;
    private volatile boolean closed;

    WebSession(Playwright playwright, Browser browser,
               BrowserContext context, Page page) {
        this.playwright = playwright;
        this.browser = browser;
        this.context = context;
        this.page = page;
    }

    /** The native Playwright instance owned by this session's thread. */
    public Playwright playwright() {
        return playwright;
    }

    /** The browser launched for this case (Chromium/Firefox/WebKit per config). */
    public Browser browser() {
        return browser;
    }

    /**
     * The isolated browser context for this case. Cookies, localStorage and
     * other storage live here and are discarded on close — never shared with
     * other cases.
     */
    public BrowserContext context() {
        return context;
    }

    /** The primary page of this case's context. */
    public Page page() {
        return page;
    }

    /** True after {@link #close()} has run. */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Closes the page's context, the browser and the Playwright driver, in
     * that order. Individual close failures are suppressed onto the first
     * thrown exception so cleanup always attempts every level. Idempotent.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        Throwable failure = null;
        failure = closeQuietly(context, failure);
        failure = closeQuietly(browser, failure);
        failure = closeQuietly(playwright, failure);
        if (failure != null) {
            if (failure instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException("Failed to close web session", failure);
        }
    }

    private static Throwable closeQuietly(AutoCloseable closeable, Throwable prior) {
        try {
            closeable.close();
            return prior;
        } catch (Throwable t) {
            if (prior == null) {
                return t;
            }
            prior.addSuppressed(t);
            return prior;
        }
    }
}
