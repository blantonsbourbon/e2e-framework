package dev.e2e.core.error;

/**
 * The public error taxonomy of the framework. Every framework failure maps to
 * exactly one kind so reports and callers can distinguish configuration mistakes,
 * environment problems, locator issues, driver protocol/operation failures,
 * assertion failures and cleanup problems without parsing message strings.
 */
public enum ErrorKind {
    /** Invalid or conflicting configuration, detected before driver init. */
    CONFIG,
    /** Missing or unusable runtime environment (binary, desktop session, OS). */
    ENVIRONMENT,
    /** A locator matched zero-or-many elements ambiguously / invalid query. */
    LOCATOR_AMBIGUITY,
    /** A locator or condition wait exceeded its bounded budget. */
    LOCATOR_TIMEOUT,
    /** The driver spoke an incompatible or malformed protocol. */
    DRIVER_PROTOCOL,
    /** A driver call failed at the operation level (launch, click, transport). */
    DRIVER_OPERATION,
    /** A business assertion did not hold. */
    ASSERTION,
    /** Releasing a framework-owned resource failed during bounded cleanup. */
    RESOURCE_CLEANUP
}
