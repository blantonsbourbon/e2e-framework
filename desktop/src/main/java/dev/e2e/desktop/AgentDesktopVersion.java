package dev.e2e.desktop;

/**
 * Version identity reported by the {@code version} command. The two versions
 * are distinct and validated independently: {@link #contractVersion()} is the
 * JSON envelope protocol version (e.g. {@code "2.6"}) and
 * {@link #binaryVersion()} is the CLI's own release version (e.g.
 * {@code "1.0.1"}) found inside {@code data.version}.
 */
public record AgentDesktopVersion(
        String contractVersion,
        String binaryVersion,
        String os,
        String target) {
}
