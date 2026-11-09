package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.AssertionFailure;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.core.error.LocatorTimeoutError;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Polling assertions over a {@link Locator} or a {@link UiElement}.
 *
 * <p>Every poll performs a NEW observation: for a locator that means a fresh
 * snapshot + re-resolution; for an element handle it means fresh
 * {@code get}/{@code is} reads (the CLI re-identifies the ref each call).
 * Assertions never reuse a cached value.
 *
 * <p>On timeout the failure is an {@link AssertionFailure} whose context
 * records the subject, the expectation, the LAST OBSERVED value and the
 * reason — never a bare "expected X but was Y". When the subject never
 * resolves at all, {@link #exists} reports {@code observed=absent}; property
 * assertions keep polling until the budget ends and then fail with
 * {@code observed=<absent>}.
 */
public final class Expectation {

    private final Locator locator;
    private final UiElement element;

    Expectation(Locator locator) {
        this.locator = locator;
        this.element = null;
    }

    Expectation(UiElement element) {
        this.locator = null;
        this.element = element;
    }

    private String subject() {
        return locator != null ? locator.describe() : String.valueOf(element);
    }

    private TimeoutBudget defaultBudget() {
        Duration d = locator != null
                ? locator.window().app().defaultBudget()
                : element.window().app().defaultBudget();
        return TimeoutBudget.bounded(d);
    }

    // ---------- existence ----------

    /** Passes once the subject resolves/is readable. */
    public Expectation exists(TimeoutBudget budget) {
        return poll("exists", "present", budget, v -> v.present());
    }

    public Expectation exists(Duration timeout) {
        return exists(TimeoutBudget.bounded(timeout));
    }

    public Expectation exists() {
        return exists(defaultBudget());
    }

    // ---------- value / text ----------

    /** Passes when the element's {@code value} equals {@code expected}. */
    public Expectation hasValue(String expected, TimeoutBudget budget) {
        return poll("value == " + expected, expected, budget,
                v -> v.present() && Objects.equals(v.value, expected));
    }

    public Expectation hasValue(String expected, Duration timeout) {
        return hasValue(expected, TimeoutBudget.bounded(timeout));
    }

    /** Passes when the accessible name/text equals {@code expected}. */
    public Expectation hasName(String expected, TimeoutBudget budget) {
        return poll("name == " + expected, expected, budget,
                v -> v.present() && Objects.equals(v.name, expected));
    }

    public Expectation hasName(String expected, Duration timeout) {
        return hasName(expected, TimeoutBudget.bounded(timeout));
    }

    /** Passes when name, value or description contains {@code part}. */
    public Expectation hasTextContaining(String part, TimeoutBudget budget) {
        require(part);
        return poll("text contains " + part, part, budget, v -> v.present()
                && (contains(v.name, part) || contains(v.value, part)
                || contains(v.description, part)));
    }

    public Expectation hasTextContaining(String part, Duration timeout) {
        return hasTextContaining(part, TimeoutBudget.bounded(timeout));
    }

    public Expectation hasRole(String role, TimeoutBudget budget) {
        require(role);
        return poll("role == " + role, role, budget,
                v -> v.present() && v.role != null
                && v.role.equalsIgnoreCase(role));
    }

    // ---------- states ----------

    /** Passes when accessibility state {@code token} is present/absent. */
    public Expectation state(String token, boolean expected, TimeoutBudget budget) {
        require(token);
        return poll("state " + token + "=" + expected, token + "=" + expected,
                budget, v -> v.present() && v.states.contains(token) == expected);
    }

    public Expectation state(String token, boolean expected, Duration timeout) {
        return state(token, expected, TimeoutBudget.bounded(timeout));
    }

    public Expectation isChecked(TimeoutBudget budget) {
        return state("checked", true, budget);
    }

    public Expectation isChecked(Duration timeout) {
        return isChecked(TimeoutBudget.bounded(timeout));
    }

    public Expectation isExpanded(TimeoutBudget budget) {
        return state("expanded", true, budget);
    }

    public Expectation isExpanded(Duration timeout) {
        return isExpanded(TimeoutBudget.bounded(timeout));
    }

    public Expectation isSelected(TimeoutBudget budget) {
        return state("selected", true, budget);
    }

    public Expectation isSelected(Duration timeout) {
        return isSelected(TimeoutBudget.bounded(timeout));
    }

    public Expectation isFocused(TimeoutBudget budget) {
        return state("focused", true, budget);
    }

    public Expectation isFocused(Duration timeout) {
        return isFocused(TimeoutBudget.bounded(timeout));
    }

    /** Enabled means the {@code disabled} state is absent. */
    public Expectation isEnabled(TimeoutBudget budget) {
        return state("disabled", false, budget);
    }

    public Expectation isEnabled(Duration timeout) {
        return isEnabled(TimeoutBudget.bounded(timeout));
    }

    /** Visible means neither {@code hidden} nor {@code offscreen} is set. */
    public Expectation isVisible(TimeoutBudget budget) {
        return poll("visible", "visible", budget, v -> v.present()
                && !v.states.contains("hidden") && !v.states.contains("offscreen"));
    }

    public Expectation isVisible(Duration timeout) {
        return isVisible(TimeoutBudget.bounded(timeout));
    }

    // ---------- engine ----------

    private interface Condition {
        boolean test(View view);
    }

    /** One normalized observation of the subject. */
    private record View(boolean present, String role, String name, String value,
                        String description, Set<String> states) {
        static View absent() {
            return new View(false, null, null, null, null, Set.of());
        }
    }

    private Expectation poll(String what, String expected, TimeoutBudget budget,
                             Condition condition) {
        long start = System.nanoTime();
        View last = View.absent();
        while (true) {
            if (budget.expired()) {
                fail(what, expected, budget, last, start);
            }
            try {
                last = read(budget);
            } catch (DriverOperationError e) {
                String code = e.platformErrorCode();
                if ("BUDGET_EXHAUSTED".equals(code) || "CALL_TIMEOUT".equals(code)) {
                    // The bounded read could not complete inside the remaining
                    // budget — report the last observed state, not a transport error.
                    fail(what, expected, budget, last, start);
                }
                throw e;
            } catch (LocatorTimeoutError e) {
                // The bounded read hit the budget tail (e.g. a budget-truncated
                // snapshot call) — report the last observed state.
                fail(what, expected, budget, last, start);
                throw e; // unreachable; fail() always throws
            }
            if (condition.test(last)) {
                return this;
            }
            DesktopWindow.await(budget, subject());
        }
    }

    private View read(TimeoutBudget budget) {
        if (locator != null) {
            // Each poll resolves against a fresh snapshot; the CLI call itself
            // is bounded by min(assertion budget remaining, call timeout).
            UiElement el = locator.resolveOnce(
                    budget.child(locator.window().app().defaultBudget()));
            if (el == null) {
                return View.absent();
            }
            SnapshotNode n = el.node();
            return new View(true, n.role(), n.name(), n.value(), n.description(),
                    n.states());
        }
        // Element mode: fresh get/is reads each poll.
        try {
            Object role = element.get("role", budget);
            Object value = element.get("value", budget);
            Object text = element.get("text", budget);
            Object states = element.get("states", budget);
            String name = text == null ? null : String.valueOf(text);
            return new View(true,
                    role == null ? null : String.valueOf(role),
                    name,
                    value == null ? null : String.valueOf(value),
                    null,
                    UiElement.statesOf(states));
        } catch (DriverOperationError e) {
            // A gone element keeps polling as "absent" only for existence-style
            // reads; typed stale/ambiguous errors still propagate via map().
            throw DesktopErrors.map(e, "expect " + subject());
        }
    }

    private static void require(String v) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("argument must not be blank");
        }
    }

    private static boolean contains(String haystack, String needle) {
        return haystack != null && haystack.toLowerCase(java.util.Locale.ROOT)
                .contains(needle.toLowerCase(java.util.Locale.ROOT));
    }

    // AssertionFailure construction is centralized here so every timeout
    // carries subject + expectation + last observed value + reason.
    private void fail(String what, String expected, TimeoutBudget budget,
                      View last, long startNanos) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        String observed = last.present()
                ? "role=" + last.role + ", name=" + last.name
                + ", value=" + last.value + ", states=" + last.states
                : "<absent>";
        throw new AssertionFailure(
                "expectation '" + what + "' on " + subject()
                        + " not satisfied within " + budget.cap()
                        + " (" + elapsedMs + "ms); last observed: " + observed,
                "ASSERTION_TIMEOUT",
                new LinkedHashMap<>(Map.of(
                        "subject", subject(),
                        "expectation", what,
                        "expected", expected,
                        "observed", observed,
                        "elapsedMs", String.valueOf(elapsedMs),
                        "reason", "condition did not hold before budget expiry")));
    }

}
