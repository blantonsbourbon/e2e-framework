/**
 * Web driver module: Playwright Java lifecycle and sessions.
 *
 * <p>{@link dev.e2e.web.WebSessionFactory} creates a per-case
 * {@link dev.e2e.web.WebSession} — one Playwright instance, one browser
 * (Chromium/Firefox/WebKit per {@code browser.name}, headed/headless per
 * {@code mode}) and one isolated {@code BrowserContext} per test attempt, all
 * created, used and closed on the owning JUnit worker thread.
 *
 * <p>{@link dev.e2e.web.WebExtension} auto-installs the factory into each
 * {@code @E2eCase} {@code CaseContext} so tests get
 * {@code context.webSession()}; the session registers as a framework-owned
 * resource and is released by bounded cleanup. Sessions expose native
 * Playwright {@code Page}/{@code Locator}/assertion APIs — there is no
 * parallel DOM abstraction.
 *
 * <p>Storage state is explicit and read-only: pass a Playwright
 * storage-state JSON to {@code new WebSessionFactory(path)} (or the
 * {@code e2e.web.storage-state}/{@code E2E_WEB_STORAGE_STATE} property used by
 * {@link dev.e2e.web.WebExtension}); it is loaded into each case's context
 * and never propagated implicitly between cases.
 *
 * <p>Missing browser binaries fail with an {@code EnvironmentError} pointing
 * at {@code ./gradlew :web:installPlaywrightBrowsers}; a bad
 * {@code drivers.playwright.path} fails with a {@code ConfigError}.
 */
package dev.e2e.web;
