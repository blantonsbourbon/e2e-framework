package dev.e2e.desktop;

import dev.e2e.core.budget.BudgetExceededException;
import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.LocatorTimeoutError;
import dev.e2e.desktop.json.Json;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Window scope: the unit every element query and action is bounded by.
 * All observations go through {@code snapshot --app <app> --window-id <id>},
 * so controls with identical names in sibling windows or other apps can
 * never be selected by accident.
 *
 * <p>Locators created here ({@link Locator#byName}, {@link Locator#byRole},
 * {@link Locator#byAutomationId}, …) hold only query conditions; every
 * interaction re-resolves them against a fresh snapshot. Snapshot refs are
 * short-lived handles carried by {@link UiElement} — they are never accepted
 * as locators.
 */
public final class DesktopWindow {

    /** Default pause between resolution/observation attempts. */
    static final Duration POLL_INTERVAL = Duration.ofMillis(100);

    private final DesktopApp app;
    private final String windowId;
    private final String title;

    DesktopWindow(DesktopApp app, String windowId, String title) {
        this.app = app;
        this.windowId = windowId;
        this.title = title;
    }

    public DesktopApp app() {
        return app;
    }

    /** Exact {@code list-windows} id this scope is bound to. */
    public String windowId() {
        return windowId;
    }

    /** Title captured when the scope was bound; may be stale after renames. */
    public String title() {
        return title;
    }

    @Override
    public String toString() {
        return "DesktopWindow[app=" + app.name() + ", window=" + windowId
                + (title == null ? "" : " '" + title + "'") + "]";
    }

    // ---------- observation ----------

    /**
     * Takes one fresh snapshot of this window. The returned {@link Snapshot}
     * may be incomplete ({@code complete: false}); use
     * {@link Locator}/{@link #expect} paths or {@link Snapshot#requireComplete()}
     * when absence must be meaningful.
     */
    public Snapshot snapshot() {
        return snapshot(actionBudget());
    }

    public Snapshot snapshot(TimeoutBudget budget) {
        return observe(budget, false);
    }

    /**
     * Fresh complete snapshot used by resolution: retries only failures the
     * protocol marks {@code not_delivered}+{@code safe}, maps CLI error codes
     * to typed errors, and rejects incomplete observations distinctly.
     */
    Snapshot observe(TimeoutBudget budget) {
        return observe(budget, true);
    }

    private Snapshot observe(TimeoutBudget budget, boolean requireComplete) {
        String scope = "snapshot window '" + windowId + "' of app '" + app.name() + "'";
        while (true) {
            checkBudget(budget, scope);
            CommandResult result;
            try {
                result = app.client().execute(snapshotArgs(), budget);
            } catch (DriverOperationError e) {
                if (DesktopErrors.safelyRetryable(e)
                        || DesktopErrors.budgetBoundTimeout(e)) {
                    await(budget, scope);
                    continue;
                }
                throw DesktopErrors.map(e, scope);
            }
            Snapshot snapshot = new Snapshot(result.data());
            if (requireComplete) {
                snapshot.requireComplete();
            }
            return snapshot;
        }
    }

    private List<String> snapshotArgs() {
        List<String> args = new ArrayList<>(List.of(
                "snapshot", "--app", app.name(), "--window-id", windowId));
        return args;
    }

    // ---------- locators & assertions ----------

    /** Locator matching any element carrying the given automation/native id. */
    public Locator byAutomationId(String automationId) {
        return Locator.byAutomationId(this, automationId);
    }

    /** Locator matching elements of the given role (e.g. {@code "button"}). */
    public Locator byRole(String role) {
        return Locator.byRole(this, role);
    }

    /** Locator matching elements by accessible name. */
    public Locator byName(String name) {
        return Locator.byName(this, name);
    }

    /** Locator matching elements by role AND accessible name. */
    public Locator byRoleAndName(String role, String name) {
        return Locator.byRoleAndName(this, role, name);
    }

    /** Starts an unconstrained locator to be narrowed with {@code with*} calls. */
    public Locator locator() {
        return Locator.any(this);
    }

    /** Polling assertions bound to this window's locators. */
    public Expectation expect(Locator locator) {
        return new Expectation(locator);
    }

    /** Polling assertions bound to a single resolved element handle. */
    public Expectation expect(UiElement element) {
        return new Expectation(element);
    }

    // ---------- window operations ----------

    /** Brings this window to the front; verifies OS focus report. */
    public ActionResult focus() {
        return windowOp("focus-window");
    }

    public ActionResult resize(int width, int height) {
        return windowOp("resize-window", "--width", String.valueOf(width),
                "--height", String.valueOf(height));
    }

    public ActionResult move(int x, int y) {
        return windowOp("move-window", "--x", String.valueOf(x),
                "--y", String.valueOf(y));
    }

    public ActionResult minimize() {
        return windowOp("minimize");
    }

    public ActionResult maximize() {
        return windowOp("maximize");
    }

    public ActionResult restore() {
        return windowOp("restore");
    }

    private ActionResult windowOp(String command, String... extra) {
        List<String> args = new ArrayList<>(List.of(command,
                "--app", app.name(), "--window-id", windowId));
        args.addAll(List.of(extra));
        try {
            CommandResult result = app.client().execute(args, actionBudget());
            return ActionResult.parse(result.data());
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, command + " " + windowId);
        }
    }

    // ---------- shared internals ----------

    /**
     * Default budget for actions and observations issued through this
     * window: {@code min(case remaining, timeouts.action)} for case-bound
     * sessions, the per-call timeout cap for standalone use.
     */
    TimeoutBudget actionBudget() {
        return app.budgets().action().get();
    }

    /**
     * Default budget for {@link Expectation} polling:
     * {@code min(case remaining, timeouts.assertion)} — assertions get their
     * own configured cap, nested inside the remaining case budget.
     */
    TimeoutBudget assertionBudget() {
        return app.budgets().assertion().get();
    }

    /**
     * Package-private facade for element actions: assembles
     * {@code command <refId> extraArgs...} and executes it through this
     * window's app client under {@code budget}. Callers own retry policy and
     * {@link ActionResult} parsing/error mapping.
     */
    CommandResult executeRefAction(String command, String refId,
                                   List<String> extraArgs, TimeoutBudget budget) {
        List<String> args = new ArrayList<>();
        args.add(command);
        args.add(refId);
        args.addAll(extraArgs);
        return app.client().execute(args, budget);
    }

    static void checkBudget(TimeoutBudget budget, String scope) {
        try {
            budget.checkActive();
        } catch (BudgetExceededException e) {
            throw budgetError(budget, scope, e);
        }
    }

    static void await(TimeoutBudget budget, String scope) {
        try {
            budget.await(POLL_INTERVAL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LocatorTimeoutError(scope + ": interrupted while waiting",
                    e, "INTERRUPTED", Map.of("scope", scope));
        } catch (BudgetExceededException e) {
            throw budgetError(budget, scope, e);
        }
    }

    private static LocatorTimeoutError budgetError(TimeoutBudget budget, String scope,
                                                   BudgetExceededException e) {
        return new LocatorTimeoutError(
                scope + ": budget exhausted (" + budget.cap() + ")",
                e, "BUDGET_EXHAUSTED",
                Map.of("scope", scope, "budget", String.valueOf(budget.cap())));
    }

    /** Extracts the {@code value}/{@code text}/{@code states} read for assertions. */
    static Object readProperty(Map<String, Object> data, String property) {
        Object v = data.get("value");
        if (v == null) {
            v = data.get("property_value");
        }
        if (v == null) {
            v = data.get("result");
        }
        return v;
    }
}
