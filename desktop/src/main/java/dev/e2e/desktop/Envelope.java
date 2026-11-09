package dev.e2e.desktop;

import java.util.Map;

/**
 * A validated agent-desktop JSON envelope. Required fields ({@code version},
 * {@code ok}) are guaranteed present and correctly typed by the time an
 * {@link Envelope} exists; {@code command} is nullable because malformed or
 * arg-parse envelopes may omit it. Exactly one of {@link #data()} /
 * {@link #error()} is non-null, matching {@link #ok()}.
 */
public final class Envelope {

    private final String version;
    private final boolean ok;
    private final String command;
    private final Map<String, Object> data;
    private final CliError error;

    Envelope(String version, boolean ok, String command,
             Map<String, Object> data, CliError error) {
        this.version = version;
        this.ok = ok;
        this.command = command;
        this.data = data;
        this.error = error;
    }

    /** Protocol/contract version string, e.g. {@code "2.6"}. */
    public String version() {
        return version;
    }

    public boolean ok() {
        return ok;
    }

    /** Command name echoed by the CLI, or null when the envelope omitted it. */
    public String command() {
        return command;
    }

    /** Command result object; present iff {@link #ok()}. */
    public Map<String, Object> data() {
        return data;
    }

    /** Structured failure; present iff {@code !ok()}. */
    public CliError error() {
        return error;
    }
}
