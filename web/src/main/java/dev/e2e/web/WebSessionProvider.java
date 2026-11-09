package dev.e2e.web;

import dev.e2e.core.*;

/** Lazy Core SPI; constructing a provider never starts Playwright. */
public final class WebSessionProvider implements SessionProvider<WebSession> {
    public WebSessionProvider() {}
    @Override public Class<WebSession> sessionType() { return WebSession.class; }
    @Override public RunTarget target() { return RunTarget.WEB; }
    @Override public void preflight(CaseScope scope) {
        scope.checkActive();
        new WebConfiguration(scope).preflight();
        WebSession.recordSdkVersion(scope);
    }
    @Override public WebSession create(CaseScope scope) { return WebSession.open(scope); }
}
