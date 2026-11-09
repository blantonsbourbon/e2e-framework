package dev.e2e.desktop;

import dev.e2e.core.budget.BudgetExceededException;
import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.EnvironmentError;
import dev.e2e.core.error.LocatorAmbiguityError;
import dev.e2e.desktop.error.WindowNotFoundError;
import dev.e2e.desktop.json.Json;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Application scope for desktop automation. Every element query issued through
 * a {@link DesktopWindow} of this app is bounded by {@code --app <name>} (and
 * {@code --window-id} when a window is bound), so same-named controls in other
 * apps or windows can never cross-operate.
 *
 * <p>Two acquisition modes: {@link #launch(AgentDesktopClient, LaunchSpec)}
 * starts an app by path/name (attaching to a running instance unless
 * {@code noAttach}) and marks it framework-owned so {@link #close()} releases
 * it; {@link #attach(AgentDesktopClient, String)} binds to an already-running
 * app and never closes it.
 *
 * <p><b>Ownership convention.</b> Only framework-launched apps are
 * auto-closed: {@code close-app} tears down the whole process, including
 * every child window it owns. Attached (user-provided) apps are never
 * killed — closing their scope only releases this session's references.
 * Child windows and application data are not tracked individually; they
 * belong to the owning app and are reclaimed with it. Per-app data cleanup
 * (profiles, config dirs, fixtures) is an explicit fixture concern handled
 * by the test suite, per spec.
 */
public final class DesktopApp implements AutoCloseable {

    private final AgentDesktopClient client;
    private final String name;
    private final Long pid;
    private final String processInstance;
    private final String launchWindowId;
    private boolean owned;
    private boolean closed;
    private DesktopBudgets budgets;

    private DesktopApp(AgentDesktopClient client, String name, Long pid,
                       String processInstance, String launchWindowId, boolean owned) {
        this.client = client;
        this.name = name;
        this.pid = pid;
        this.processInstance = processInstance;
        this.launchWindowId = launchWindowId;
        this.owned = owned;
    }

    /**
     * Launches (or attaches to) the app described by {@code spec} and returns
     * the application scope. The app is framework-owned: {@link #close()} runs
     * {@code close-app}.
     */
    public static DesktopApp launch(AgentDesktopClient client, LaunchSpec spec) {
        if (client == null) {
            throw new IllegalArgumentException("client must not be null");
        }
        if (spec == null) {
            throw new IllegalArgumentException("spec must not be null");
        }
        List<String> args = new ArrayList<>();
        args.add("launch");
        args.add(spec.app());
        args.add("--timeout");
        args.add(String.valueOf(spec.timeout().toMillis()));
        for (String a : spec.args()) {
            args.add("--arg");
            args.add(a);
        }
        for (Map.Entry<String, String> e : spec.env().entrySet()) {
            args.add("--env");
            args.add(e.getKey() + "=" + e.getValue());
        }
        if (spec.cwd() != null) {
            args.add("--cwd");
            args.add(spec.cwd().toString());
        }
        if (spec.noAttach()) {
            args.add("--no-attach");
        }
        if (spec.activate()) {
            args.add("--activate");
        }
        CommandResult result;
        try {
            result = client.execute(args);
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, "launch " + spec.app());
        }
        Map<String, Object> data = result.data();
        String appName = Json.str(data, "app");
        if (appName == null || appName.isBlank()) {
            appName = spec.app();
        }
        Double pid = Json.num(data, "pid");
        Map<String, Object> window = Json.obj(data, "window");
        String windowId = window == null ? null : Json.str(window, "id");
        return new DesktopApp(client, appName,
                pid == null ? null : pid.longValue(),
                Json.str(data, "process_instance"), windowId, true);
    }

    /**
     * Attaches to an already-running app by its {@code list-apps} name. The
     * app is not owned: {@link #close()} only releases this session's scope.
     *
     * @throws EnvironmentError when no running app matches
     * @throws LocatorAmbiguityError when several instances share the name
     */
    public static DesktopApp attach(AgentDesktopClient client, String appName) {
        if (client == null || appName == null || appName.isBlank()) {
            throw new IllegalArgumentException("client and appName are required");
        }
        CommandResult result;
        try {
            result = client.execute(List.of("list-apps", "--app", appName));
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, "list-apps " + appName);
        }
        List<Object> apps = Json.list(result.data(), "apps");
        if (apps == null) {
            apps = List.of();
        }
        if (apps.isEmpty()) {
            throw new EnvironmentError(
                    "no running application named '" + appName + "'",
                    "APP_NOT_FOUND",
                    Map.of("app", appName));
        }
        if (apps.size() > 1) {
            throw new LocatorAmbiguityError(
                    "application name '" + appName + "' matches " + apps.size()
                            + " running instances; attach is ambiguous",
                    "AMBIGUOUS_TARGET",
                    Map.of("app", appName, "matches", String.valueOf(apps.size())));
        }
        Map<String, Object> app = Json.asObject(apps.get(0));
        Double pid = app == null ? null : Json.num(app, "pid");
        return new DesktopApp(client, appName,
                pid == null ? null : pid.longValue(),
                app == null ? null : Json.str(app, "process_instance"),
                null, false);
    }

    public AgentDesktopClient client() {
        return client;
    }

    /** The {@code list-apps}/{@code launch} app name used in scope arguments. */
    public String name() {
        return name;
    }

    public Long pid() {
        return pid;
    }

    public String processInstance() {
        return processInstance;
    }

    /** True when this scope launched the app and therefore owns its lifetime. */
    public boolean owned() {
        return owned;
    }

    /** All windows currently presented by this app. */
    public List<WindowInfo> windows() {
        ensureOpen();
        CommandResult result;
        try {
            result = client.execute(List.of("list-windows", "--app", name));
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, "list-windows " + name);
        }
        // list-windows may return a bare array (normalized to {"items":[...]})
        // or an object with a "windows"/"items" list.
        List<Object> raw = Json.list(result.data(), "windows");
        if (raw == null) {
            raw = Json.list(result.data(), "items");
        }
        List<WindowInfo> out = new ArrayList<>();
        if (raw != null) {
            for (Object w : raw) {
                Map<String, Object> wm = Json.asObject(w);
                if (wm != null) {
                    out.add(WindowInfo.parse(wm));
                }
            }
        }
        return out;
    }

    /** Binds to one window by its exact {@code list-windows} id. */
    public DesktopWindow window(String windowId) {
        ensureOpen();
        for (WindowInfo w : windows()) {
            if (windowId.equals(w.id())) {
                return new DesktopWindow(this, w.id(), w.title());
            }
        }
        throw new WindowNotFoundError(
                "window '" + windowId + "' not found for app '" + name + "'",
                "WINDOW_NOT_FOUND",
                Map.of("app", name, "windowId", windowId));
    }

    /**
     * Binds to the single window of this app whose title matches
     * {@code title} exactly (case-insensitive).
     *
     * @throws WindowNotFoundError when no window matches
     * @throws LocatorAmbiguityError when several windows share the title —
     *         same-named windows must be disambiguated by id
     */
    public DesktopWindow windowByTitle(String title) {
        ensureOpen();
        List<WindowInfo> matches = new ArrayList<>();
        for (WindowInfo w : windows()) {
            if (title != null && title.equalsIgnoreCase(w.title())) {
                matches.add(w);
            }
        }
        if (matches.isEmpty()) {
            throw new WindowNotFoundError(
                    "no window titled '" + title + "' for app '" + name + "'",
                    "WINDOW_NOT_FOUND",
                    Map.of("app", name, "title", String.valueOf(title)));
        }
        if (matches.size() > 1) {
            throw new LocatorAmbiguityError(
                    "window title '" + title + "' matches " + matches.size()
                            + " windows of app '" + name
                            + "'; select by window id",
                    "AMBIGUOUS_TARGET",
                    Map.of("app", name, "title", title,
                            "matches", String.valueOf(matches.size())));
        }
        WindowInfo w = matches.get(0);
        return new DesktopWindow(this, w.id(), w.title());
    }

    /**
     * The window this scope should operate on by default: the window reported
     * by {@code launch} when known, otherwise the app's only window.
     *
     * @throws LocatorAmbiguityError when several windows remain candidates
     */
    public DesktopWindow primaryWindow() {
        ensureOpen();
        if (launchWindowId != null) {
            return window(launchWindowId);
        }
        List<WindowInfo> all = windows();
        if (all.isEmpty()) {
            throw new WindowNotFoundError(
                    "app '" + name + "' presents no windows",
                    "WINDOW_NOT_FOUND", Map.of("app", name));
        }
        if (all.size() == 1) {
            WindowInfo w = all.get(0);
            return new DesktopWindow(this, w.id(), w.title());
        }
        List<WindowInfo> visible = all.stream().filter(WindowInfo::visible).toList();
        if (visible.size() == 1) {
            WindowInfo w = visible.get(0);
            return new DesktopWindow(this, w.id(), w.title());
        }
        List<WindowInfo> focused = all.stream().filter(WindowInfo::focused).toList();
        if (focused.size() == 1) {
            WindowInfo w = focused.get(0);
            return new DesktopWindow(this, w.id(), w.title());
        }
        throw new LocatorAmbiguityError(
                "app '" + name + "' has " + all.size()
                        + " windows and none is uniquely selectable; "
                        + "bind one with window(id) or windowByTitle(title)",
                "AMBIGUOUS_TARGET",
                Map.of("app", name, "windows", String.valueOf(all.size())));
    }

    /**
     * Releases this scope. Framework-owned apps are closed via
     * {@code close-app}; attached apps are only detached. Idempotent.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (owned) {
            try {
                client.execute(List.of("close-app", name));
            } catch (DriverOperationError e) {
                throw DesktopErrors.map(e, "close-app " + name);
            } finally {
                owned = false;
            }
        }
    }

    /**
     * The per-call CLI timeout from the driver config (the cap nested under
     * every parent budget inside {@link AgentDesktopClient#execute}).
     */
    Duration callTimeout() {
        Duration callTimeout = client.config().callTimeout();
        return callTimeout == null ? Duration.ofSeconds(30) : callTimeout;
    }

    /**
     * Budget suppliers for this app's windows. Sessions opened from a case
     * scope install case-nested budgets via {@link #budgets(DesktopBudgets)};
     * standalone apps default to per-call-timeout budgets.
     */
    DesktopBudgets budgets() {
        DesktopBudgets b = budgets;
        return b != null ? b : DesktopBudgets.standalone(client.config());
    }

    /** Installs case-nested budget suppliers (package-private session seam). */
    void budgets(DesktopBudgets b) {
        this.budgets = b;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("DesktopApp scope is closed");
        }
    }
}
