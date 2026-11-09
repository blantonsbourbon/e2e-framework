package dev.e2e.desktop;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded, per-client diagnostics journal for the agent-desktop CLI: an
 * action summary (every command the client attempted, with outcome), the
 * last non-empty stderr tail, and the most recent UIA snapshot per window.
 *
 * <p>{@link DesktopFailureEvidence} renders this journal into case evidence
 * when a case fails — the desktop counterpart of the URL/console/screenshot
 * bundle {@code WebFailureEvidence} captures for web cases.
 *
 * <p>Everything here is best-effort and bounded: action entries are capped,
 * stderr is tail-truncated, snapshots are serialized once (size-capped) and
 * kept only as the latest observation per window. Argument values that can
 * carry user input or secrets ({@code set-value}/{@code type}/… payloads,
 * {@code --value}/{@code --text}/{@code --env}/… flag values) are redacted
 * before they reach the journal, so evidence capture cannot leak credentials
 * into reports (spec: 敏感参数在序列化前排除或脱敏).
 *
 * <p>All methods are synchronized; a desktop session's calls are issued from
 * the owning test thread, so contention is minimal.
 */
public final class DesktopDiagnostics {

    /** Maximum retained action entries (oldest dropped first). */
    static final int MAX_ACTIONS = 200;
    /** Maximum retained characters of the last stderr capture. */
    static final int MAX_STDERR_CHARS = 8 * 1024;
    /** Maximum serialized size of one retained snapshot. */
    static final int MAX_SNAPSHOT_CHARS = 256 * 1024;
    /** Maximum number of distinct window snapshots retained. */
    static final int MAX_SNAPSHOTS = 16;
    /** Per-argument truncation for the action summary. */
    private static final int MAX_ARG_CHARS = 120;

    /** Commands whose trailing positional payloads are user input/secrets. */
    private static final Set<String> INPUT_COMMANDS = Set.of(
            "set-value", "type", "select", "press", "key", "key-down",
            "key-up", "mouse-click", "mouse-move");

    /**
     * Flags whose values are safe to keep in the action summary (identifiers,
     * enums, sizes). Every other flag value is redacted.
     */
    private static final Set<String> SAFE_VALUE_FLAGS = Set.of(
            "app", "window-id", "window", "property", "direction", "amount",
            "timeout", "cwd", "headed", "no-attach", "activate", "force",
            "exact", "count", "first", "last", "compact", "skeleton",
            "interactive-only", "times", "after-ms");

    private final Deque<String> actions = new ArrayDeque<>();
    private String lastStderr = "";
    private final Map<String, String> snapshots = new LinkedHashMap<>();

    public DesktopDiagnostics() {
    }

    /**
     * Records one CLI invocation attempt. {@code arguments} is the full
     * argument list handed to {@link AgentDesktopClient#execute} (command
     * name first); it is summarized with sensitive values redacted.
     */
    public synchronized void recordAction(String command,
                                          List<String> arguments,
                                          boolean ok, String errorCode) {
        StringBuilder line = new StringBuilder();
        line.append(actions.size() + 1).append(". ")
                .append(command == null || command.isBlank() ? "?" : command)
                .append(' ')
                .append(summarizeArgs(arguments))
                .append(ok ? " -> ok" : " -> FAIL")
                .append(ok || errorCode == null || errorCode.isBlank()
                        ? "" : "(" + errorCode + ")");
        actions.addLast(line.toString());
        while (actions.size() > MAX_ACTIONS) {
            actions.removeFirst();
        }
    }

    /** Retains the tail of one call's stderr (last non-blank wins). */
    public synchronized void recordStderr(String stderr) {
        if (stderr == null || stderr.isBlank()) {
            return;
        }
        lastStderr = stderr.length() <= MAX_STDERR_CHARS
                ? stderr
                : stderr.substring(stderr.length() - MAX_STDERR_CHARS);
    }

    /**
     * Retains the latest serialized form of a {@code snapshot} result for
     * {@code key} (conventionally {@code app/windowId}). Re-observing the
     * same window replaces the previous entry; the map is capped at
     * {@link #MAX_SNAPSHOTS} windows, evicting the oldest.
     */
    public synchronized void recordSnapshot(String key, Map<String, Object> data) {
        if (data == null) {
            return;
        }
        String json = writeJson(data);
        if (json.length() > MAX_SNAPSHOT_CHARS) {
            json = json.substring(0, MAX_SNAPSHOT_CHARS)
                    + "\n... <truncated> ...\n";
        }
        snapshots.remove(key);
        snapshots.put(key, json);
        while (snapshots.size() > MAX_SNAPSHOTS) {
            snapshots.remove(snapshots.keySet().iterator().next());
        }
    }

    /** Human-readable action summary for the evidence attachment. */
    public synchronized String actionSummary() {
        if (actions.isEmpty()) {
            return "(no agent-desktop commands recorded)\n";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : actions) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** Last captured stderr tail, or a placeholder when none was seen. */
    public synchronized String stderrTail() {
        return lastStderr.isEmpty()
                ? "(no agent-desktop stderr captured)\n" : lastStderr;
    }

    /** Latest serialized snapshot per window key ({@code app/windowId}). */
    public synchronized Map<String, String> snapshots() {
        return Map.copyOf(snapshots);
    }

    // ---------- argument summarization (redaction) ----------

    private static String summarizeArgs(List<String> arguments) {
        if (arguments == null || arguments.size() <= 1) {
            return "";
        }
        String command = arguments.get(0);
        boolean inputCommand = INPUT_COMMANDS.contains(command);
        List<String> parts = new ArrayList<>();
        for (int i = 1; i < arguments.size(); i++) {
            String arg = arguments.get(i);
            if (arg == null) {
                parts.add("<null>");
                continue;
            }
            if (arg.startsWith("--")) {
                String flag = arg.substring(2);
                parts.add("--" + flag);
                // A following non-flag token is this flag's value.
                if (i + 1 < arguments.size()
                        && arguments.get(i + 1) != null
                        && !arguments.get(i + 1).startsWith("-")) {
                    String value = arguments.get(++i);
                    parts.add(SAFE_VALUE_FLAGS.contains(flag)
                            ? truncate(value) : "<redacted>");
                }
                continue;
            }
            // Positional argument: refs (@snap:eN) and plain operands stay;
            // input payloads of value/key commands are redacted.
            if (inputCommand && !(arg.startsWith("@") || arg.matches("-?\\d+"))) {
                parts.add("<redacted>");
            } else {
                parts.add(truncate(arg));
            }
        }
        return String.join(" ", parts);
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        String flat = s.replace('\n', ' ').replace('\r', ' ');
        return flat.length() <= MAX_ARG_CHARS
                ? flat : flat.substring(0, MAX_ARG_CHARS) + "…";
    }

    // ---------- minimal JSON writer (snapshot serialization) ----------

    private static String writeJson(Object value) {
        StringBuilder sb = new StringBuilder(4096);
        writeValue(sb, value);
        return sb.toString();
    }

    private static void writeValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            writeString(sb, s);
        } else if (value instanceof Number || value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(':');
                writeValue(sb, e.getValue());
            }
            sb.append('}');
        } else if (value instanceof Iterable<?> iterable) {
            sb.append('[');
            boolean first = true;
            for (Object item : iterable) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeValue(sb, item);
            }
            sb.append(']');
        } else {
            writeString(sb, String.valueOf(value));
        }
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
