package dev.e2e.core;
/** Releases only resources owned by the registration, within the supplied cleanup budget. */
@FunctionalInterface
public interface CleanupAction {
    void cleanup(TimeoutBudget budget) throws Exception;
}
