# Windows UIA fixture

`E2e.WindowsFixture` 1.0.0 is the native application under test. It uses ordinary WPF controls and .NET 10 LTS (`net10.0-windows`), with no third-party packages, custom UIA peers, automation server, or bridge. The framework, JUnit tests, business window object, subprocess invocation and reporting remain Java.

The fixture-local `global.json` selects .NET SDK 10.0.402, allows later patches in that SDK feature band, and disables preview SDKs. Run from `fixtures/windows` so the SDK resolver finds this pin. Build and publish on a Windows node with that SDK installed:

```text
cd fixtures/windows
dotnet --info
dotnet build E2e.WindowsFixture/E2e.WindowsFixture.csproj -c Release
dotnet publish E2e.WindowsFixture/E2e.WindowsFixture.csproj -c Release -r win-x64 --self-contained true -o ../../artifacts/windows-fixture
```

The separate `windows-fixture-build` job in `.github/workflows/backend.yml` installs SDK 10.0.402 on Ubuntu 24.04 and publishes the same Windows x64 package with `-p:EnableWindowsTargeting=true`. To cross-build locally from `fixtures/windows`:

```text
dotnet publish E2e.WindowsFixture/E2e.WindowsFixture.csproj -c Release -r win-x64 --self-contained true -p:EnableWindowsTargeting=true -o ../../artifacts/windows-fixture
```

Microsoft documents [Windows targeting on a non-Windows host](https://learn.microsoft.com/en-us/dotnet/core/tools/sdk-errors/netsdk1100). This job checks compilation and packaging only and uploads the complete directory as `windows-fixture-win-x64-<run-attempt>`. The self-contained Windows x64 compile/publish passed in [CI run 42564506335](https://github.com/blantonsbourbon/e2e-framework/actions/runs/42564506335) using SDK 10.0.402. Linux cannot run WPF or certify UIA behavior. Real Windows acceptance below is still required.

Keep the entire published directory. Self-contained deployment includes the runtime; republish for runtime updates. Alternatively use `--self-contained false` and install the matching .NET 10 Windows Desktop Runtime. Record the real SDK/runtime patch, app version and executable hash on the node; the target framework alone does not establish these facts. There is one explicit `[STAThread] Main`, no XAML-generated entrypoint.

Run Java acceptance from the repository root on a signed-in, unlocked Windows 11 x64 desktop with compatible elevation. Install the pinned native agent-desktop 1.2.0 Windows executable first. Use one desktop execution slot per node:

```text
./gradlew :examples:desktopAcceptance -De2e.desktop.binary=C:/tools/agent-desktop.exe -De2e.desktop.application=C:/work/e2e/artifacts/windows-fixture/E2e.WindowsFixture.exe
./gradlew :examples:desktopAcceptance --tests dev.e2e.examples.WindowsFixtureTest.foregroundInputRequiresExplicitOptIn -De2e.desktop.binary=C:/tools/agent-desktop.exe -De2e.desktop.application=C:/work/e2e/artifacts/windows-fixture/E2e.WindowsFixture.exe -De2e.desktop.foreground.input=true
./gradlew :allure:allureReport
```

Run report generation as a separate step even after test failure, preserving the test exit status. Raw Allure output defaults to repository `build/allure-results/<run>/<shard>/`; `DesktopReportTest` also writes isolated nested fixture results below `examples-fixtures/desktop`, checks pass/fail status, case IDs, steps and attachment references, and generates `examples/build/desktop-report-acceptance/html/index.html` (its working-directory-relative `build/` location). `:allure:allureReport` consolidates all result-bearing directories into `allure/build/allure-report/index.html`. The nested report fixture deliberately fails one native assertion; the outer test verifies it. Linux selection must fail, with zero assumption skips; no unsupported-OS filter is applied. The default `./gradlew test` keeps Desktop acceptance and its adapter off the Web examples runtime classpath.

The source sets are `examples/src/desktopAcceptance/java` (real native tests) and `examples/src/fixtureSupport/java` (shared Java business object). The support object is `dev.e2e.examples.WindowsFixtureWindow`: `launch(CaseContext)` uses `desktop.application` and literal `desktop.arguments`, `prepare(DesktopApplication)` resets an existing main window, and `reset()`, `saveCustomer(...)`, `importFile(Path)` and `importOrder(Path, orderId, customer)` drive UI controls and assert native values. It retains only a case-local application/window and durable query conditions. Every test has an explicit `@CaseId`.

| Main AutomationId | Native control / accessible name | Behavior |
| --- | --- | --- |
| `fixture.main` | Window / `E2E Windows Fixture - Main` | Stable main identity and title. |
| `customerInput`, `saveButton`, `result` | TextBox / Customer, Button / Save, read-only TextBox / Business result | Save writes exactly `Saved:` plus input. Result starts `Ready`. |
| `resetButton` | Button / Reset | Clears inputs, import path, dynamic input/generation, checkbox/selection/expander/scroll state; closes the secondary window; result `Ready`. Repeated reset is safe. It never deletes imported files. |
| `openSecondaryButton` | Button / Open secondary | Opens/reuses one owned modeless window; main result `Secondary opened`. |
| `applyLeft`, `applyRight` | Two Buttons / Apply | Deliberate same-window role/name ambiguity; IDs produce `Applied:left` or `Applied:right`. |
| `dynamicInput`, `dynamicGeneration`, `replaceDynamicButton` | TextBox / Dynamic input, read-only TextBox / Dynamic generation, Button / Replace dynamic input | Replacement disconnects the old native object, creates an empty input with the same ID and increments generation from `0`. |
| `importFilePath`, `importButton` | TextBox / Business data file, Button / Import | Reads one business JSON file per button activation. |
| `approved`, `approvalState` | CheckBox / Approved, read-only TextBox / Approval state | `Checked` / `Unchecked`. |
| `delivery`, `deliveryState` | ComboBox / Delivery, read-only TextBox / Delivery state | Standard or Express; result reflects selected text. |
| `details`, `expansionState` | Expander / Details, read-only TextBox / Expansion state | `Expanded` / `Collapsed`. |
| `scrollArea`, `bottomButton`, `scrollState` | ScrollViewer / Scrollable rows, Button / Bottom, read-only TextBox / Scroll state | Top, then Scrolled for positive offset; invoking Bottom writes `Bottom reached`. |
| `nestedGroup1`…`nestedGroup4`, `nestedAction` | Nested GroupBox controls / Level 1…4, Button / Nested action | Real control-view nesting for partial observations; invoking leaf writes `Nested applied`. |

The secondary Window is `fixture.secondary`, title `E2E Windows Fixture - Secondary`. Customer, Save, Business result, Reset and Close use the same accessible names as their main equivalents; child IDs are explicitly distinct: `secondary.customerInput`, `secondary.saveButton`, `secondary.result`, `secondary.resetButton`, `secondary.closeButton`. State is independent. Scope by exact application process and window before resolving controls.

Business file contract for cross-end tests: one UTF-8 JSON object with nonblank string fields `orderId` and `customer`, for example `{"orderId":"ORDER-001","customer":"Ada"}`. Additional fields are ignored. Success is the visible value `Imported:ORDER-001:Ada` in main `result`; native invocation success or file existence alone cannot establish success. Invalid JSON/schema gives `Error:invalid-data`, a missing file gives `Error:file-not-found`, and inaccessible files give `Error:file-unreadable`. There is no file picker, clipboard transfer, watcher, network or modal error dialog. Each Java attempt owns its data directory; the fixture only reads a supplied file. See [sample JSON](business-order.json).

`WindowsFixtureTest` exercises basic save/reset, window isolation/ambiguity, replacement/nested queries, depth-limited observation refusal, a deliberately disconnected snapshot ref, business import and semantic controls. The raw stale probe is read-only: it expects a documented stale/expired-ref error and then checks a fresh locator. The fixture cannot guarantee an upstream stale code or UIA tree shape before real execution. A depth cap must be accompanied by actual native truncation metadata; missing descendants alone never establish partiality. These checks are acceptance requirements, not passed claims.

Actual Windows capability support table (entries require a real fixture + native binary + Java/JUnit run):

| Verified application/control | Verified operations | Evidence |
| --- | --- | --- |
| None yet | None | Real Windows execution pending. |

Pending certification includes WPF TextBox/readonly value, Button Invoke, CheckBox, ComboBox, Expander, ScrollViewer, multi-window scope, dynamic/stale/partial observations, explicit headed input, screenshots and Allure Desktop HTML. No row is certified from protocol fixtures or documentation. This implementation host is restricted Linux/WSL: Windows interop is blocked (`UtilBindVsockAnyPort` EPERM), and readable .NET SDK 10.0.203 files are only inventory. WPF startup, real UIA interaction and Desktop HTML acceptance were not executed here. The separate ordinary Ubuntu CI job has successfully compiled/published the Windows x64 fixture; that is build evidence only. Java protocol tests and nonbrowser Allure tests are separate evidence.

Relevant primary API contracts: [Microsoft Desktop SDK](https://learn.microsoft.com/en-us/dotnet/core/project-sdk/msbuild-props-desktop), [Application.Run](https://learn.microsoft.com/en-us/dotnet/api/system.windows.application.run?view=windowsdesktop-10.0), [AutomationProperties.SetAutomationId](https://learn.microsoft.com/en-us/dotnet/api/system.windows.automation.automationproperties.setautomationid?view=windowsdesktop-10.0), [TextBoxAutomationPeer](https://learn.microsoft.com/en-us/dotnet/api/system.windows.automation.peers.textboxautomationpeer?view=windowsdesktop-10.0), [agent-desktop semantic actions](https://agent-browser.dev/desktop/commands/interaction) and [native scroll syntax](https://agent-browser.dev/desktop/commands/scroll). UIA capability remains subject to the actual control and real node.

Restricted-node verification for this delivery: all Java sources, including `fixtureSupport` and `desktopAcceptance`, compiled with `--release 17` against the actual cached JUnit/driver/Allure jars. The nonbrowser official JUnit run passed 106 tests with zero skips/aborts/failures and exercised real Allure result serialization and HTML generation. Browser tags were explicitly excluded, so this is partial platform validation. Separately selecting the seven native `WindowsFixtureTest` methods through the official launcher and the production Desktop provider on Linux exited 1: all seven failed `DESKTOP_UNSUPPORTED_OS`, with zero skips/aborts; the raw results were `broken`. This is successful failure-boundary verification, not a Windows acceptance pass. Gradle itself remains blocked by this sandbox's network file-lock service. The source-set-aware offline helper lives outside the repository at `/tmp/e2e-implementation/verify-ticket11-full.py`; normal consumers use Gradle.
