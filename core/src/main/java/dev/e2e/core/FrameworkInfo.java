package dev.e2e.core;

/**
 * Static identity of the framework artifact: name, version and the Java baseline
 * the modules are compiled against. Pure metadata with no framework-specific deps.
 */
public record FrameworkInfo(String name, String version, int javaBaseline) {

    public static FrameworkInfo current() {
        return new FrameworkInfo("e2e-framework", "0.1.0-SNAPSHOT", 17);
    }
}
