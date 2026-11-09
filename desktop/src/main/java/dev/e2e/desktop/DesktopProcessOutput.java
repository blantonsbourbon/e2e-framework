package dev.e2e.desktop;

/** Separately captured UTF-8 streams; byte counts include discarded bytes. */
public record DesktopProcessOutput(int exitCode, String stdout, String stderr,
                                   long stdoutBytes, long stderrBytes,
                                   boolean stdoutTruncated, boolean stderrTruncated) {}
