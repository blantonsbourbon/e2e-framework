package dev.e2e.junit;

import dev.e2e.core.scope.CaseScope;

/**
 * Factory seam for lazily created driver sessions. Implemented by the web and
 * desktop modules (or test fixtures); installed on a {@link CaseContext} via
 * {@link CaseContext#installWebSessionFactory(SessionFactory)} or
 * {@link CaseContext#installDesktopSessionFactory(SessionFactory)}.
 *
 * <p>The factory runs on the calling thread inside the case's init/body
 * phase, before cleanup; the created session must be an
 * {@link AutoCloseable} so the bounded cleanup phase can release it.
 */
@FunctionalInterface
public interface SessionFactory {

    /** Creates a session bound to the given case scope. */
    AutoCloseable create(CaseScope scope) throws Exception;
}
