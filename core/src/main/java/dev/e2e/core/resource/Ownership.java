package dev.e2e.core.resource;

/**
 * Who owns a resource's lifecycle. Only {@link #FRAMEWORK_OWNED} resources are
 * automatically closed during bounded cleanup; {@link #USER_PROVIDED}
 * resources (e.g. an application the user started) are recorded for reporting
 * but never auto-closed.
 */
public enum Ownership {
    FRAMEWORK_OWNED,
    USER_PROVIDED
}
