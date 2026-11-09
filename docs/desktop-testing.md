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
   | `desktop.foreground-input` | allow keyboard/mouse-level ops (`type`, `right-click`, …); requires `mode=headed` |
   | `desktop.session-lock.timeout` / `.dir` | cross-process desktop mutex bounds |

4. Select desktop explicitly: `@E2eCase(requires = CaseRequirement.DESKTOP)`
   or `@Tag("desktop")`. On an unsupported environment the case **fails**
   during init — it never skips green.

## Writing a case

```java
@E2eCase(requires = CaseRequirement.DESKTOP)
@Test
void saveName(CaseContext context) throws Exception {
    DesktopSession session = (DesktopSession) context.desktopSession();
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
