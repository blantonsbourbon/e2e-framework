package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.util.*;

/** A running process identified by PID and native process-generation token. */
public final class DesktopApplication {
    private final DesktopSession session;
    private final String name, processInstance;
    private final long pid;
    private final Ownership ownership;
    DesktopApplication(DesktopSession session, String name, long pid, String processInstance, Ownership ownership) {
        this.session = session; this.name = name; this.pid = pid; this.processInstance = processInstance; this.ownership = ownership;
    }
    public Ownership ownership() { return ownership; }
    public String name() { return name; }
    public long pid() { return pid; }
    public String processInstance() { return processInstance; }
    public DesktopWindow window(String exactTitle) { return select(Objects.requireNonNull(exactTitle), null); }
    public DesktopWindow windowById(String id) { return select(null, DesktopQuery.text(id)); }
    private DesktopWindow select(String title, String id) {
        TimeoutBudget budget = session.scope().actionBudget();
        int lastCount = 0;
        Throwable lastFailure = null;
        while (!budget.expired()) {
            JsonNode windows;
            try {
                windows = session.execute("list-windows", List.of("--app", name, "--timeout-ms",
                        Long.toString(Math.max(1, budget.requireRemaining("list-windows").toMillis()))), budget);
            } catch (DriverOperationException failure) {
                if (!"CALL_TIMEOUT".equals(failure.platformCode()) || !budget.expired()) throw failure;
                lastFailure = failure;
                break;
            }
            if (!windows.isArray()) throw new DriverProtocolException("list-windows must return an array");
            lastCount = windows.size();
            List<JsonNode> matches = new ArrayList<>();
            for (JsonNode w : windows) {
                if (identityMatches(w) && (title == null || title.equals(w.path("title").asText()))
                    && (id == null || id.equals(w.path("id").asText()))) matches.add(w);
            }
            if (matches.size() > 1) throw new LocatorAmbiguityException("Multiple windows match in " + name);
            if (matches.size() == 1)
                return new DesktopWindow(session, this, DesktopSession.requiredText(matches.get(0), "id"));
            long millis = Math.min(50, budget.remaining().toMillis());
            if (millis > 0) try { Thread.sleep(millis); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new DriverOperationException("Desktop window wait interrupted", interrupted);
            }
        }
        throw new LocatorTimeoutException("No matching window in " + name, lastFailure, "WINDOW_WAIT_TIMEOUT",
                Map.of("app", name, "pid", Long.toString(pid), "title", String.valueOf(title),
                        "windowId", String.valueOf(id), "observedWindows", Integer.toString(lastCount), "reason", "deadline expired"));
    }

    boolean identityMatches(JsonNode window) {
        return window.path("pid").isIntegralNumber() && window.path("pid").canConvertToLong()
            && window.path("pid").longValue() == pid && processInstance.equals(window.path("process_instance").asText())
            && name.equals(window.path("app_name").asText());
    }
}
