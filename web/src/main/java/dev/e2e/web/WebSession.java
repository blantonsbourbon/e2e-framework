package dev.e2e.web;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Tracing;
import com.microsoft.playwright.Video;
import dev.e2e.core.scope.CaseScope;
import dev.e2e.core.step.Evidence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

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
 *
 * <p>Evidence capture ({@code web.trace} / {@code web.video} config): tracing
 * is stopped and its {@code trace.zip} attached as case evidence <em>before</em>
 * the context closes; the recorded {@code video.webm} is attached <em>after</em>
 * the context closes (the file only exists then). Both are plain downloadable
 * attachments — Allure stores them as files, it does not embed playback.
 * Evidence capture problems are folded into the close failure so they surface
 * as cleanup diagnostics without ever masking an earlier primary failure.
 */
public final class WebSession implements AutoCloseable {

    /** Upper bound on retained console/page-error lines per session. */
    static final int MAX_DIAGNOSTIC_LINES = 500;

    private final Playwright playwright;
    private final Browser browser;
    private final BrowserContext context;
    private final Page page;
    private final CaseScope scope;
    private final boolean tracing;
    private final boolean video;
    private final Path workDir;
    private final List<String> consoleMessages =
            Collections.synchronizedList(new ArrayList<>());
    private final List<String> pageErrors =
            Collections.synchronizedList(new ArrayList<>());
    private volatile boolean closed;

    WebSession(Playwright playwright, Browser browser,
               BrowserContext context, Page page, CaseScope scope,
               boolean tracing, boolean video, Path workDir) {
        this.playwright = playwright;
        this.browser = browser;
        this.context = context;
        this.page = page;
        this.scope = scope;
        this.tracing = tracing;
        this.video = video;
        this.workDir = workDir;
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

    /**
     * Console messages observed on the primary page since session creation,
     * oldest first, formatted {@code "[type] text"}. Bounded to the most
     * recent {@value #MAX_DIAGNOSTIC_LINES} entries; captured automatically
     * by {@link WebSessionFactory} for failure diagnostics.
     */
    public List<String> consoleMessages() {
        synchronized (consoleMessages) {
            return List.copyOf(consoleMessages);
        }
    }

    /**
     * Uncaught page errors (uncaught exceptions, failed resource loads
     * surfaced as page errors) observed on the primary page since session
     * creation, oldest first. Bounded like {@link #consoleMessages()}.
     */
    public List<String> pageErrors() {
        synchronized (pageErrors) {
            return List.copyOf(pageErrors);
        }
    }

    /** Records one console message; called by the factory's page listener. */
    void recordConsoleMessage(String type, String text) {
        appendBounded(consoleMessages, "[" + type + "] " + text);
    }

    /** Records one page error; called by the factory's page listener. */
    void recordPageError(String error) {
        appendBounded(pageErrors, error);
    }

    private static void appendBounded(List<String> log, String line) {
        synchronized (log) {
            while (log.size() >= MAX_DIAGNOSTIC_LINES) {
                log.remove(0);
            }
            log.add(line);
        }
    }

    /** True after {@link #close()} has run. */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Finalizes trace/video evidence, then closes the context, browser and
     * Playwright driver in that order and deletes the session's temp
     * artifact directory. Individual failures are suppressed onto the first
     * thrown exception so cleanup always attempts every level. Idempotent.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        Throwable failure = null;
        failure = stopTracingAndAttach(failure);
        failure = closeQuietly(context, failure);
        // The video file is only finalized once the context has closed.
        failure = attachVideo(failure);
        failure = closeQuietly(browser, failure);
        failure = closeQuietly(playwright, failure);
        failure = deleteWorkDir(failure);
        if (failure != null) {
            if (failure instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException("Failed to close web session", failure);
        }
    }

    /**
     * Stops Playwright tracing (must happen before the context closes) and
     * attaches the resulting {@code trace.zip} to the case as downloadable
     * evidence. No-op when tracing was not enabled.
     */
    private Throwable stopTracingAndAttach(Throwable prior) {
        if (!tracing || workDir == null) {
            return prior;
        }
        try {
            Path zip = workDir.resolve("trace.zip");
            context.tracing().stop(new Tracing.StopOptions().setPath(zip));
            byte[] bytes = Files.readAllBytes(zip);
            if (scope != null) {
                scope.attachEvidence(Evidence.of("trace.zip",
                        "application/zip", bytes));
            }
            return prior;
        } catch (Throwable t) {
            return combine(prior, t);
        }
    }

    /**
     * Attaches the recorded context video as {@code video.webm} evidence.
     * Must run after the context closed — that is when Playwright finalizes
     * the file. No-op when video was not enabled or produced no file.
     */
    private Throwable attachVideo(Throwable prior) {
        if (!video || page == null) {
            return prior;
        }
        try {
            Video v = page.video();
            if (v == null) {
                return prior;
            }
            Path file = v.path();
            if (file == null || !Files.isRegularFile(file)
                    || Files.size(file) == 0) {
                return prior;
            }
            if (scope != null) {
                scope.attachEvidence(Evidence.of("video.webm",
                        "video/webm", Files.readAllBytes(file)));
            }
            return prior;
        } catch (Throwable t) {
            return combine(prior, t);
        }
    }

    private Throwable deleteWorkDir(Throwable prior) {
        if (workDir == null) {
            return prior;
        }
        try (var stream = Files.walk(workDir)) {
            List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
            return prior;
        } catch (IOException e) {
            return combine(prior, new UncheckedIOException(
                    "Failed to delete web session work dir " + workDir, e));
        }
    }

    private static Throwable combine(Throwable prior, Throwable t) {
        if (prior == null) {
            return t;
        }
        prior.addSuppressed(t);
        return prior;
    }

    private static Throwable closeQuietly(AutoCloseable closeable, Throwable prior) {
        try {
            closeable.close();
            return prior;
        } catch (Throwable t) {
            return combine(prior, t);
        }
    }
}
