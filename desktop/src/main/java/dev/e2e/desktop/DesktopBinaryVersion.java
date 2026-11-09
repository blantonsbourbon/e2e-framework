package dev.e2e.desktop;

/** Native binary identity, distinct from the envelope protocol version. */
public record DesktopBinaryVersion(String version, String target, String os) {}
