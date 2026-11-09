package dev.e2e.desktop;

import dev.e2e.core.config.AttachmentPolicy;
import dev.e2e.core.step.Evidence;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.FailureEvidenceHook;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Cross-cutting failure evidence for Desktop cases: when a case fails (body
 * or init), this hook publishes the diagnostics the session's
 * {@link AgentDesktopClient} journaled while it was still alive —
 *
 * <ul>
 *   <li>{@code desktop-actions.log}: the bounded action summary — every CLI
 *       command attempted with its outcome (user-input payloads and
 *       secret-bearing flag values are redacted by
 *       {@link DesktopDiagnostics});</li>
 *   <li>{@code desktop-stderr.log}: the tail of the last non-empty driver
 *       stderr capture;</li>
 *   <li>{@code desktop-snapshot-N-<window>.json}: the latest UIA snapshot
 *       observed per window before the failure.</li>
 * </ul>
 *
 * <p>Registration: {@link DesktopExtension} installs {@link #INSTANCE} into
 * {@code FailureEvidenceHooks} when the extension class initializes, so every
 * case in a JVM that uses the desktop integration gets failure capture with
 * no test-code changes. The hook is a no-op for cases that never created a
 * desktop session — it inspects
 * {@link CaseContext#desktopSessionIfPresent()} and never launches the
 * driver just to collect evidence.
 *
 * <p>Capture is best-effort per artifact, mirroring
 * {@code WebFailureEvidence}: a serialization problem does not lose the
 * evidence already attached, and any capture problem is rethrown after all
 * artifacts were attempted so the extension records it as a diagnostic — it
 * can never mask the primary failure.
 */
public final class DesktopFailureEvidence implements FailureEvidenceHook {

    /** Shared stateless instance registered by {@link DesktopExtension}. */
    public static final DesktopFailureEvidence INSTANCE =
            new DesktopFailureEvidence();

    private DesktopFailureEvidence() {
    }

    @Override
    public void onFailure(CaseContext context, Throwable failure) throws Exception {
        // attachments.policy=disabled suppresses all diagnostic capture —
        // snapshots/logs that cannot be reliably redacted are simply not
        // collected (spec: 截图、DOM/UIA 快照和日志可关闭或按策略处理).
        if (context.config().attachmentPolicy() == AttachmentPolicy.DISABLED) {
            return;
        }
        AutoCloseable candidate = context.desktopSessionIfPresent();
        if (!(candidate instanceof DesktopSession session) || session.isClosed()) {
            return;
        }
        DesktopDiagnostics diagnostics = session.diagnostics();

        List<Throwable> problems = new ArrayList<>();
        // Cheap text evidence first; snapshots last (largest artifacts).
        capture(context, problems, "desktop-actions.log", "text/plain",
                "log", () -> diagnostics.actionSummary().getBytes(StandardCharsets.UTF_8));
        capture(context, problems, "desktop-stderr.log", "text/plain",
                "log", () -> diagnostics.stderrTail().getBytes(StandardCharsets.UTF_8));
        // UIA snapshots may render credential-bearing controls; like
        // screenshots they are suppressed when sensitive evidence capture is
        // disabled (attachments.sensitive-screenshots=false).
        if (context.config().sensitiveScreenshots()) {
            int index = 0;
            for (Map.Entry<String, String> snapshot : diagnostics.snapshots().entrySet()) {
                index++;
                String key = snapshot.getKey();
                capture(context, problems,
                        "desktop-snapshot-" + index + "-" + fileSafe(key) + ".json",
                        "application/json", "snapshot",
                        () -> snapshot.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }

        if (!problems.isEmpty()) {
            IllegalStateException aggregate = new IllegalStateException(
                    "Desktop failure evidence partially captured ("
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

    /** Reduces a {@code app/windowId} key to a safe attachment-name fragment. */
    private static String fileSafe(String key) {
        String slug = key == null ? "unknown"
                : key.replaceAll("[^A-Za-z0-9._-]+", "_");
        return slug.length() <= 80 ? slug : slug.substring(0, 80);
    }

    @FunctionalInterface
    private interface ThrowingBytes {
        byte[] get() throws Exception;
    }
}
