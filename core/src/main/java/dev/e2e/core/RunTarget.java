package dev.e2e.core;
public enum RunTarget {
    WEB, DESKTOP, CROSS_PLATFORM;
    public boolean usesWeb() { return this != DESKTOP; }
    public boolean usesDesktop() { return this != WEB; }
}
