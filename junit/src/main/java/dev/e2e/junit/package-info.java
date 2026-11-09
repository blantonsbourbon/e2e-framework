/**
 * JUnit 5 integration for the E2E framework.
 *
 * <p>{@link dev.e2e.junit.E2eExtension} manages each test method invocation
 * as a case attempt: it freezes the {@code E2eConfig} snapshot before any
 * driver init, injects a {@link dev.e2e.junit.CaseContext} exposing
 * step/evidence/config/budget APIs plus lazy Web/Desktop session factories,
 * captures and classifies failures into the core {@code ErrorKind}
 * taxonomy, runs failure-evidence hooks, performs bounded cleanup on every
 * outcome (success, failure, assumption-skip), and emits a
 * {@link dev.e2e.junit.CaseResult} for reporting.
 *
 * <h2>Selection conventions</h2>
 * <ul>
 *   <li>Standard JUnit selection applies unchanged: {@code @Tag}, class and
 *       method selectors, and {@code @ParameterizedTest} filtering all work
 *       through the platform — the extension adds no parallel mechanism.</li>
 *   <li>{@code @E2eCase(id = "stable.id")} gives a case an explicit stable ID;
 *       otherwise the method name is used. Parameterized invocations get a
 *       stable argument-derived {@code paramKey} (see
 *       {@link dev.e2e.junit.CaseContext#paramKey()}).</li>
 *   <li>Desktop dependency checks run only for cases that explicitly require
 *       Desktop ({@code @E2eCase(requires = DESKTOP)} or
 *       {@code @Tag("desktop")}). Unselected Desktop dependencies are never
 *       checked, so Web-only runs stay green on any OS. Selecting Desktop on
 *       an unsupported OS/environment <em>fails</em> the case during init —
 *       it is never silently skipped to green.</li>
 * </ul>
 */
package dev.e2e.junit;
