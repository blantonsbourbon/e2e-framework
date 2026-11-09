package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.util.*;
import java.time.Duration;
import java.util.function.Supplier;

/** Query conditions are resolved from a fresh exact-window snapshot on every use. */
public final class DesktopLocator {
    private final DesktopWindow window;
    private final List<DesktopQuery> queries;
    DesktopLocator(DesktopWindow window, List<DesktopQuery> queries) { this.window = window; this.queries = List.copyOf(queries); }
    /** Descendant scope is also stored as conditions and re-resolved on each use. */
    public DesktopLocator locator(DesktopQuery descendant) {
        List<DesktopQuery> chain = new ArrayList<>(queries);
        chain.add(Objects.requireNonNull(descendant));
        return new DesktopLocator(window, chain);
    }
    public String value() { return resolve(window.session().scope().actionBudget()).path("value").asText(null); }
    public String text() { return text(resolve(window.session().scope().actionBudget())); }
    private static String text(JsonNode node) {
        boolean valueFirst = Set.of("textfield", "combobox", "listbox", "datefield", "timefield").contains(node.path("role").asText());
        String primary = node.path(valueFirst ? "value" : "name").asText(null);
        return primary == null ? node.path(valueFirst ? "name" : "value").asText(null) : primary;
    }
    public void expectText(String expected) {
        TimeoutBudget budget = window.session().scope().assertionBudget();
        poll("text", Objects.requireNonNull(expected), budget, () -> text(resolve(budget)));
    }
    public void expectText(String expected, Duration timeout) {
        TimeoutBudget budget = window.session().scope().assertionBudget().nested(timeout);
        poll("text", Objects.requireNonNull(expected), budget, () -> text(resolve(budget)));
    }
    public DesktopStateValue state(DesktopState state) {
        return state(Objects.requireNonNull(state), window.session().scope().actionBudget());
    }
    public void expectState(DesktopState state, boolean expected) {
        TimeoutBudget budget = window.session().scope().assertionBudget();
        expectState(Objects.requireNonNull(state), expected, budget);
    }
    public void expectState(DesktopState state, boolean expected, Duration timeout) {
        TimeoutBudget budget = window.session().scope().assertionBudget().nested(timeout);
        expectState(Objects.requireNonNull(state), expected, budget);
    }
    private void expectState(DesktopState state, boolean expected, TimeoutBudget budget) {
        poll(state.property(), expected ? "TRUE" : "FALSE", budget, () -> state(state, budget).name());
    }
    private DesktopStateValue state(DesktopState state, TimeoutBudget budget) {
        for (int attempt = 0; ; attempt++) {
            try { return readState(state, budget); }
            catch (E2eException failure) {
                if (failure instanceof LocatorAmbiguityException) throw failure;
                DesktopCommandException nativeFailure = failure instanceof DesktopCommandException direct ? direct
                        : failure.getCause() instanceof DesktopCommandException cause ? cause : null;
                if (nativeFailure == null) throw failure;
                DesktopNativeError error = nativeFailure.error();
                JsonNode recovery = error.recovery();
                JsonNode details = error.details();
                JsonNode refusalDetails = details == null ? null : details.path("refusal").path("details");
                boolean safe = "not_delivered".equals(error.delivery()) && "safe".equals(error.retry())
                        && !"AMBIGUOUS_TARGET".equals(error.code())
                        && (details == null || !details.has("retryable") || details.path("retryable").asBoolean())
                        && (refusalDetails == null || !refusalDetails.has("retryable") || refusalDetails.path("retryable").asBoolean())
                        && recovery != null && "refresh_snapshot_then_retry_original".equals(recovery.path("strategy").asText())
                        && recovery.path("retryable").isBoolean() && recovery.path("retryable").booleanValue()
                        && recovery.path("requires_fresh_snapshot").isBoolean() && recovery.path("requires_fresh_snapshot").booleanValue();
                if (attempt >= 1 || !safe || budget.expired()) throw failure;
            }
        }
    }
    private DesktopStateValue readState(DesktopState state, TimeoutBudget budget) {
        JsonNode node = resolve(budget);
        String ref = DesktopSession.requiredText(node, "ref_id");
        JsonNode result = window.session().execute("is", List.of(ref, "--property", state.property()), budget);
        if (!result.path("applicable").isBoolean() || !result.path("result").isBoolean()
                || !state.property().equals(result.path("property").asText()) || !ref.equals(result.path("ref").asText()))
            throw new DriverProtocolException("Invalid native semantic-state result");
        if (!result.path("applicable").booleanValue()) return DesktopStateValue.UNKNOWN;
        return result.path("result").booleanValue() ? DesktopStateValue.TRUE : DesktopStateValue.FALSE;
    }
    /** Dispatches once; the caller asserts the business outcome, including window closure. */
    public void click() {
        TimeoutBudget budget = window.session().scope().actionBudget();
        String ref = DesktopSession.requiredText(resolve(budget), "ref_id");
        JsonNode report = window.session().execute("click", List.of(ref, "--timeout-ms",
                Long.toString(Math.max(1, budget.requireRemaining("click").toMillis()))), budget);
        verifyReport("click", report);
    }
    /** Sets the checked state semantically, then verifies it from fresh observations. */
    public void check() { setSemanticState("check", DesktopState.CHECKED, true); }
    public void uncheck() { setSemanticState("uncheck", DesktopState.CHECKED, false); }
    /** Expands/collapses through accessibility only, with fresh semantic readback. */
    public void expand() { setSemanticState("expand", DesktopState.EXPANDED, true); }
    public void collapse() { setSemanticState("collapse", DesktopState.EXPANDED, false); }
    /** Selects an option by display text once; the caller verifies the resulting UI state.
     * A noneditable combo need not expose a writable or readable value pattern. */
    public void select(String value) {
        textAction("select", Objects.requireNonNull(value), window.session().scope().actionBudget());
    }
    /** Scrolls once through the native accessibility path; assert the resulting UI explicitly. */
    public void scroll(DesktopScrollDirection direction, int amount) {
        Objects.requireNonNull(direction);
        if (amount <= 0) throw new IllegalArgumentException("Scroll amount must be positive");
        semanticAction("scroll", List.of("--direction", direction.name().toLowerCase(Locale.ROOT),
                "--amount", Integer.toString(amount)), window.session().scope().actionBudget());
    }
    /** Brings this element into view semantically and checks its visible state. */
    public void scrollTo() {
        TimeoutBudget budget = window.session().scope().actionBudget();
        semanticAction("scroll-to", List.of(), budget);
        expectState(DesktopState.VISIBLE, true, budget);
    }
    private void setSemanticState(String action, DesktopState state, boolean expected) {
        TimeoutBudget budget = window.session().scope().actionBudget();
        semanticAction(action, List.of(), budget);
        expectState(state, expected, budget);
    }
    private void semanticAction(String action, List<String> arguments, TimeoutBudget budget) {
        String ref = DesktopSession.requiredText(resolve(budget), "ref_id");
        List<String> command = new ArrayList<>();
        command.add(ref);
        command.addAll(arguments);
        command.add("--timeout-ms");
        command.add(Long.toString(Math.max(1, budget.requireRemaining(action).toMillis())));
        verifyReport(action, window.session().execute(action, command, budget));
    }
    private static void verifyReport(String action, JsonNode report) {
        String delivery = report.path("disposition").path("delivery").asText();
        String retry = report.path("disposition").path("retry").asText();
        if (!action.equals(report.path("action").asText())
                || !(delivery.equals("not_delivered") && retry.equals("safe")
                    || Set.of("delivered_unverified", "delivered_verified").contains(delivery) && retry.equals("unsafe")))
            throw new DriverProtocolException("Invalid native action report for " + action);
    }
    /** Sends foreground keyboard input once. Prefer semantic setValue unless typing is required. */
    public void type(String text) {
        Objects.requireNonNull(text);
        var scope = window.session().scope();
        TimeoutBudget budget = scope.actionBudget();
        if (!scope.config().get(ConfigKeys.DESKTOP_FOREGROUND_INPUT))
            throw new DriverOperationException("Foreground typing requires desktop.foreground.input=true; use setValue for semantic text replacement",
                    null, "DESKTOP_FOREGROUND_DISABLED", Map.of());
        String ref = DesktopSession.requiredText(resolve(budget), "ref_id");
        if (!ref.matches("@[A-Za-z0-9_-]+:e[0-9]+")) throw new DriverProtocolException("Invalid qualified ref");
        JsonNode report = window.session().execute("type", List.of(ref, "--headed", "--timeout-ms",
                Long.toString(Math.max(1, budget.requireRemaining("type").toMillis())), "--", text), budget);
        verifyReport("type", report);
        window.snapshot(budget);
    }
    /** Replaces a value once, then reads a fresh snapshot to verify the element value. */
    public void setValue(String value) {
        Objects.requireNonNull(value);
        TimeoutBudget budget = window.session().scope().actionBudget();
        textAction("set-value", value, budget);
        poll("value", value, budget, () -> resolve(budget).path("value").asText(null));
    }
    private void textAction(String action, String value, TimeoutBudget budget) {
        String ref = DesktopSession.requiredText(resolve(budget), "ref_id");
        if (!ref.matches("@[A-Za-z0-9_-]+:e[0-9]+")) throw new DriverProtocolException("Invalid qualified ref");
        JsonNode report = window.session().execute(action, List.of(ref, "--timeout-ms",
                Long.toString(Math.max(1, budget.requireRemaining(action).toMillis())), "--", value), budget);
        verifyReport(action, report);
    }
    public void expectValue(String expected) {
        TimeoutBudget budget = window.session().scope().assertionBudget();
        poll("value", Objects.requireNonNull(expected), budget, () -> resolve(budget).path("value").asText(null));
    }
    public void expectValue(String expected, Duration timeout) {
        TimeoutBudget budget = window.session().scope().assertionBudget().nested(timeout);
        poll("value", Objects.requireNonNull(expected), budget, () -> resolve(budget).path("value").asText(null));
    }
    private void poll(String property, String expected, TimeoutBudget budget, Supplier<String> observe) {
        String lastObserved = "<not observed>";
        Throwable lastFailure = null;
        while (!budget.expired()) {
            try {
                window.session().scope().checkActive();
                lastObserved = observe.get();
                if (expected.equals(lastObserved)) return;
            } catch (LocatorTimeoutException missing) {
                lastFailure = missing;
            } catch (DriverOperationException timeout) {
                if (!"CALL_TIMEOUT".equals(timeout.platformCode()) || !budget.expired()) throw timeout;
                lastFailure = timeout;
            }
            long millis = Math.min(50, budget.remaining().toMillis());
            if (millis > 0) try { Thread.sleep(millis); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new DriverOperationException("Desktop assertion interrupted", interrupted);
            }
        }
        throw new AssertionFailure("Desktop " + property + " expectation timed out", lastFailure,
                "DESKTOP_ASSERTION_TIMEOUT", Map.of("property", property, "expected", expected,
                "observed", String.valueOf(lastObserved), "reason", "deadline expired",
                "locator", queries.toString(), "windowId", window.id()));
    }

    private JsonNode resolve(TimeoutBudget budget) {
        JsonNode snapshot = window.snapshot(budget);
        JsonNode root = snapshot.path("tree");
        for (int index = 0; index < queries.size(); index++) {
            List<JsonNode> matches = new ArrayList<>();
            if (index == 0) collect(root, queries.get(index), matches);
            else for (JsonNode child : root.path("children")) collect(child, queries.get(index), matches);
            if (matches.size() > 1) throw new LocatorAmbiguityException("Multiple elements match " + queries);
            if (matches.isEmpty()) throw new LocatorTimeoutException("No matching element: " + queries);
            root = matches.get(0);
        }
        return root;
    }

    private static void collect(JsonNode node, DesktopQuery query, List<JsonNode> matches) {
        if (query.matches(node)) matches.add(node);
        for (JsonNode child : node.path("children")) collect(child, query, matches);
    }
}
