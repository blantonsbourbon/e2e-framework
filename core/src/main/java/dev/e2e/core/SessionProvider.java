package dev.e2e.core;
/** Optional adapter SPI. Constructors must not inspect drivers or acquire native resources. */
public interface SessionProvider<T> extends SessionFactory<T> {
    Class<T> sessionType();
    /** A provider serves exactly WEB or DESKTOP; CROSS_PLATFORM is a case selection. */
    RunTarget target();
    /** Selected cases only. Validate environment without creating the actual session. */
    default void preflight(CaseScope scope) {}
}
