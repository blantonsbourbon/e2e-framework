package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.LocatorAmbiguityError;
import dev.e2e.core.error.LocatorTimeoutError;
import dev.e2e.desktop.json.Json;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An immutable desktop locator: it HOLDS query conditions — automation id
 * (UIA-native identifier), control type/role, accessible name, value,
 * description, text and states, plus an optional ancestor locator for
 * hierarchy scoping — and nothing else. No live element, no snapshot ref.
 *
 * <p>Every interaction ({@link #click}, {@link #setText}, {@link #check},
 * {@link #scroll}, …) re-resolves the conditions against a FRESH window
 * snapshot taken inside the app+window scope, so UI changes between calls are
 * always observed. Resolution rules:
 *
 * <ul>
 *   <li>UIA-native identifiers ({@link #byAutomationId}) match
 *       {@code native_id} when the target exposes one; role+name(+hierarchy)
 *       is the fallback for targets without native ids.</li>
 *   <li>Zero matches within the budget → {@link LocatorTimeoutError}
 *       (distinguished from an incomplete observation, which fails fast with
 *       {@code IncompleteObservationError}).</li>
 *   <li>Several matches → {@link LocatorAmbiguityError}; the first match is
 *       never picked silently.</li>
 *   <li>Actions retry only while the protocol reports
 *       {@code delivery=not_delivered} + {@code retry=safe} for codes like
 *       {@code STALE_REF}/{@code SNAPSHOT_NOT_FOUND}/{@code TIMEOUT}; a write
 *       whose delivery is uncertain or verified is never auto-replayed.</li>
 * </ul>
 */
public final class Locator {

    private final DesktopWindow window;
    private final String automationId;
    private final String role;
    private final String name;
    private final String value;
    private final String description;
    private final String text;
    private final boolean exact;
    private final Map<String, Boolean> states;
    private final Locator ancestor;

    private Locator(DesktopWindow window, String automationId, String role,
                    String name, String value, String description, String text,
                    boolean exact, Map<String, Boolean> states, Locator ancestor) {
        this.window = Objects.requireNonNull(window, "window");
        this.automationId = automationId;
        this.role = role;
        this.name = name;
        this.value = value;
        this.description = description;
        this.text = text;
        this.exact = exact;
        this.states = states == null ? Map.of() : Map.copyOf(states);
        this.ancestor = ancestor;
    }

    // ---------- factories ----------

    /** Matches the UIA-native automation id exposed by the target. */
    public static Locator byAutomationId(DesktopWindow window, String automationId) {
        require(automationId, "automationId");
        return new Locator(window, automationId, null, null, null, null, null,
                true, null, null);
    }

    /** Matches by control type/role (e.g. {@code "button"}, {@code "textfield"}). */
    public static Locator byRole(DesktopWindow window, String role) {
        require(role, "role");
        return new Locator(window, null, role, null, null, null, null,
                true, null, null);
    }

    /** Matches by accessible name (fuzzy contains unless {@link #exact()}). */
    public static Locator byName(DesktopWindow window, String name) {
        require(name, "name");
        return new Locator(window, null, null, name, null, null, null,
                false, null, null);
    }

    /** Matches by role AND accessible name — the common fallback locator. */
    public static Locator byRoleAndName(DesktopWindow window, String role, String name) {
        require(role, "role");
        require(name, "name");
        return new Locator(window, null, role, name, null, null, null,
                false, null, null);
    }

    /** Unconstrained locator; narrow it with the {@code with*} modifiers. */
    public static Locator any(DesktopWindow window) {
        return new Locator(window, null, null, null, null, null, null,
                false, null, null);
    }

    private static void require(String v, String what) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(what + " must not be blank");
        }
    }

    // ---------- condition modifiers (all return new immutable locators) ----------

    public Locator ofRole(String role) {
        require(role, "role");
        return new Locator(window, automationId, role, name, value, description,
                text, exact, states, ancestor);
    }

    public Locator named(String name) {
        require(name, "name");
        return new Locator(window, automationId, role, name, value, description,
                text, exact, states, ancestor);
    }

    public Locator withAutomationId(String id) {
        require(id, "automationId");
        return new Locator(window, id, role, name, value, description,
                text, exact, states, ancestor);
    }

    public Locator withValue(String v) {
        return new Locator(window, automationId, role, name, v, description,
                text, exact, states, ancestor);
    }

    public Locator withDescription(String d) {
        return new Locator(window, automationId, role, name, value, d,
                text, exact, states, ancestor);
    }

    /** Matches when name, value or description contains {@code t}. */
    public Locator withText(String t) {
        require(t, "text");
        return new Locator(window, automationId, role, name, value, description,
                t, exact, states, ancestor);
    }

    /** Switch name/value/description matching from contains to equals-ignore-case. */
    public Locator exact() {
        return new Locator(window, automationId, role, name, value, description,
                text, true, states, ancestor);
    }

    /** Requires the element to carry accessibility state {@code token}. */
    public Locator withState(String token) {
        return withState(token, true);
    }

    /** Requires state {@code token} to be present ({@code expected=true}) or absent. */
    public Locator withState(String token, boolean expected) {
        require(token, "state");
        Map<String, Boolean> next = new LinkedHashMap<>(states);
        next.put(token, expected);
        return new Locator(window, automationId, role, name, value, description,
                text, exact, next, ancestor);
    }

    /**
     * Scopes this locator to descendants of elements matching
     * {@code ancestorLocator} — the parent/child (hierarchy) query path used
     * when role+name alone is not unique.
     */
    public Locator within(Locator ancestorLocator) {
        if (ancestorLocator == null || ancestorLocator.window != window) {
            throw new IllegalArgumentException(
                    "ancestor locator must belong to the same window");
        }
        return new Locator(window, automationId, role, name, value, description,
                text, exact, states, ancestorLocator);
    }

    public DesktopWindow window() {
        return window;
    }

    /** Stable description used in errors and assertion diagnostics. */
    public String describe() {
        StringBuilder sb = new StringBuilder("Locator[");
        List<String> parts = new ArrayList<>();
        if (automationId != null) {
            parts.add("automationId=" + automationId);
        }
        if (role != null) {
            parts.add("role=" + role);
        }
        if (name != null) {
            parts.add("name=" + (exact ? "exact:" : "~") + name);
        }
        if (value != null) {
            parts.add("value=" + value);
        }
        if (description != null) {
            parts.add("description=" + description);
        }
        if (text != null) {
            parts.add("text~=" + text);
        }
        for (Map.Entry<String, Boolean> e : states.entrySet()) {
            parts.add("state:" + e.getKey() + (e.getValue() ? "" : "=false"));
        }
        sb.append(String.join(", ", parts));
        if (ancestor != null) {
            sb.append(" within ").append(ancestor.describe());
        }
        return sb.append(']').toString();
    }

    // ---------- resolution ----------

    /**
     * Resolves to the single matching element, polling fresh snapshots until
     * {@code budget} expires.
     *
     * @throws LocatorAmbiguityError on multiple matches (never picks first)
     * @throws LocatorTimeoutError when nothing matches before the budget ends
     * @throws dev.e2e.desktop.error.IncompleteObservationError on partial trees
     */
    public UiElement resolve(TimeoutBudget budget) {
        while (true) {
            DesktopWindow.checkBudget(budget, describe());
            UiElement found = resolveOnce(budget);
            if (found != null) {
                return found;
            }
            DesktopWindow.await(budget, describe());
        }
    }

    /** Single-shot resolution; null when absent. See {@link #resolve}. */
    public UiElement resolveOnce(TimeoutBudget budget) {
        Snapshot snapshot = window.observe(budget).requireComplete();
        List<SnapshotNode> matches = match(snapshot.root());
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.size() > 1) {
            List<String> candidates = matches.stream()
                    .limit(10).map(SnapshotNode::describe).toList();
            throw new LocatorAmbiguityError(
                    describe() + " matched " + matches.size() + " elements in window '"
                            + window.windowId() + "': " + candidates,
                    "AMBIGUOUS_TARGET",
                    Map.of("locator", describe(),
                            "matches", String.valueOf(matches.size()),
                            "windowId", String.valueOf(window.windowId()),
                            "candidates", String.join(" | ", candidates)));
        }
        SnapshotNode node = matches.get(0);
        return new UiElement(window, snapshot.snapshotId(), node);
    }

    /** Whether the conditions currently match exactly one element. */
    public boolean isPresent(TimeoutBudget budget) {
        return resolveOnce(budget) != null;
    }

    /** All currently matching nodes in one fresh snapshot (diagnostics). */
    public List<SnapshotNode> matchAll(TimeoutBudget budget) {
        Snapshot snapshot = window.observe(budget).requireComplete();
        return match(snapshot.root());
    }

    // ---------- matching ----------

    private List<SnapshotNode> match(SnapshotNode root) {
        if (root == null) {
            return List.of();
        }
        return root.collect(node -> matchesOwn(node)
                && (ancestor == null || hasAncestorMatch(node.parent(), ancestor)));
    }

    private boolean matchesOwn(SnapshotNode node) {
        if (automationId != null) {
            // UIA-native path: only nodes exposing the identifier can match.
            if (!automationId.equals(node.nativeId())) {
                return false;
            }
        }
        if (role != null
                && (node.role() == null
                || !node.role().equalsIgnoreCase(role))) {
            return false;
        }
        if (name != null && !textMatches(node.name(), name)) {
            return false;
        }
        if (value != null && !textMatches(node.value(), value)) {
            return false;
        }
        if (description != null && !textMatches(node.description(), description)) {
            return false;
        }
        if (text != null
                && !(contains(node.name(), text)
                || contains(node.value(), text)
                || contains(node.description(), text))) {
            return false;
        }
        for (Map.Entry<String, Boolean> e : states.entrySet()) {
            boolean has = node.hasState(e.getKey());
            if (has != e.getValue()) {
                return false;
            }
        }
        return true;
    }

    private boolean textMatches(String actual, String expected) {
        if (actual == null) {
            return false;
        }
        return exact
                ? actual.equalsIgnoreCase(expected)
                : actual.toLowerCase(Locale.ROOT).contains(
                        expected.toLowerCase(Locale.ROOT));
    }

    private static boolean contains(String haystack, String needle) {
        return haystack != null && haystack.toLowerCase(Locale.ROOT)
                .contains(needle.toLowerCase(Locale.ROOT));
    }

    /** True when some strict ancestor of {@code node} satisfies {@code loc}. */
    private static boolean hasAncestorMatch(SnapshotNode node, Locator loc) {
        for (SnapshotNode p = node; p != null; p = p.parent()) {
            if (loc.matchesOwn(p)
                    && (loc.ancestor == null
                    || hasAncestorMatch(p.parent(), loc.ancestor))) {
                return true;
            }
        }
        return false;
    }

    // ---------- actions ----------

    /**
     * Clicks the resolved element. Each attempt re-resolves against a fresh
     * snapshot; retries happen only while the protocol reports the failure as
     * provably undelivered and safe to retry.
     */
    public ActionResult click() {
        return click(defaultBudget());
    }

    public ActionResult click(TimeoutBudget budget) {
        return act("click", List.of(), budget);
    }

    public ActionResult doubleClick() {
        return doubleClick(defaultBudget());
    }

    public ActionResult doubleClick(TimeoutBudget budget) {
        return act("double-click", List.of(), budget);
    }

    public ActionResult rightClick() {
        return rightClick(defaultBudget());
    }

    public ActionResult rightClick(TimeoutBudget budget) {
        return act("right-click", List.of(), budget);
    }

    /** Writes the whole value through the accessibility value path. */
    public ActionResult setText(String text) {
        return setText(text, defaultBudget());
    }

    public ActionResult setText(String text, TimeoutBudget budget) {
        require(text, "text");
        return act("set-value", List.of(text), budget);
    }

    /** Inserts text at the element's insertion point. */
    public ActionResult typeText(String text) {
        return typeText(text, defaultBudget());
    }

    public ActionResult typeText(String text, TimeoutBudget budget) {
        require(text, "text");
        return act("type", List.of(text), budget);
    }

    public ActionResult clear() {
        return clear(defaultBudget());
    }

    public ActionResult clear(TimeoutBudget budget) {
        return act("clear", List.of(), budget);
    }

    /** Picks an option in a list/dropdown/combo by value. */
    public ActionResult select(String option) {
        return select(option, defaultBudget());
    }

    public ActionResult select(String option, TimeoutBudget budget) {
        require(option, "option");
        return act("select", List.of(option), budget);
    }

    /** Sets a checkbox/switch to checked, idempotently. */
    public ActionResult check() {
        return check(defaultBudget());
    }

    public ActionResult check(TimeoutBudget budget) {
        return act("check", List.of(), budget);
    }

    /** Sets a checkbox/switch to unchecked, idempotently. */
    public ActionResult uncheck() {
        return uncheck(defaultBudget());
    }

    public ActionResult uncheck(TimeoutBudget budget) {
        return act("uncheck", List.of(), budget);
    }

    /** Flips a checkbox/switch (prefer {@link #check}/{@link #uncheck}). */
    public ActionResult toggle() {
        return toggle(defaultBudget());
    }

    public ActionResult toggle(TimeoutBudget budget) {
        return act("toggle", List.of(), budget);
    }

    public ActionResult expand() {
        return expand(defaultBudget());
    }

    public ActionResult expand(TimeoutBudget budget) {
        return act("expand", List.of(), budget);
    }

    public ActionResult collapse() {
        return collapse(defaultBudget());
    }

    public ActionResult collapse(TimeoutBudget budget) {
        return act("collapse", List.of(), budget);
    }

    /** Moves keyboard focus without clicking. */
    public ActionResult focus() {
        return focus(defaultBudget());
    }

    public ActionResult focus(TimeoutBudget budget) {
        return act("focus", List.of(), budget);
    }

    /** Scrolls a scroll area; {@code amount} in scroll units. */
    public ActionResult scroll(ScrollDirection direction, int amount) {
        return scroll(direction, amount, defaultBudget());
    }

    public ActionResult scroll(ScrollDirection direction, int amount, TimeoutBudget budget) {
        if (direction == null) {
            throw new IllegalArgumentException("direction must not be null");
        }
        return act("scroll", List.of("--direction", direction.cliName(),
                "--amount", String.valueOf(amount)), budget);
    }

    /** Brings the element into the visible area. */
    public ActionResult scrollTo() {
        return scrollTo(defaultBudget());
    }

    public ActionResult scrollTo(TimeoutBudget budget) {
        return act("scroll-to", List.of(), budget);
    }

    // ---------- reads ----------

    /** Resolves fresh and returns the live {@code value} property, or null. */
    public String value(TimeoutBudget budget) {
        UiElement el = resolve(budget);
        return el.value();
    }

    public String name(TimeoutBudget budget) {
        UiElement el = resolve(budget);
        return el.name();
    }

    public boolean isPresentNow(TimeoutBudget budget) {
        return resolveOnce(budget) != null;
    }

    /**
     * Polling assertions over this locator: every check re-resolves against a
     * fresh snapshot, so each poll observes new state.
     */
    public Expectation expect() {
        return new Expectation(this);
    }

    // ---------- action engine ----------

    private TimeoutBudget defaultBudget() {
        return DesktopWindow.defaultBudget(window);
    }

    /**
     * Resolve → act → maybe re-resolve, bounded by {@code budget}. A failed
     * action is retried ONLY when {@link DesktopErrors#safelyRetryable} proves
     * nothing was delivered; writes with uncertain/verified delivery are never
     * replayed.
     */
    private ActionResult act(String command, List<String> extraArgs, TimeoutBudget budget) {
        String scope = command + " " + describe();
        while (true) {
            UiElement element = resolve(budget);
            if (element.refId() == null) {
                throw new DriverOperationError(
                        command + " target has no actionable ref: "
                                + element.node().describe(),
                        "NO_ACTIONABLE_REF",
                        Map.of("locator", describe(),
                                "role", String.valueOf(element.role()),
                                "name", String.valueOf(element.name())));
            }
            List<String> args = new ArrayList<>();
            args.add(command);
            args.add(element.refId());
            args.addAll(extraArgs);
            try {
                CommandResult result = window.app().client().execute(args, budget);
                return ActionResult.parse(result.data());
            } catch (DriverOperationError e) {
                if (DesktopErrors.safelyRetryable(e)) {
                    DesktopWindow.await(budget, scope);
                    continue; // re-resolve against a fresh snapshot, then retry
                }
                throw DesktopErrors.map(e, scope);
            }
        }
    }
}
