# Examples

Minimal reproducible entry points for the framework's three usage shapes.
The `examples` module is a test/demo harness — it is **not** published as a
Maven artifact (only `core`, `junit`, `web`, `desktop`, `allure` are).

## Web slice — `dev.e2e.examples.slice`

Self-contained Chromium cases against a loopback `FixtureServer`
(`slice/FixtureServer.java`). Run via the dedicated Gradle task, which also
generates and verifies the Allure HTML report:

```bash
./gradlew :examples:webSliceTest :examples:test
```

- `WebSliceCases` — pass + deliberate assertion failure (status-mapping demo)
- `WebInteractionCases` — iframe, popup, upload, download, delayed waits
- `WebParallelCases` — parallel isolation (cookies/storage per case)
- `WebBrowserMatrixCases` — `@ParameterizedTest` over chromium/firefox/webkit
  (`-Pe2e.web.browsers=` or `E2E_WEB_MATRIX_BROWSERS` to narrow the matrix)

`JunitExtensionExampleTest` / `ScaffoldExampleTest` show plain
`@ExtendWith`/auto-detection wiring without a browser.

## Desktop + cross-end — `dev.e2e.desktop.fixtures` (desktop module tests)

The real desktop cases live with the desktop driver tests because they need
the `FakeAgentDesktop` contract-test double:

- `desktop/src/test/java/dev/e2e/desktop/fixtures/DesktopChainCases.java` —
  launch → locate → act → assert against the fake UIA tree
- `desktop/src/test/java/dev/e2e/desktop/fixtures/DesktopEvidenceCases.java` —
  failure-evidence capture (action log, stderr tail, UIA snapshots)
- `desktop/src/test/java/dev/e2e/desktop/fixtures/CrossEndCases.java` —
  `@E2eCase(requires = {WEB, DESKTOP})`: Web generates data, the desktop app
  consumes it — one logical Allure case with both halves as steps (A8)

They run through `DesktopChainVerificationTest`,
`DesktopEvidenceVerificationTest` and `CrossEndVerificationTest` on any OS
(the fake driver stands in for agent-desktop; real Windows acceptance is
deferred to a Windows node — see `docs/desktop-testing.md`).

```bash
./gradlew :desktop:test
```

## Consumer quickstart

1. Add `dev.e2e:junit` + the module(s) you need (`web`, `desktop`,
   `allure`) as ordinary Maven/Gradle dependencies — `publishToMavenLocal`
   or a repository publish makes `dev.e2e:*` resolvable.
2. Enable extension auto-detection or declare
   `@ExtendWith({E2eExtension.class, WebExtension.class, DesktopExtension.class})`.
3. Configure via `e2e.properties`, `E2E_*` env vars, `-De2e.*` system
   properties, or `@E2eCase(config = {...})` — see `docs/desktop-testing.md`
   for the desktop keys.
