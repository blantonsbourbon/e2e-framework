# Desktop testing

The consolidated Desktop API and configuration are documented in [desktop/README.md](../desktop/README.md). Desktop execution requires an interactive Windows node, pinned agent-desktop 1.2.0/protocol 2.6, compatible elevation, and an exclusive node lease. Explicit Desktop selection fails on unsupported environments.

Two independent fixture applications are retained:

- [WPF fixture](../fixtures/windows/README.md): the default target for the delivered Desktop and cross-end acceptance source sets, including business-order import.
- [WinForms fixture](../fixtures/e2e-desktop-fixture/README.md): the parallel branch's .NET Framework 4.8 application with its original control IDs. It is an additional manual test target; its native UIA coverage remains unverified.

For the WinForms fixture, configure an extension with `run.target=desktop` and `desktop.application` pointing to its executable. The same current typed API drives its original controls:

```java
var app = context.session(DesktopSession.class).launch(
    context.config().get(ConfigKeys.DESKTOP_APPLICATION), List.of());
var window = app.window("E2E Fixture");
window.locator(DesktopQuery.byAutomationId("NameField")).setValue("Ada");
window.locator(DesktopQuery.byAutomationId("SaveButton")).click();
window.locator(DesktopQuery.byAutomationId("ResultLabel")).expectValue("saved:Ada");
```

Imports are `dev.e2e.desktop.*`, `dev.e2e.core.ConfigKeys`, and `java.util.List`; `context` is the injected `dev.e2e.junit.CaseContext`. Register `E2eExtension` as shown in the [root guide](../README.md).

Framework-owned applications close after evidence collection; attached applications stay running. Typed locators resolve fresh app/window-scoped observations. Foreground input requires explicit opt-in and headed mode.

See [examples](../examples/README.md) for the native Desktop/cross-end tasks and [CI](../ci/README.md) for archival/reporting. Passing protocol fixtures or compiling a Windows executable does not certify real UIA behavior.
