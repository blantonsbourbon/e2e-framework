package dev.e2e.desktop;

import dev.e2e.desktop.process.ProcessResult;

import java.util.Map;

/**
 * The outcome of one validated CLI call: the raw {@link ProcessResult} plus
 * the parsed {@link Envelope}. Only produced when exit status, envelope
 * success flag, protocol version and result presence all agree.
 */
public record CommandResult(ProcessResult process, Envelope envelope) {

    public boolean isOk() {
        return envelope.ok();
    }

    /** Result object, or an empty map when absent. */
    public Map<String, Object> data() {
        Map<String, Object> d = envelope.data();
        return d == null ? Map.of() : d;
    }

    public CliError error() {
        return envelope.error();
    }
}
