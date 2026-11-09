package dev.e2e.core;
/** Creates a case-local session; register partially acquired resources before further initialization. */
@FunctionalInterface
public interface SessionFactory<T> {
    T create(CaseScope scope);
}
