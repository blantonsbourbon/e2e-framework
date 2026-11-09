package dev.e2e.desktop;

import dev.e2e.desktop.json.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stateful UI-protocol double for the typed desktop API, launched through the
 * real {@link AgentDesktopClient} → {@link ProcessBuilder} → JSON-envelope
 * path. Activated when the child environment carries
 * {@code FAKE_AGENT_DESKTOP_UI=1} (set via {@code AgentDesktopConfig.environment});
 * without it {@link FakeAgentDesktop} keeps its legacy one-shot scenarios.
 *
 * <p>Protocol assumptions encoded here (mirroring agent-desktop contract
 * v2.6):
 * <ul>
 *   <li>{@code snapshot --app N --window-id ID} returns
 *       {@code data.{app,snapshot_id,ref_count,complete,window,tree}}; refs are
 *       {@code @<snapshot_id>:eN} allocated depth-first to actionable nodes and
 *       persisted under {@code snapshots/} in the state root.</li>
 *   <li>Ref commands re-identify the element from saved identity (role, name,
 *       native_id — never value/bounds): gone → {@code STALE_REF}, several
 *       live matches → {@code AMBIGUOUS_TARGET}, missing snapshot →
 *       {@code SNAPSHOT_NOT_FOUND}.</li>
 *   <li>Every error envelope carries {@code error.disposition.{delivery,retry}};
 *       {@code STALE_REF}/{@code SNAPSHOT_NOT_FOUND}/{@code TIMEOUT}/
 *       {@code APP_UNRESPONSIVE} carry a {@code recovery} strategy when retry
 *       is safe.</li>
 *   <li>{@code list-windows} returns a bare JSON array as {@code data} (the
 *       process layer normalizes it to {@code {"items":[...]}}).</li>
 *   <li>State lives under {@code AGENT_DESKTOP_HOME}: {@code state.json}
 *       (apps+windows), {@code trees/<window>.json}, {@code fixtures/<app>.json}
 *       (launch blueprints, including {@code windowTemplates} materialized
 *       by {@code openWindow}/{@code closeWindow} node effects),
 *       {@code snapshots/}, {@code script.json} (error
 *       injection, delayed mutations, forced incomplete observations).</li>
 * </ul>
 */
final class FakeAgentDesktopUi {

    private FakeAgentDesktopUi() {
    }

    // ---------- roles that receive refs even without explicit actions ----------
    private static final Set<String> INTERACTIVE_ROLES = Set.of(
            "button", "cell", "checkbox", "colorwell", "combobox", "dockitem",
            "incrementor", "link", "listbox", "menubutton", "menuitem",
            "option", "radiobutton", "slider", "switch", "tab", "textfield",
            "treeitem");

    private static final Set<String> BOOL_FLAGS = Set.of(
            "no-attach", "activate", "force", "exact", "count", "first",
            "last", "compact", "skeleton", "interactive-only", "headed");

    // ================================================================ entry

    // Global mode flags that may precede the command name (e.g. the
    // --headed prefix AgentDesktopConfig adds for foreground input).
    private static boolean headed;

    static void run(String[] args) {
        try {
            // Strip leading global flags; the command is the first
            // non-flag argument.
            int i = 0;
            while (i < args.length && args[i].startsWith("--")) {
                if ("--headed".equals(args[i])) {
                    headed = true;
                } else if ("--headless".equals(args[i])) {
                    headed = false;
                }
                i++;
            }
            String command = i >= args.length ? "" : args[i];
            String[] rest = new String[Math.max(0, args.length - i - 1)];
            if (rest.length > 0) {
                System.arraycopy(args, i + 1, rest, 0, rest.length);
            }
            dispatch(command, rest);
        } catch (FakeFailure f) {
            failEnvelope(f.code, f.getMessage(), f.delivery, f.retry,
                    f.details, f.recovery);
        } catch (Exception e) {
            failEnvelope("INTERNAL", String.valueOf(e), "unknown", "unsafe",
                    null, null);
        }
    }

    private static void dispatch(String command, String[] args) {
        // Scripted error injection is consumed before the command executes.
        consumeScriptError(command);
        applyDelayedOps();
        switch (command) {
            case "version" -> {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("version", "1.0.1");
                data.put("os", "linux");
                data.put("target", "x86_64");
                data.put("headed", headed);
                emitOk("version", data);
            }
            case "launch" -> launch(args);
            case "close-app" -> closeApp(args);
            case "list-apps" -> listApps(args);
            case "list-windows" -> listWindows(args);
            case "focus-window", "resize-window", "move-window",
                 "minimize", "maximize", "restore" -> windowOp(command, args);
            case "snapshot" -> snapshot(args);
            case "find" -> find(args);
            case "get" -> get(args);
            case "is" -> is(args);
            case "click", "double-click", "triple-click", "right-click",
                 "set-value", "type", "clear", "focus", "select", "toggle",
                 "check", "uncheck", "expand", "collapse", "scroll",
                 "scroll-to" -> refAction(command, args);
            default -> failEnvelope("INVALID_ARGS",
                    "unknown command '" + command + "'", "not_delivered", "safe",
                    null, null);
        }
    }

    // ================================================================ args

    private record ParsedArgs(List<String> positional, Map<String, List<String>> flags) {
    }

    private static ParsedArgs parseArgs(String[] args) {
        List<String> pos = new ArrayList<>();
        Map<String, List<String>> flags = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--")) {
                String key = a.substring(2);
                if (BOOL_FLAGS.contains(key)) {
                    flags.computeIfAbsent(key, k -> new ArrayList<>()).add("true");
                } else if (i + 1 < args.length) {
                    flags.computeIfAbsent(key, k -> new ArrayList<>()).add(args[++i]);
                } else {
                    flags.computeIfAbsent(key, k -> new ArrayList<>()).add("");
                }
            } else if (a.startsWith("-") && a.length() > 1 && !a.startsWith("--")) {
                // short flags like -i
                flags.computeIfAbsent(a.substring(1), k -> new ArrayList<>()).add("true");
            } else {
                pos.add(a);
            }
        }
        return new ParsedArgs(pos, flags);
    }

    private static String flag(ParsedArgs p, String key) {
        List<String> v = p.flags.get(key);
        return v == null || v.isEmpty() ? null : v.get(v.size() - 1);
    }

    private static boolean has(ParsedArgs p, String key) {
        return p.flags.containsKey(key);
    }

    private static String requirePos(ParsedArgs p, int index, String what) {
        if (index >= p.positional.size()) {
            throw new FakeFailure("INVALID_ARGS", "missing " + what,
                    "not_delivered", "safe", null, null);
        }
        return p.positional.get(index);
    }

    // ================================================================ state

    private static Path root() {
        String home = System.getenv("AGENT_DESKTOP_HOME");
        if (home != null && !home.isBlank()) {
            return Path.of(home);
        }
        return Path.of(System.getProperty("java.io.tmpdir"), "fake-agent-desktop");
    }

    private static Path file(String name) {
        return root().resolve(name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadJson(Path path, Map<String, Object> def) {
        try {
            if (!Files.exists(path)) {
                return def == null ? null : new LinkedHashMap<>(def);
            }
            return Json.parseObject(Files.readString(path));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }

    private static void saveJson(Path path, Object data) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, emit(data));
        } catch (IOException e) {
            throw new IllegalStateException("cannot write " + path, e);
        }
    }

    private static Map<String, Object> state() {
        return loadJson(file("state.json"), Map.of());
    }

    private static void saveState(Map<String, Object> state) {
        saveJson(file("state.json"), state);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> apps(Map<String, Object> state) {
        return (Map<String, Object>) state.computeIfAbsent("apps",
                k -> new LinkedHashMap<>());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> windows(Map<String, Object> state) {
        return (Map<String, Object>) state.computeIfAbsent("windows",
                k -> new LinkedHashMap<>());
    }

    private static Map<String, Object> script() {
        return loadJson(file("script.json"), Map.of());
    }

    private static void saveScript(Map<String, Object> script) {
        saveJson(file("script.json"), script);
    }

    private static String fixtureKey(String app) {
        String base = app;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        return base.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_");
    }

    private static Map<String, Object> fixture(String app) {
        return loadJson(file("fixtures/" + fixtureKey(app) + ".json"), null);
    }

    private static Map<String, Object> treeOf(String windowId) {
        return loadJson(file("trees/" + windowId + ".json"), Map.of());
    }

    private static void saveTree(String windowId, Map<String, Object> tree) {
        saveJson(file("trees/" + windowId + ".json"), tree);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(Map<String, Object> m) {
        return (Map<String, Object>) Json.parse(emit(m));
    }

    // ================================================================ script

    private static void consumeScriptError(String command) {
        Map<String, Object> script = script();
        List<Object> errors = Json.asList(script.get("errors"));
        if (errors == null) {
            return;
        }
        boolean changed = false;
        for (Object eo : errors) {
            Map<String, Object> e = Json.asObject(eo);
            if (e == null || !command.equals(Json.str(e, "command"))) {
                continue;
            }
            Double times = Json.num(e, "times");
            long remaining = times == null ? 1 : times.longValue();
            if (remaining <= 0) {
                continue;
            }
            e.put("times", remaining - 1);
            changed = true;
            saveScript(script);
            String delivery = Json.str(e, "delivery");
            String retry = Json.str(e, "retry");
            Map<String, Object> details = Json.obj(e, "details");
            throw new FakeFailure(Json.str(e, "code") == null
                            ? "ACTION_FAILED" : Json.str(e, "code"),
                    Json.str(e, "message") == null
                            ? "scripted failure for " + command
                            : Json.str(e, "message"),
                    delivery == null ? "not_delivered" : delivery,
                    retry == null ? "safe" : retry, details, recoveryFor(
                            Json.str(e, "code")));
        }
        if (changed) {
            saveScript(script);
        }
    }

    private static Map<String, Object> recoveryFor(String code) {
        if (code == null) {
            return null;
        }
        return switch (code) {
            case "STALE_REF", "SNAPSHOT_NOT_FOUND" -> Map.of(
                    "strategy", "refresh_snapshot_then_retry_original",
                    "retryable", true, "requires_fresh_snapshot", true);
            case "TIMEOUT", "APP_UNRESPONSIVE" -> Map.of(
                    "strategy", "inspect_state_then_retry_original",
                    "retryable", true);
            default -> null;
        };
    }

    private static void applyDelayedOps() {
        Map<String, Object> script = script();
        List<Object> delayed = Json.asList(script.get("delayedOps"));
        if (delayed == null) {
            return;
        }
        Map<String, Object> state = state();
        Double created = Json.num(state, "createdAt");
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Object dObj : delayed) {
            Map<String, Object> d = Json.asObject(dObj);
            if (d == null || Boolean.TRUE.equals(Json.bool(d, "applied"))) {
                continue;
            }
            Double after = Json.num(d, "afterMs");
            if (after == null || created == null
                    || now - created.longValue() < after.longValue()) {
                continue;
            }
            List<Object> ops = Json.asList(d.get("ops"));
            if (ops != null) {
                for (Object op : ops) {
                    applyScriptOp(Json.asObject(op), state);
                }
            }
            d.put("applied", true);
            changed = true;
        }
        if (changed) {
            saveScript(script);
            saveState(state);
        }
    }

    // ================================================================ app/window commands

    private static void launch(String[] args) {
        ParsedArgs p = parseArgs(args);
        String appArg = requirePos(p, 0, "APP");
        boolean noAttach = has(p, "no-attach");
        Map<String, Object> state = state();
        if (state.get("createdAt") == null) {
            state.put("createdAt", System.currentTimeMillis());
        }
        Map<String, Object> fixture = fixture(appArg);
        String appName = appArg;
        Map<String, Object> appInfo = fixture == null ? null : Json.obj(fixture, "app");
        if (appInfo != null && Json.str(appInfo, "name") != null) {
            appName = Json.str(appInfo, "name");
        } else {
            appName = fixtureKey(appArg);
        }
        Map<String, Object> appMap = apps(state);
        Map<String, Object> existing = Json.asObject(appMap.get(appName));
        if (existing != null && !noAttach) {
            // Attach to the running instance; report its first window if any.
            saveState(state);
            Map<String, Object> data = launchData(appName, existing);
            for (Map.Entry<String, Object> e : windows(state).entrySet()) {
                Map<String, Object> w = Json.asObject(e.getValue());
                if (w != null && appName.equals(w.get("app"))) {
                    data.put("window", windowJson(w));
                    break;
                }
            }
            emitOk("launch", data);
            return;
        }

        long pid = 20000 + appMap.size() * 100 + 1;
        Map<String, Object> appEntry = new LinkedHashMap<>();
        appEntry.put("pid", pid);
        appEntry.put("process_instance", "fake-" + pid);
        appEntry.put("path", appArg);
        appMap.put(appName, appEntry);

        Map<String, Object> winMap = windows(state);
        List<Object> fixtureWindows = fixture == null ? null
                : Json.asList(fixture.get("windows"));
        String firstWindowId = null;
        if (fixtureWindows == null || fixtureWindows.isEmpty()) {
            Map<String, Object> w = newWindow(appName, pid, "w1", "Main", null);
            winMap.put("w1", w);
            saveTree("w1", Map.of("role", "window", "name", "Main",
                    "children", List.of()));
            firstWindowId = "w1";
        } else {
            int i = 0;
            for (Object wo : fixtureWindows) {
                Map<String, Object> fw = Json.asObject(wo);
                if (fw == null) {
                    continue;
                }
                i++;
                String wid = Json.str(fw, "id") != null
                        ? Json.str(fw, "id") : "w" + i;
                String title = Json.str(fw, "title") != null
                        ? Json.str(fw, "title") : "Window " + i;
                winMap.put(wid, newWindow(appName, pid, wid, title, fw));
                Map<String, Object> tree = Json.obj(fw, "tree");
                saveTree(wid, tree == null
                        ? Map.of("role", "window", "name", title, "children", List.of())
                        : deepCopy(tree));
                if (firstWindowId == null) {
                    firstWindowId = wid;
                }
            }
        }
        saveState(state);
        Map<String, Object> data = launchData(appName, appEntry);
        Map<String, Object> first = Json.asObject(winMap.get(firstWindowId));
        if (first != null) {
            data.put("window", windowJson(first));
        }
        emitOk("launch", data);
    }

    private static Map<String, Object> newWindow(String app, long pid, String id,
                                                 String title, Map<String, Object> fixtureWindow) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("id", id);
        w.put("title", title);
        w.put("app", app);
        w.put("app_name", app);
        w.put("pid", pid);
        w.put("process_instance", "fake-" + pid);
        Object visibleFlag = fixtureWindow == null ? null
                : fixtureWindow.get("visible");
        w.put("visible", visibleFlag instanceof Boolean b ? b : true);
        w.put("is_focused", false);
        w.put("accessible", true);
        w.put("minimized", false);
        w.put("bounds", Map.of("x", 0.0, "y", 0.0, "width", 800.0, "height", 600.0));
        if (fixtureWindow != null && Json.bool(fixtureWindow, "incomplete") != null) {
            w.put("incomplete", Json.bool(fixtureWindow, "incomplete"));
        }
        return w;
    }

    private static Map<String, Object> windowJson(Map<String, Object> w) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : List.of("id", "title", "app_name", "pid", "process_instance",
                "visible", "is_focused", "accessible", "minimized", "bounds")) {
            if (w.containsKey(k)) {
                out.put(k, w.get(k));
            }
        }
        return out;
    }

    private static Map<String, Object> launchData(String appName,
                                                  Map<String, Object> appEntry) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("app", appName);
        data.put("pid", appEntry.get("pid"));
        data.put("process_instance", appEntry.get("process_instance"));
        return data;
    }

    private static void closeApp(String[] args) {
        ParsedArgs p = parseArgs(args);
        String app = requirePos(p, 0, "APP");
        Map<String, Object> state = state();
        Map<String, Object> appMap = apps(state);
        if (!appMap.containsKey(app)) {
            throw new FakeFailure("APP_NOT_FOUND", "no running app '" + app + "'",
                    "not_delivered", "safe", null, recoveryFor("APP_UNRESPONSIVE"));
        }
        appMap.remove(app);
        Map<String, Object> winMap = windows(state);
        List<String> doomed = new ArrayList<>();
        for (Map.Entry<String, Object> e : winMap.entrySet()) {
            Map<String, Object> w = Json.asObject(e.getValue());
            if (w != null && app.equals(Json.str(w, "app"))) {
                doomed.add(e.getKey());
            }
        }
        for (String id : doomed) {
            winMap.remove(id);
            try {
                Files.deleteIfExists(file("trees/" + id + ".json"));
            } catch (IOException ignored) {
            }
        }
        saveState(state);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("action", "close-app");
        data.put("app", app);
        data.put("method", has(p, "force") ? "force" : "graceful");
        data.put("disposition", Map.of("delivery", "delivered_verified",
                "retry", "unsafe"));
        emitOk("close-app", data);
    }

    private static void listApps(String[] args) {
        ParsedArgs p = parseArgs(args);
        String filter = flag(p, "app");
        Map<String, Object> state = state();
        List<Object> out = new ArrayList<>();
        for (Map.Entry<String, Object> e : apps(state).entrySet()) {
            if (filter != null && !filter.equalsIgnoreCase(e.getKey())) {
                continue;
            }
            Map<String, Object> a = Json.asObject(e.getValue());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", e.getKey());
            item.put("pid", a == null ? null : a.get("pid"));
            item.put("process_instance", a == null ? null : a.get("process_instance"));
            item.put("presentation", "foreground");
            out.add(item);
        }
        emitOk("list-apps", Map.of("apps", out));
    }

    private static void listWindows(String[] args) {
        ParsedArgs p = parseArgs(args);
        String app = flag(p, "app");
        Map<String, Object> state = state();
        List<Object> out = new ArrayList<>();
        for (Map.Entry<String, Object> e : windows(state).entrySet()) {
            Map<String, Object> w = Json.asObject(e.getValue());
            if (w == null) {
                continue;
            }
            if (app != null && !app.equalsIgnoreCase(String.valueOf(w.get("app")))) {
                continue;
            }
            out.add(windowJson(w));
        }
        // Real CLI returns a bare array as `data`.
        emitOkRaw("list-windows", out);
    }

    private static void windowOp(String command, String[] args) {
        ParsedArgs p = parseArgs(args);
        Map<String, Object> state = state();
        Map<String, Object> w = findWindow(state, flag(p, "window-id"), flag(p, "app"));
        switch (command) {
            case "focus-window" -> {
                for (Object wo : windows(state).values()) {
                    Map<String, Object> other = Json.asObject(wo);
                    if (other != null) {
                        other.put("is_focused", false);
                    }
                }
                w.put("is_focused", true);
            }
            case "resize-window" -> {
                String width = flag(p, "width");
                String height = flag(p, "height");
                if (width != null || height != null) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> bounds = new LinkedHashMap<>(
                            Json.asObject(w.get("bounds")) == null
                                    ? Map.of() : Json.asObject(w.get("bounds")));
                    if (width != null) {
                        bounds.put("width", Double.parseDouble(width));
                    }
                    if (height != null) {
                        bounds.put("height", Double.parseDouble(height));
                    }
                    w.put("bounds", bounds);
                }
            }
            case "move-window" -> {
                String x = flag(p, "x");
                String y = flag(p, "y");
                if (x != null || y != null) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> bounds = new LinkedHashMap<>(
                            Json.asObject(w.get("bounds")) == null
                                    ? Map.of() : Json.asObject(w.get("bounds")));
                    if (x != null) {
                        bounds.put("x", Double.parseDouble(x));
                    }
                    if (y != null) {
                        bounds.put("y", Double.parseDouble(y));
                    }
                    w.put("bounds", bounds);
                }
            }
            case "minimize" -> w.put("minimized", true);
            case "maximize" -> w.put("maximized", true);
            case "restore" -> {
                w.put("minimized", false);
                w.put("maximized", false);
            }
            default -> { }
        }
        saveState(state);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("action", command);
        data.put("window", windowJson(w));
        data.put("disposition", Map.of("delivery", "delivered_verified",
                "retry", "unsafe"));
        emitOk(command, data);
    }

    private static Map<String, Object> findWindow(Map<String, Object> state,
                                                  String windowId, String app) {
        Map<String, Object> winMap = windows(state);
        if (windowId != null) {
            Map<String, Object> w = Json.asObject(winMap.get(windowId));
            if (w == null || (app != null
                    && !app.equalsIgnoreCase(String.valueOf(w.get("app"))))) {
                throw new FakeFailure("WINDOW_NOT_FOUND",
                        "window '" + windowId + "' not found",
                        "not_delivered", "safe", null, null);
            }
            return w;
        }
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (Map.Entry<String, Object> e : winMap.entrySet()) {
            Map<String, Object> w = Json.asObject(e.getValue());
            if (w == null) {
                continue;
            }
            if (app == null
                    || app.equalsIgnoreCase(String.valueOf(w.get("app")))) {
                candidates.add(w);
            }
        }
        if (candidates.isEmpty()) {
            throw new FakeFailure("WINDOW_NOT_FOUND",
                    app == null ? "no focused window" : "no window for app '" + app + "'",
                    "not_delivered", "safe", null, null);
        }
        List<Map<String, Object>> narrowed = narrow(candidates);
        if (narrowed.size() != 1) {
            List<Object> cand = new ArrayList<>();
            for (Map<String, Object> w : narrowed) {
                cand.add(Map.of("id", String.valueOf(w.get("id")),
                        "title", String.valueOf(w.get("title"))));
            }
            throw new FakeFailure("AMBIGUOUS_TARGET",
                    narrowed.size() + " windows match; pass --window-id",
                    "not_delivered", "safe", Map.of("candidates", cand), null);
        }
        return narrowed.get(0);
    }

    private static List<Map<String, Object>> narrow(List<Map<String, Object>> candidates) {
        if (candidates.size() <= 1) {
            return candidates;
        }
        List<Map<String, Object>> visible = filter(candidates, "visible");
        if (visible.size() == 1) {
            return visible;
        }
        List<Map<String, Object>> focused = filter(candidates, "is_focused");
        if (focused.size() == 1) {
            return focused;
        }
        List<Map<String, Object>> accessible = filter(candidates, "accessible");
        if (accessible.size() == 1) {
            return accessible;
        }
        return candidates;
    }

    private static List<Map<String, Object>> filter(List<Map<String, Object>> in,
                                                    String flag) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> w : in) {
            if (Boolean.TRUE.equals(w.get(flag))) {
                out.add(w);
            }
        }
        return out.isEmpty() ? in : out;
    }

    // ================================================================ observation

    private static void snapshot(String[] args) {
        ParsedArgs p = parseArgs(args);
        Map<String, Object> state = state();
        Map<String, Object> w = findWindow(state, flag(p, "window-id"), flag(p, "app"));
        String wid = String.valueOf(w.get("id"));
        Map<String, Object> tree = treeOf(wid);

        boolean incomplete = Boolean.TRUE.equals(w.get("incomplete"))
                || Boolean.TRUE.equals(script().get("incomplete"));

        // Assign refs depth-first against a pre-generated snapshot id.
        String snapshotId = "s" + Long.toString(System.nanoTime(), 36)
                + Integer.toString(countNodes(tree) % 97, 36);
        Map<String, Object> refmap = new LinkedHashMap<>();
        int[] counter = {0};
        Map<String, Object> outTree = emitNode(tree, refmap, counter, snapshotId);
        withPaths(refmap, tree);

        Map<String, Object> snapFile = new LinkedHashMap<>();
        snapFile.put("app", w.get("app"));
        snapFile.put("window_id", wid);
        snapFile.put("refmap", refmap);
        saveJson(file("snapshots/" + snapshotId + ".json"), snapFile);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("app", w.get("app"));
        data.put("window", windowJson(w));
        data.put("snapshot_id", snapshotId);
        data.put("ref_count", counter[0]);
        data.put("complete", !incomplete);
        if (incomplete) {
            data.put("truncated", true);
            data.put("nodes_observed", countNodes(tree));
        }
        data.put("tree", outTree);
        emitOk("snapshot", data);
    }

    private static int countNodes(Map<String, Object> node) {
        int n = 1;
        List<Object> children = Json.asList(node.get("children"));
        if (children != null) {
            for (Object c : children) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    n += countNodes(cm);
                }
            }
        }
        return n;
    }

    private static boolean actionable(Map<String, Object> node) {
        if (Boolean.TRUE.equals(node.get("interactive"))) {
            return true;
        }
        String role = Json.str(node, "role");
        if (role != null && INTERACTIVE_ROLES.contains(role.toLowerCase(java.util.Locale.ROOT))) {
            return true;
        }
        List<Object> actions = Json.asList(node.get("actions"));
        return actions != null && !actions.isEmpty();
    }

    private static Map<String, Object> emitNode(Map<String, Object> node,
                                                Map<String, Object> refmap, int[] counter,
                                                String snapshotId) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : List.of("role", "name", "value", "description")) {
            Object v = node.get(k);
            if (v != null) {
                out.put(k, v);
            }
        }
        Object nid = node.get("native_id");
        if (nid instanceof String s) {
            out.put("native_id", Map.of("kind", "uia_automation_id", "value", s));
        } else if (nid instanceof Map) {
            out.put("native_id", nid);
        }
        List<Object> states = Json.asList(node.get("states"));
        if (states != null && !states.isEmpty()) {
            out.put("states", states);
        }
        List<Object> actions = Json.asList(node.get("actions"));
        if (actions != null && !actions.isEmpty()) {
            out.put("available_actions", actions);
        }
        if (actionable(node)) {
            counter[0]++;
            String key = "e" + counter[0];
            out.put("ref_id", "@" + snapshotId + ":" + key);
            refmap.put(key, refEntry(node));
        }
        if (node.containsKey("children_count")) {
            out.put("children_count", node.get("children_count"));
        }
        if (Boolean.TRUE.equals(node.get("subtree_truncated"))) {
            out.put("subtree_truncated", true);
        }
        List<Object> children = Json.asList(node.get("children"));
        if (children != null && !children.isEmpty()) {
            List<Object> outChildren = new ArrayList<>();
            for (Object c : children) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    outChildren.add(emitNode(cm, refmap, counter, snapshotId));
                }
            }
            out.put("children", outChildren);
        }
        return out;
    }

    private static Map<String, Object> refEntry(Map<String, Object> node) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("role", node.get("role"));
        entry.put("name", node.get("name"));
        entry.put("native_id", node.get("native_id"));
        return entry;
    }

    // find --app/--window-id scoped search; returns matches with refs from a NEW snapshot
    private static void find(String[] args) {
        ParsedArgs p = parseArgs(args);
        Map<String, Object> state = state();
        Map<String, Object> w = findWindow(state, flag(p, "window-id"), flag(p, "app"));
        String wid = String.valueOf(w.get("id"));
        Map<String, Object> tree = treeOf(wid);

        // Emit a fresh snapshot-shaped tree so every match carries a qualified ref.
        String snapshotId = "s" + Long.toString(System.nanoTime(), 36)
                + Integer.toString(countNodes(tree) % 97, 36);
        Map<String, Object> refmap = new LinkedHashMap<>();
        int[] counter = {0};
        Map<String, Object> outTree = emitNode(tree, refmap, counter, snapshotId);
        withPaths(refmap, tree);
        Map<String, Object> snapFile = new LinkedHashMap<>();
        snapFile.put("app", w.get("app"));
        snapFile.put("window_id", wid);
        snapFile.put("refmap", refmap);
        saveJson(file("snapshots/" + snapshotId + ".json"), snapFile);

        List<Object> matches = new ArrayList<>();
        collectFindMatches(outTree, p, matches);
        if (has(p, "count")) {
            emitOk("find", Map.of("count", matches.size()));
        } else if (has(p, "first") || has(p, "last")
                || flag(p, "nth") != null) {
            int idx = has(p, "last") ? matches.size() - 1
                    : flag(p, "nth") != null ? Integer.parseInt(flag(p, "nth"))
                    : 0;
            if (idx < 0 || idx >= matches.size()) {
                throw new FakeFailure("ELEMENT_NOT_FOUND",
                        "no match at index " + idx, "not_delivered", "safe",
                        null, null);
            }
            emitOk("find", Map.of("match", matches.get(idx),
                    "snapshot_id", snapshotId));
        } else {
            emitOk("find", Map.of("matches", matches,
                    "snapshot_id", snapshotId));
        }
    }

    private static void collectFindMatches(Map<String, Object> node, ParsedArgs p,
                                           List<Object> out) {
        if (matchesFind(node, p)) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (String k : List.of("role", "name", "value", "ref_id",
                    "description")) {
                if (node.get(k) != null) {
                    m.put(k, node.get(k));
                }
            }
            Object nid = node.get("native_id");
            if (nid != null) {
                m.put("native_id", nid);
            }
            m.put("interactive", node.get("ref_id") != null);
            out.add(m);
        }
        List<Object> children = Json.asList(node.get("children"));
        if (children != null) {
            for (Object c : children) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    collectFindMatches(cm, p, out);
                }
            }
        }
    }

    private static boolean matchesFind(Map<String, Object> node, ParsedArgs p) {
        boolean any = false;
        String role = flag(p, "role");
        if (role != null) {
            any = true;
            if (!role.equalsIgnoreCase(String.valueOf(node.get("role")))) {
                return false;
            }
        }
        String name = flag(p, "name");
        if (name != null) {
            any = true;
            Object actualObj = node.get("name");
            String actual = actualObj == null ? "" : String.valueOf(actualObj);
            boolean ok = has(p, "exact")
                    ? name.equalsIgnoreCase(actual)
                    : actual.toLowerCase(java.util.Locale.ROOT)
                            .contains(name.toLowerCase(java.util.Locale.ROOT));
            if (!ok) {
                return false;
            }
        }
        String nativeId = flag(p, "native-id");
        if (nativeId != null) {
            any = true;
            String actual = nativeIdValue(node.get("native_id"));
            if (!nativeId.equals(actual)) {
                return false;
            }
        }
        String value = flag(p, "value");
        if (value != null) {
            any = true;
            Object actualObj = node.get("value");
            String actual = actualObj == null ? "" : String.valueOf(actualObj);
            if (!value.equalsIgnoreCase(actual)) {
                return false;
            }
        }
        String text = flag(p, "text");
        if (text != null) {
            any = true;
            String hay = (String.valueOf(node.get("name")) + " "
                    + String.valueOf(node.get("value")) + " "
                    + String.valueOf(node.get("description")))
                    .toLowerCase(java.util.Locale.ROOT);
            if (!hay.contains(text.toLowerCase(java.util.Locale.ROOT))) {
                return false;
            }
        }
        String description = flag(p, "description");
        if (description != null) {
            any = true;
            Object actualObj = node.get("description");
            String actual = actualObj == null ? "" : String.valueOf(actualObj);
            if (!description.equalsIgnoreCase(actual)) {
                return false;
            }
        }
        return any;
    }

    private static String nativeIdValue(Object nid) {
        if (nid instanceof String s) {
            return s;
        }
        Map<String, Object> m = Json.asObject(nid);
        return m == null ? null : Json.str(m, "value");
    }

    // ================================================================ ref resolution & actions

    private record Resolved(Map<String, Object> node, Map<String, Object> window,
                            String snapshotId, Map<String, Object> tree,
                            Map<String, Object> state) {
    }

    private static Resolved resolveRef(String ref) {
        if (ref == null || !ref.startsWith("@")) {
            throw new FakeFailure("INVALID_ARGS",
                    "expected @<snapshot_id>:e<N> ref, got '" + ref + "'",
                    "not_delivered", "safe", null, null);
        }
        int colon = ref.indexOf(':');
        if (colon < 0) {
            throw new FakeFailure("INVALID_ARGS",
                    "bare ref '" + ref + "' is not accepted; use @<snapshot>:eN",
                    "not_delivered", "safe", null, null);
        }
        String snapshotId = ref.substring(1, colon);
        String key = ref.substring(colon + 1); // eN
        Map<String, Object> snapFile = loadJson(
                file("snapshots/" + snapshotId + ".json"), null);
        if (snapFile == null) {
            throw new FakeFailure("SNAPSHOT_NOT_FOUND",
                    "snapshot '" + snapshotId + "' not found",
                    "not_delivered", "safe", null, recoveryFor("SNAPSHOT_NOT_FOUND"));
        }
        Map<String, Object> refmap = Json.obj(snapFile, "refmap");
        Map<String, Object> entry = refmap == null ? null
                : Json.asObject(refmap.get(key));
        if (entry == null) {
            throw new FakeFailure("STALE_REF",
                    "ref '" + ref + "' is not in snapshot '" + snapshotId + "'",
                    "not_delivered", "safe",
                    Map.of("kind", "saved_ref_absent"),
                    recoveryFor("STALE_REF"));
        }
        String wid = Json.str(snapFile, "window_id");
        Map<String, Object> state = state();
        Map<String, Object> w = wid == null ? null
                : Json.asObject(windows(state).get(wid));
        if (w == null) {
            throw new FakeFailure("STALE_REF",
                    "window of snapshot '" + snapshotId + "' is gone",
                    "not_delivered", "safe",
                    Map.of("kind", "retained_object_stale"),
                    recoveryFor("STALE_REF"));
        }
        Map<String, Object> tree = treeOf(wid);

        // Entries store identity + child-index path captured at snapshot time.
        // withPaths() added "path"; tolerate entries without it.
        List<Object> path = Json.asList(entry.get("path"));
        Map<String, Object> atPath = path == null ? null : nodeAtPath(tree, path);
        if (atPath != null && identityMatches(atPath, entry)) {
            return new Resolved(atPath, w, snapshotId, tree, state);
        }
        // Re-identify by counting live identity matches in the window.
        List<Map<String, Object>> matches = new ArrayList<>();
        collectIdentity(tree, entry, matches);
        if (matches.isEmpty()) {
            throw new FakeFailure("STALE_REF",
                    "no live element matches ref '" + ref + "'",
                    "not_delivered", "safe",
                    Map.of("kind", "saved_ref_absent"),
                    recoveryFor("STALE_REF"));
        }
        if (matches.size() > 1) {
            throw new FakeFailure("AMBIGUOUS_TARGET",
                    matches.size() + " live elements match ref '" + ref + "'",
                    "not_delivered", "safe",
                    Map.of("kind", "saved_ref_ambiguous"), null);
        }
        return new Resolved(matches.get(0), w, snapshotId, tree, state);
    }

    private static Map<String, Object> nodeAtPath(Map<String, Object> root,
                                                  List<Object> path) {
        Map<String, Object> node = root;
        for (Object step : path) {
            if (!(step instanceof Number n)) {
                return null;
            }
            List<Object> children = Json.asList(node.get("children"));
            int idx = n.intValue();
            if (children == null || idx < 0 || idx >= children.size()) {
                return null;
            }
            node = Json.asObject(children.get(idx));
            if (node == null) {
                return null;
            }
        }
        return node;
    }

    private static boolean identityMatches(Map<String, Object> node,
                                           Map<String, Object> entry) {
        return java.util.Objects.equals(node.get("role"), entry.get("role"))
                && java.util.Objects.equals(node.get("name"), entry.get("name"))
                && java.util.Objects.equals(node.get("native_id"),
                entry.get("native_id"));
    }

    private static void collectIdentity(Map<String, Object> node,
                                        Map<String, Object> entry,
                                        List<Map<String, Object>> out) {
        if (identityMatches(node, entry)) {
            out.add(node);
        }
        List<Object> children = Json.asList(node.get("children"));
        if (children != null) {
            for (Object c : children) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    collectIdentity(cm, entry, out);
                }
            }
        }
    }

    // Attach child-index paths to refmap entries after emission.
    private static Map<String, Object> withPaths(Map<String, Object> refmap,
                                                 Map<String, Object> tree) {
        Map<String, String> pathByRefKey = new LinkedHashMap<>();
        // Re-derive paths by walking the ORIGINAL tree in the same order refs
        // were assigned (actionable, depth-first).
        List<List<Integer>> paths = new ArrayList<>();
        collectActionablePaths(tree, paths, new ArrayList<>());
        int i = 0;
        for (String key : refmap.keySet()) {
            // keys are e1..eN in assignment order
            int idx = Integer.parseInt(key.substring(1)) - 1;
            if (idx >= 0 && idx < paths.size()) {
                Map<String, Object> entry = Json.asObject(refmap.get(key));
                if (entry != null) {
                    entry.put("path", paths.get(idx));
                }
            }
        }
        return refmap;
    }

    private static void collectActionablePaths(Map<String, Object> node,
                                               List<List<Integer>> out,
                                               List<Integer> path) {
        if (actionable(node)) {
            out.add(new ArrayList<>(path));
        }
        List<Object> children = Json.asList(node.get("children"));
        if (children != null) {
            int i = 0;
            for (Object c : children) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    path.add(i);
                    collectActionablePaths(cm, out, path);
                    path.remove(path.size() - 1);
                }
                i++;
            }
        }
    }

    private static void requireAction(Map<String, Object> node, String... actions) {
        List<Object> have = Json.asList(node.get("actions"));
        Set<String> haveSet = new LinkedHashSet<>();
        if (have != null) {
            for (Object a : have) {
                haveSet.add(String.valueOf(a).toLowerCase(java.util.Locale.ROOT));
            }
        }
        for (String a : actions) {
            if (haveSet.contains(a.toLowerCase(java.util.Locale.ROOT))) {
                return;
            }
        }
        throw new FakeFailure("ACTION_NOT_SUPPORTED",
                "element does not expose " + String.join("/", actions),
                "not_delivered", "safe", null, null);
    }

    private static Map<String, Object> postState(Map<String, Object> node) {
        Map<String, Object> ps = new LinkedHashMap<>();
        ps.put("role", node.get("role"));
        if (node.get("value") != null) {
            ps.put("value", node.get("value"));
        }
        if (node.get("states") != null) {
            ps.put("states", node.get("states"));
        }
        ps.put("enabled", true);
        return ps;
    }

    /**
     * Applies a node's {@code effect} block to the window tree. Besides the
     * in-tree mutations ({@code set}/{@code value}/{@code increment}/
     * {@code addState}/{@code removeState}/{@code remove}), effects may open
     * or close sibling windows of the same app — modelling real apps whose
     * controls spawn dialogs ({@code "openWindow":"<templateId>"}) or destroy
     * them ({@code "closeWindow":"<windowId>"}). Window templates live under
     * {@code windowTemplates} in the app's fixture file and are materialized
     * into live state on first use, mirroring a real UIA tree gaining/losing
     * a top-level window.
     *
     * @return true when the app's window set changed (caller must saveState)
     */
    private static boolean applyNodeEffect(Map<String, Object> node,
                                           Map<String, Object> tree,
                                           Map<String, Object> window,
                                           Map<String, Object> state) {
        boolean windowsChanged = false;
        Object effect = node.get("effect");
        if (!(effect instanceof Map)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> eff = (Map<String, Object>) effect;
        // Optional target match: searched over the whole window tree so an
        // effect can reach sibling/subtree nodes, not only the clicked node.
        Map<String, Object> target = node;
        Object matchObj = eff.get("match");
        if (matchObj instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> match = (Map<String, Object>) matchObj;
            Map<String, Object> found = findFirst(tree, match);
            if (found != null) {
                target = found;
            }
        }
        Object setObj = eff.get("set");
        if (setObj instanceof Map) {
            applySet(target, expandFieldRefs(tree, Json.asObject(setObj)));
        }
        if (eff.get("value") != null) {
            target.put("value", eff.get("value"));
        }
        if (Boolean.TRUE.equals(eff.get("increment"))) {
            String cur = String.valueOf(target.get("value"));
            try {
                target.put("value", String.valueOf(Long.parseLong(cur.trim()) + 1));
            } catch (NumberFormatException ignored) {
            }
        }
        String add = Json.str(eff, "addState");
        if (add != null) {
            addState(target, add);
        }
        String rem = Json.str(eff, "removeState");
        if (rem != null) {
            removeState(target, rem);
        }
        if (Boolean.TRUE.equals(eff.get("remove"))) {
            removeNode(tree, node);
        }
        String openWindow = Json.str(eff, "openWindow");
        if (openWindow != null) {
            openWindowTemplate(state, window, openWindow);
            windowsChanged = true;
        }
        String closeWindow = Json.str(eff, "closeWindow");
        if (closeWindow != null) {
            closeWindow(state, closeWindow);
            windowsChanged = true;
        }
        return windowsChanged;
    }

    /**
     * Materializes a {@code windowTemplates} entry from the app's fixture
     * file into live window state. Idempotent: an already-open window id is
     * left untouched (mirrors "show existing window" semantics).
     */
    private static void openWindowTemplate(Map<String, Object> state,
                                           Map<String, Object> fromWindow,
                                           String templateId) {
        String app = Json.str(fromWindow, "app");
        Map<String, Object> fixture = app == null ? null : fixture(app);
        Map<String, Object> templates = fixture == null ? null
                : Json.obj(fixture, "windowTemplates");
        Map<String, Object> tpl = templates == null ? null
                : Json.asObject(templates.get(templateId));
        if (tpl == null) {
            throw new FakeFailure("WINDOW_NOT_FOUND",
                    "no window template '" + templateId + "' for app '" + app + "'",
                    "not_delivered", "safe", null, null);
        }
        Map<String, Object> winMap = windows(state);
        if (winMap.containsKey(templateId)) {
            return;
        }
        // Inherit pid/process_instance from a sibling window of the same app.
        long pid = 0;
        String processInstance = null;
        for (Map.Entry<String, Object> e : winMap.entrySet()) {
            Map<String, Object> sibling = Json.asObject(e.getValue());
            if (sibling != null && app != null
                    && app.equals(Json.str(sibling, "app"))) {
                Double p = Json.num(sibling, "pid");
                pid = p == null ? 0 : p.longValue();
                processInstance = Json.str(sibling, "process_instance");
                break;
            }
        }
        String title = Json.str(tpl, "title") != null
                ? Json.str(tpl, "title") : templateId;
        Map<String, Object> w = newWindow(app, pid, templateId, title, tpl);
        if (processInstance != null) {
            w.put("process_instance", processInstance);
        }
        winMap.put(templateId, w);
        Map<String, Object> tree = Json.obj(tpl, "tree");
        saveTree(templateId, tree == null
                ? Map.of("role", "window", "name", title, "children", List.of())
                : deepCopy(tree));
    }

    /** Removes a live window and its tree — the window is gone for good. */
    private static void closeWindow(Map<String, Object> state, String windowId) {
        Map<String, Object> winMap = windows(state);
        if (winMap.remove(windowId) == null) {
            throw new FakeFailure("WINDOW_NOT_FOUND",
                    "window '" + windowId + "' not found",
                    "not_delivered", "safe", null, null);
        }
        try {
            Files.deleteIfExists(file("trees/" + windowId + ".json"));
        } catch (IOException ignored) {
        }
    }

    private static Map<String, Object> findFirst(Map<String, Object> node,
                                                 Map<String, Object> match) {
        if (matchesSimple(node, match)) {
            return node;
        }
        List<Object> children = Json.asList(node.get("children"));
        if (children != null) {
            for (Object c : children) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    Map<String, Object> r = findFirst(cm, match);
                    if (r != null) {
                        return r;
                    }
                }
            }
        }
        return null;
    }

    private static boolean matchesSimple(Map<String, Object> node,
                                         Map<String, Object> match) {
        for (Map.Entry<String, Object> e : match.entrySet()) {
            Object actual = node.get(e.getKey());
            if (actual instanceof Map && e.getValue() instanceof Map) {
                // nested native_id {"value": ...} comparison
                Object av = Json.asObject(actual).get("value");
                Object ev = Json.asObject(e.getValue()).get("value");
                if (!java.util.Objects.equals(av, ev)) {
                    return false;
                }
            } else if (!java.util.Objects.equals(actual, e.getValue())) {
                // tolerant string compare for numbers/bools
                if (!String.valueOf(actual).equals(String.valueOf(e.getValue()))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Expands {@code {field:<node name>}} placeholders inside {@code set}
     * values with the CURRENT {@code value} of the first tree node carrying
     * that accessible name — lets click effects echo live control state
     * (e.g. {@code "saved:{field:NameField}"}) like a real app would.
     */
    private static Map<String, Object> expandFieldRefs(Map<String, Object> tree,
                                                       Map<String, Object> set) {
        if (set == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "\\{field:([^}]+)\\}");
        for (Map.Entry<String, Object> e : set.entrySet()) {
            Object v = e.getValue();
            if (v instanceof String s && s.contains("{field:")) {
                java.util.regex.Matcher m = p.matcher(s);
                StringBuilder sb = new StringBuilder();
                while (m.find()) {
                    Map<String, Object> field = findFirst(tree,
                            Map.of("name", m.group(1)));
                    Object fv = field == null ? "" : field.get("value");
                    m.appendReplacement(sb,
                            java.util.regex.Matcher.quoteReplacement(
                                    fv == null ? "" : String.valueOf(fv)));
                }
                m.appendTail(sb);
                out.put(e.getKey(), sb.toString());
            } else {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }

    private static void applySet(Map<String, Object> node, Map<String, Object> set) {
        if (set == null) {
            return;
        }
        for (Map.Entry<String, Object> e : set.entrySet()) {
            node.put(e.getKey(), e.getValue());
        }
    }

    @SuppressWarnings("unchecked")
    private static void addState(Map<String, Object> node, String state) {
        List<Object> states = Json.asList(node.get("states"));
        List<Object> list = states == null ? new ArrayList<>() : new ArrayList<>(states);
        if (!list.contains(state)) {
            list.add(state);
        }
        node.put("states", list);
    }

    @SuppressWarnings("unchecked")
    private static void removeState(Map<String, Object> node, String state) {
        List<Object> states = Json.asList(node.get("states"));
        if (states == null) {
            return;
        }
        List<Object> list = new ArrayList<>(states);
        list.remove(state);
        node.put("states", list);
    }

    private static void removeNode(Map<String, Object> root, Map<String, Object> target) {
        removeNodeRec(root, target);
    }

    private static boolean removeNodeRec(Map<String, Object> node, Map<String, Object> target) {
        List<Object> children = Json.asList(node.get("children"));
        if (children == null) {
            return false;
        }
        for (int i = 0; i < children.size(); i++) {
            Map<String, Object> c = Json.asObject(children.get(i));
            if (c == target) {
                children.remove(i);
                return true;
            }
            if (c != null && removeNodeRec(c, target)) {
                return true;
            }
        }
        return false;
    }

    private static void applyScriptOp(Map<String, Object> op,
                                      Map<String, Object> state) {
        if (op == null) {
            return;
        }
        String windowSel = Json.str(op, "window");
        Map<String, Object> match = Json.obj(op, "match");
        for (Map.Entry<String, Object> e : windows(state).entrySet()) {
            Map<String, Object> w = Json.asObject(e.getValue());
            if (w == null) {
                continue;
            }
            if (windowSel != null
                    && !windowSel.equals(w.get("id"))
                    && !windowSel.equals(w.get("title"))) {
                continue;
            }
            Map<String, Object> tree = treeOf(String.valueOf(w.get("id")));
            Map<String, Object> target = match == null ? tree : findFirst(tree, match);
            if (target == null) {
                continue;
            }
            Map<String, Object> set = Json.obj(op, "set");
            applySet(target, set);
            String value = Json.str(op, "value");
            if (value != null) {
                target.put("value", value);
            }
            String add = Json.str(op, "addState");
            if (add != null) {
                addState(target, add);
            }
            String rem = Json.str(op, "removeState");
            if (rem != null) {
                removeState(target, rem);
            }
            if (Boolean.TRUE.equals(op.get("remove"))) {
                removeNode(tree, target);
            }
            saveTree(String.valueOf(w.get("id")), tree);
        }
    }

    private static void refAction(String command, String[] args) {
        ParsedArgs p = parseArgs(args);
        String ref = requirePos(p, 0, "REF");
        Resolved resolved = resolveRef(ref);
        Map<String, Object> node = resolved.node();
        Map<String, Object> w = resolved.window();
        String wid = String.valueOf(w.get("id"));
        // Mutate the SAME tree instance the ref was resolved against.
        Map<String, Object> tree = resolved.tree();
        Map<String, Object> state = resolved.state();

        switch (command) {
            case "click" -> {
                requireAction(node, "Click");
                applyClickEffect(resolved, node, tree, state, wid);
                actionOk(command, "delivered_unverified", "unsafe", null);
            }
            case "double-click" -> {
                requireAction(node, "DoubleClick", "Click");
                applyClickEffect(resolved, node, tree, state, wid);
                actionOk(command, "delivered_unverified", "unsafe", null);
            }
            case "triple-click" -> {
                requireAction(node, "TripleClick", "Click");
                applyClickEffect(resolved, node, tree, state, wid);
                actionOk(command, "delivered_unverified", "unsafe", null);
            }
            case "right-click" -> {
                requireAction(node, "ContextMenu", "RightClick", "Click");
                applyClickEffect(resolved, node, tree, state, wid);
                actionOk(command, "delivered_unverified", "unsafe", null);
            }
            case "set-value" -> {
                requireAction(node, "SetValue");
                String value = requirePos(p, 1, "VALUE");
                node.put("value", value);
                saveTree(wid, tree);
                actionOk(command, "delivered_verified", "unsafe",
                        postState(node));
            }
            case "type" -> {
                requireAction(node, "Type", "SetValue");
                String text = requirePos(p, 1, "TEXT");
                String cur = String.valueOf(node.get("value"));
                node.put("value", cur + text);
                saveTree(wid, tree);
                actionOk(command, "delivered_verified", "unsafe",
                        postState(node));
            }
            case "clear" -> {
                requireAction(node, "SetValue", "Clear");
                node.put("value", "");
                saveTree(wid, tree);
                actionOk(command, "delivered_verified", "unsafe",
                        postState(node));
            }
            case "focus" -> {
                addState(node, "focused");
                saveTree(wid, tree);
                actionOk(command, "not_delivered", "safe", null);
            }
            case "select" -> {
                requireAction(node, "Select");
                String option = requirePos(p, 1, "VALUE");
                node.put("value", option);
                addState(node, "selected");
                saveTree(wid, tree);
                actionOk(command, "delivered_verified", "unsafe",
                        postState(node));
            }
            case "check", "uncheck", "toggle" -> {
                requireAction(node, command.equals("toggle")
                        ? new String[]{"Toggle", "Check"}
                        : new String[]{command.substring(0, 1).toUpperCase()
                        + command.substring(1)});
                boolean wantChecked = switch (command) {
                    case "check" -> true;
                    case "uncheck" -> false;
                    default -> !hasState(node, "checked");
                };
                boolean already = hasState(node, "checked") == wantChecked;
                if (!already) {
                    if (wantChecked) {
                        addState(node, "checked");
                    } else {
                        removeState(node, "checked");
                    }
                    saveTree(wid, tree);
                    actionOk(command, "delivered_verified", "unsafe",
                            postState(node));
                } else {
                    actionOk(command, "not_delivered", "safe", postState(node));
                }
            }
            case "expand", "collapse" -> {
                String cap = command.substring(0, 1).toUpperCase()
                        + command.substring(1);
                requireAction(node, cap);
                boolean expanded = hasState(node, "expanded");
                boolean want = command.equals("expand");
                if (expanded != want) {
                    if (want) {
                        addState(node, "expanded");
                    } else {
                        removeState(node, "expanded");
                    }
                    saveTree(wid, tree);
                }
                actionOk(command, "delivered_verified", "unsafe",
                        postState(node));
            }
            case "scroll" -> {
                requireAction(node, "Scroll");
                String direction = flag(p, "direction");
                String amount = flag(p, "amount");
                node.put("scroll_" + (direction == null ? "down" : direction),
                        amount == null ? "1" : amount);
                saveTree(wid, tree);
                actionOk(command, "delivered_unverified", "unsafe", null);
            }
            case "scroll-to" -> {
                actionOk(command, "delivered_verified", "unsafe", null);
            }
            default -> throw new FakeFailure("INVALID_ARGS",
                    "unknown action '" + command + "'", "not_delivered", "safe",
                    null, null);
        }
    }

    /**
     * Applies a click-family effect then persists: the window tree is saved
     * only while its window is still live (a {@code closeWindow} effect may
     * have destroyed it), and window-set changes are saved to state.
     */
    private static void applyClickEffect(Resolved resolved,
                                         Map<String, Object> node,
                                         Map<String, Object> tree,
                                         Map<String, Object> state,
                                         String wid) {
        boolean windowsChanged = applyNodeEffect(node, tree,
                resolved.window(), state);
        if (windows(state).containsKey(wid)) {
            saveTree(wid, tree);
        }
        if (windowsChanged) {
            saveState(state);
        }
    }

    private static boolean hasState(Map<String, Object> node, String state) {
        List<Object> states = Json.asList(node.get("states"));
        return states != null && states.contains(state);
    }

    private static void actionOk(String command, String delivery, String retry,
                                 Map<String, Object> postState) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("action", command);
        data.put("disposition", Map.of("delivery", delivery, "retry", retry));
        if (postState != null) {
            data.put("post_state", postState);
            data.put("details", Map.of("verification_scope", "element_state"));
        }
        data.put("steps", List.of(Map.of("label", "Action." + command,
                "mechanism", "semantic_api", "outcome", "succeeded")));
        emitOk(command, data);
    }

    // ================================================================ get / is

    private static void get(String[] args) {
        ParsedArgs p = parseArgs(args);
        String ref = requirePos(p, 0, "REF");
        String property = flag(p, "property");
        if (property == null) {
            property = "text";
        }
        Resolved resolved = resolveRef(ref);
        Map<String, Object> node = resolved.node();
        Object value = switch (property) {
            case "value" -> node.get("value");
            case "role" -> node.get("role");
            case "states" -> node.get("states") == null ? List.of() : node.get("states");
            case "bounds" -> node.get("bounds") == null ? Map.of() : node.get("bounds");
            case "title" -> node.get("name");
            default -> { // "text": value for value-bearing roles, else name
                String role = String.valueOf(node.get("role"));
                Object v = node.get("value");
                boolean valueRole = Set.of("textfield", "combobox", "listbox",
                        "datefield", "timefield", "slider").contains(role);
                yield valueRole && v != null && !String.valueOf(v).isBlank()
                        ? v : node.get("name");
            }
        };
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("property", property);
        data.put("value", value);
        data.put("live", true);
        emitOk("get", data);
    }

    private static void is(String[] args) {
        ParsedArgs p = parseArgs(args);
        String ref = requirePos(p, 0, "REF");
        String property = flag(p, "property");
        if (property == null) {
            property = "visible";
        }
        Resolved resolved = resolveRef(ref);
        Map<String, Object> node = resolved.node();
        boolean result = switch (property) {
            case "visible" -> !Boolean.FALSE.equals(node.get("visible"))
                    && !hasState(node, "hidden") && !hasState(node, "offscreen");
            case "enabled" -> !hasState(node, "disabled");
            case "checked" -> hasState(node, "checked");
            case "focused" -> hasState(node, "focused");
            case "expanded" -> hasState(node, "expanded");
            case "selected" -> hasState(node, "selected");
            default -> throw new FakeFailure("INVALID_ARGS",
                    "unknown is property '" + property + "'",
                    "not_delivered", "safe", null, null);
        };
        emitOk("is", Map.of("property", property, "value", result));
    }

    // ================================================================ envelope / json

    private static final class FakeFailure extends RuntimeException {
        final String code;
        final String delivery;
        final String retry;
        final Map<String, Object> details;
        final Map<String, Object> recovery;

        FakeFailure(String code, String message, String delivery, String retry,
                    Map<String, Object> details, Map<String, Object> recovery) {
            super(message);
            this.code = code;
            this.delivery = delivery;
            this.retry = retry;
            this.details = details;
            this.recovery = recovery;
        }
    }

    private static void emitOk(String command, Map<String, Object> data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("version", "2.6");
        envelope.put("ok", true);
        envelope.put("command", command);
        envelope.put("data", data);
        println(emit(envelope));
    }

    private static void emitOkRaw(String command, Object data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("version", "2.6");
        envelope.put("ok", true);
        envelope.put("command", command);
        envelope.put("data", data);
        println(emit(envelope));
    }

    private static void failEnvelope(String code, String message,
                                     String delivery, String retry,
                                     Map<String, Object> details,
                                     Map<String, Object> recovery) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        error.put("disposition", Map.of("delivery",
                delivery == null ? "unknown" : delivery,
                "retry", retry == null ? "unsafe" : retry));
        if (details != null) {
            error.put("details", details);
        }
        if (recovery != null) {
            error.put("recovery", recovery);
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("version", "2.6");
        envelope.put("ok", false);
        envelope.put("command", "fake");
        envelope.put("error", error);
        println(emit(envelope));
        System.exit(1);
    }

    private static String emit(Object v) {
        StringBuilder sb = new StringBuilder();
        writeJson(sb, v);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeJson(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            sb.append('"').append(escape(s)).append('"');
        } else if (v instanceof Boolean || v instanceof Number) {
            sb.append(v);
        } else if (v instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append('"').append(escape(e.getKey())).append("\":");
                writeJson(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof List) {
            sb.append('[');
            boolean first = true;
            for (Object o : (List<Object>) v) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeJson(sb, o);
            }
            sb.append(']');
        } else {
            sb.append('"').append(escape(String.valueOf(v))).append('"');
        }
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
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
        return sb.toString();
    }

    private static void println(String s) {
        System.out.println(s);
        System.out.flush();
    }
}
