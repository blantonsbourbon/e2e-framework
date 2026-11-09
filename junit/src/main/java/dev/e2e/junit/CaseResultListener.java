package dev.e2e.junit;

/**
 * Receives the completed {@link CaseResult} of every case attempt managed by
 * {@link E2eExtension}. The Allure module will implement the real recorder;
 * tests and diagnostics can subscribe via {@link CaseResults}.
 */
@FunctionalInterface
public interface CaseResultListener {

    void onCaseResult(CaseResult result);
}
