package dev.e2e.desktop;

/** Scroll directions accepted by {@code scroll --direction}. */
public enum ScrollDirection {
    UP("up"),
    DOWN("down"),
    LEFT("left"),
    RIGHT("right");

    private final String cliName;

    ScrollDirection(String cliName) {
        this.cliName = cliName;
    }

    String cliName() {
        return cliName;
    }
}
