package dev.e2e.core.budget;

import dev.e2e.core.config.ConfigResolver;
import dev.e2e.core.config.E2eConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TimeoutBudgetsTest {

    private static E2eConfig config(Map<String, String> env) {
        return ConfigResolver.of(env, Map.of(), Map.of()).resolve();
    }

    @Test
    void caseBudgetIsMemoizedSoTheTotalNeverResets() {
        TimeoutBudgets budgets = TimeoutBudgets.from(E2eConfig.defaults());

        assertSame(budgets.caseBudget(), budgets.caseBudget());
        assertEquals(E2eConfig.defaults().caseTimeout(), budgets.caseBudget().cap());
    }

    @Test
    void actionAndAssertionBudgetsNestInsideTheCaseBudget() {
        E2eConfig config = config(Map.of(
                "E2E_TIMEOUTS_CASE", "PT2M",
                "E2E_TIMEOUTS_ACTION", "PT10S",
                "E2E_TIMEOUTS_ASSERTION", "PT20S"));
        TimeoutBudgets budgets = TimeoutBudgets.from(config);

        Duration caseRemaining = budgets.caseBudget().remaining();
        TimeoutBudget action = budgets.actionBudget();
        TimeoutBudget assertion = budgets.assertionBudget();

        assertTrue(action.remaining().compareTo(Duration.ofSeconds(10)) <= 0);
        assertTrue(assertion.remaining().compareTo(Duration.ofSeconds(20)) <= 0);
        assertTrue(action.remaining().compareTo(caseRemaining) <= 0);
        assertTrue(assertion.remaining().compareTo(caseRemaining) <= 0);
    }

    @Test
    void cleanupBudgetIsIndependentAndAlwaysBounded() throws InterruptedException {
        // Case budget nearly exhausted; cleanup must still get its own full bounded budget.
        E2eConfig config = config(Map.of(
                "E2E_TIMEOUTS_CASE", "50ms",
                "E2E_TIMEOUTS_ACTION", "PT1H",
                "E2E_TIMEOUTS_CLEANUP", "PT30S"));
        TimeoutBudgets budgets = TimeoutBudgets.from(config);

        budgets.caseBudget().await(Duration.ofMillis(200));
        assertTrue(budgets.caseBudget().expired());

        // Nested action inherits the expired case deadline.
        assertTrue(budgets.actionBudget().expired());

        // Cleanup is fresh, bounded by its own cap, and not derived from the case deadline.
        TimeoutBudget cleanup = budgets.cleanupBudget();
        assertEquals(Duration.ofSeconds(30), cleanup.cap());
        assertFalse(cleanup.expired());
        assertTrue(cleanup.remaining().compareTo(Duration.ofSeconds(25)) > 0);
    }
}
