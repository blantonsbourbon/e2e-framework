# Desktop (agent-desktop / Windows UIA) testing

How to write and run desktop E2E cases with this framework.

## Consumer setup

1. Put `dev.e2e:desktop` (+ `dev.e2e:junit`, `dev.e2e:allure` for reporting)
   on the test classpath.
2. Enable JUnit extension auto-detection
   (`junit.jupiter.extensions.autodetection.enabled=true`) or declare
   `@ExtendWith({E2eExtension.class, DesktopExtension.class})` —
   `DesktopExtension` auto-installs the per-case `DesktopSession` factory.
3. Configure the driver through the standard config layers
   (`e2e.properties`, `E2E_*` env vars, `-De2e.*` system properties, or
   `@E2eCase(config = {...})`):

   | Key | Meaning |
   |---|---|
   | `drivers.agent-desktop.path` | agent-desktop binary (required for desktop cases) |
   | `drivers.agent-desktop.state-dir` | dedicated `AGENT_DESKTOP_HOME` state dir |
   | `drivers.agent-desktop.version` | optional exact binary version pin (preflight rejects mismatches) |
   | `drivers.agent-desktop.protocol-versions` | comma-separated accepted envelope protocol versions (default `2.6`) |
   | `desktop.foreground-input` | allow keyboard/mouse-level ops (`type`, `right-click`, …); requires `mode=headed` |
   | `desktop.session-lock.timeout` / `.dir` | cross-process desktop mutex bounds |
   | `app.path` / `app.args` | application to launch and its arguments (`DesktopSession.launchConfiguredApp()`) |
   | `app.attach-existing` | `true` lets `launch` attach to a running instance; `false` (default) forces `--no-attach` |
   | `window.title` / `window.app-name` | window title for `configuredWindow(app)`; app name for `attachConfiguredApp()` |

   `base.url` stays web-side: cross-end cases read it from
   `context.config().baseUrl()` — the desktop launch path does not consume
   it. All desktop action/assertion defaults are nested budgets
   (`min(case remaining, timeouts.action|assertion)`), so `timeouts.case`
   bounds the whole desktop flow too.

4. Select desktop explicitly: `@E2eCase(requires = CaseRequirement.DESKTOP)`
   or `@Tag("desktop")`. On an unsupported environment the case **fails**
   during init — it never skips green.

## Writing a case

```java
@E2eCase(requires = CaseRequirement.DESKTOP)
@Test
void saveName(CaseContext context) throws Exception {
    DesktopSession session = (DesktopSession) context.desktopSession();
    // Config-driven variant (app.path/app.args/app.attach-existing +
    // window.title/window.app-name from e2e.properties/env/sysprops):
    //   DesktopApp app = session.launchConfiguredApp();   // or attachConfiguredApp()
    //   DesktopWindow window = session.configuredWindow(app);
    DesktopApp app = session.launchApp(LaunchSpec.of("C:\\apps\\Fixture.exe"));
    DesktopWindow window = app.windowByTitle("E2E Fixture");

    window.byAutomationId("NameField").setText("devin", context.actionBudget());
    window.byAutomationId("SaveButton").click(context.actionBudget());
    window.byAutomationId("ResultLabel").expect()
            .hasValue("saved:devin", context.assertionBudget());
}
```

Locators hold query conditions and re-resolve against a fresh snapshot on
every interaction; app+window scoping (`--app`, `--window-id`) prevents
cross-window/cross-app misoperation. Semantic UIA ops (`click`,
`set-value`, `check`, window ops) are always allowed; foreground-input ops
fail closed with `FOREGROUND_INPUT_DISABLED` unless
`desktop.foreground-input=true` (which also propagates `--headed` to the
CLI).

## Fixture application

`fixtures/e2e-desktop-fixture/` is the controllable, resettable Windows test
app (WinForms/.NET Framework 4.8, no extra runtime). See its README for
build/run/reset and the UIA AutomationId contract. Do **not** use
Notepad/Calculator — their control naming varies across Windows versions.

## Linux verification vs Windows acceptance

The desktop module's `FakeAgentDesktopUi` test double models the fixture's
UIA tree (`desktop/src/test/resources/fake-desktop/`), so the full
framework path — session → mutex → preflight → locator → actions →
assertions → Allure — runs on Linux CI inside
`DesktopChainVerificationTest` (ticket #11). That verifies framework
behavior, **not** real Windows UIA: acceptance A5–A7 still requires a real
Windows 11 x64 interactive node (built fixture exe + real agent-desktop
binary), and the capability support table must only record control/app
types actually verified there.

## Cross-end (Web → Desktop) cases

`@E2eCase(requires = {WEB, DESKTOP})` runs both halves inside ONE logical
case: the Web step generates business data on a loopback fixture and the
Desktop step consumes/displays it through `DesktopSession`, all under
ordered Allure steps (acceptance A8, ticket #12 — see
`desktop/src/test/java/dev/e2e/desktop/fixtures/CrossEndCases.java` and
`CrossEndVerificationTest`). The `DESKTOP` requirement still triggers
`DesktopSupport` preflight and holds the cross-process desktop session
mutex for the whole mixed case; the Web session is created lazily inside
the same case scope and stays isolated per attempt. On Linux the Web half
runs real Chromium while the Desktop half runs against the fake; on a
Windows node the same code drives the real fixture app — real-desktop
cross-end verification is deferred to that node (same caveat as A5–A7).
