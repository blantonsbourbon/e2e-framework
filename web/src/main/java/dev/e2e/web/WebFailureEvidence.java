package dev.e2e.web;

import dev.e2e.core.config.AttachmentPolicy;
import dev.e2e.core.step.Evidence;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.FailureEvidenceHook;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Cross-cutting failure evidence for Web cases: when a case fails, this hook
 * captures the primary page's URL, its console/page-error log and a
 * screenshot <em>while the session is still alive</em> (failure hooks run
 * before bounded cleanup) and publishes them as case evidence. Reporting
 * modules (e.g. Allure) turn that evidence into attachments.
 *
 * <p>Registration: {@link WebExtension} installs {@link #INSTANCE} into
 * {@code FailureEvidenceHooks} when the extension class initializes, so every
 * case in a JVM that uses the web integration gets failure capture with no
 * test-code changes. The hook is a no-op for cases that never created a web
 * session — it inspects {@link CaseContext#webSessionIfPresent()} and never
 * launches a browser just to collect evidence.
 *
 * <p>Capture is best-effort per artifact: a screenshot failure does not lose
 * the URL/console evidence already attached, and any capture problem is
 * rethrown after all artifacts were attempted so the extension records it as
 * a diagnostic — it can never mask the primary failure.
 *
 * <p>Only the session's primary page is captured; popups and extra pages are
 * not. Evidence respects the session's bounded diagnostic buffers
 * ({@link WebSession#consoleMessages()}).
 */
public final class WebFailureEvidence implements FailureEvidenceHook {

    /** Shared stateless instance registered by {@link WebExtension}. */
    public static final WebFailureEvidence INSTANCE = new WebFailureEvidence();

    private WebFailureEvidence() {
    }

    @Override
    public void onFailure(CaseContext context, Throwable failure) throws Exception {
        // attachments.policy=disabled suppresses all diagnostic capture.
        if (context.config().attachmentPolicy() == AttachmentPolicy.DISABLED) {
            return;
        }
        AutoCloseable candidate = context.webSessionIfPresent();
        if (!(candidate instanceof WebSession session) || session.isClosed()) {
            return;
        }

        List<Throwable> problems = new ArrayList<>();
        capture(context, problems, "failure-page-url.txt", "text/plain",
                () -> (session.page().url() + "\n")
                        .getBytes(StandardCharsets.UTF_8));
        capture(context, problems, "failure-console.log", "text/plain",
                () -> consoleLog(session).getBytes(StandardCharsets.UTF_8));
        // Screenshot last: it is the most likely capture to fail (e.g. a
        // crashed renderer), and the cheap text evidence is already attached.
        // attachments.sensitive-screenshots=false suppresses it entirely —
        // pixels may show credentials that cannot be reliably redacted
        // (spec: 无法可靠脱敏时不采集该附件).
        if (context.config().sensitiveScreenshots()) {
            capture(context, problems, "failure-screenshot.png", "image/png",
                    "screenshot", session.page()::screenshot);
        }

        if (!problems.isEmpty()) {
            IllegalStateException aggregate = new IllegalStateException(
                    "Web failure evidence partially captured ("
                            + problems.size() + " artifact(s) failed)");
            problems.forEach(aggregate::addSuppressed);
            throw aggregate;
        }
    }

    private static void capture(CaseContext context, List<Throwable> problems,
                                String name, String mediaType,
                                ThrowingBytes supplier) {
        capture(context, problems, name, mediaType, "other", supplier);
    }

    private static void capture(CaseContext context, List<Throwable> problems,
                                String name, String mediaType, String kind,
                                ThrowingBytes supplier) {
        try {
            context.attachEvidence(Evidence.of(name, mediaType, kind,
                    supplier.get(), false));
        } catch (Throwable t) {
            problems.add(t);
        }
    }

    private static String consoleLog(WebSession session) {
        StringBuilder sb = new StringBuilder();
        List<String> console = session.consoleMessages();
        List<String> errors = session.pageErrors();
        sb.append("== console ==\n");
        if (console.isEmpty()) {
            sb.append("(no console messages)\n");
        } else {
            console.forEach(line -> sb.append(line).append('\n'));
        }
        sb.append("== page errors ==\n");
        if (errors.isEmpty()) {
            sb.append("(no page errors)\n");
        } else {
            errors.forEach(line -> sb.append(line).append('\n'));
        }
        return sb.toString();
    }

    @FunctionalInterface
    private interface ThrowingBytes {
        byte[] get() throws Exception;
    }
}
