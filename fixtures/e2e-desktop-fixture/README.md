# E2E Desktop Fixture (Windows)

Additional WinForms test application retained from the parallel implementation.
The delivered native acceptance tasks use the [WPF fixture](../windows/README.md);
this application's real UIA behavior remains to be verified on an interactive node.
It replaces Notepad/Calculator: control identity does not depend on OS
version naming, the app is controllable, and it is trivially resettable.

## UIA identity contract

| UIA AutomationId (`Control.Name`) | UIA Name (`Text`/`AccessibleName`) | Role |
|---|---|---|
| `NameField` | Name | Edit |
| `SaveButton` | Save → Save Renamed (after `RenameButton`) | Button |
| `ResultLabel` | Result | Text |
| `OpenSecondButton` | Open Second Window | Button |
| `DetailsToggleButton` | Show Details | Button |
| `DetailsPanel` | Details | Group (hidden until toggled) |
| `DetailField` | Detail Note | Edit |
| `AgreeCheck` | Agree | CheckBox |
| `ChoiceCombo` | Choice | ComboBox |
| `LogArea` | Log | List |
| `RenameButton` | Rename Save | Button |
| `TwinA`, `TwinB` | Twin Action (same name ×2) | Button |
| `MainDuplicateButton` | Duplicate Action | Button |
| `MainMarker` | Marker | Text |
| `ResetButton` | Reset | Button |

Second window (`E2E Fixture — Second`, opened via `OpenSecondButton`):
`SecondField`, `SecondSaveButton`, `SecondResult`, `SecondDuplicateButton`
(same accessible name "Duplicate Action" as the main window — scoping must
prevent cross-window operation), `SecondMarker`, `CloseSecondButton`.

> **AutomationId note.** WinForms surfaces `Control.Name` as the UIA
> AutomationId through the MSAA→UIA proxy. This is stable across Windows
> versions for explicitly named controls. Role+name locators are the
> documented fallback and are what the Linux fake exercises as primary;
> verify AutomationId resolution on the real node before locking the
> capability support table (spec: 能力支持表只记录实际通过的控件类型).

## Build

Requires .NET SDK (or MSBuild) on the Windows node — no other tooling:

```powershell
dotnet build E2eDesktopFixture.csproj -c Release
# → bin\Release\net48\E2eDesktopFixture.exe
```

Alternative without the SDK (framework `csc.exe` ships with Windows):

```powershell
C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe `
  /nologo /target:winexe /platform:anycpu /utf8output `
  /r:System.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll `
  /out:E2eDesktopFixture.exe Program.cs
```

## Run / reset

```powershell
.\E2eDesktopFixture.exe            # starts in deterministic initial state
.\E2eDesktopFixture.exe --anything # args ignored; state is never persisted
```

- **Reset**: click the `Reset` button, or simply restart the process —
  there is no persisted state.
- **Deterministic initial state**: `ResultLabel`/`SecondResult` = "ready",
  `MainMarker`/`SecondMarker` = "main"/"second", `NameField`/`SecondField`/
  `DetailField` empty, `DetailsPanel` hidden, `AgreeCheck` unchecked,
  `ChoiceCombo` = "A", `LogArea` empty, `SaveButton` text = "Save".

## Framework usage and verification

Use the current typed Desktop API as shown in [desktop-testing.md](../../docs/desktop-testing.md).
The Windows Web CI job compiles this application with the built-in .NET Framework compiler
and archives the executable. Compilation does not certify native UIA behavior. Record control
support only after exercising this executable with the real pinned driver on an interactive node.
