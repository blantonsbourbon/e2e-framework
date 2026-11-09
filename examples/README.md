# Web → JUnit → Allure example

This example uses Java 17, JUnit 5.12.2, Playwright Java 1.61.0, Allure Java 2.34.0 and Allure CLI 2.34.1. It does not consume the Desktop adapter or require its binary. Provision Chromium separately on a supported Linux or Windows node:

```sh
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium
# On Linux when OS packages must also be installed:
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium -PplaywrightWithDeps=true
./gradlew test
# Run even if the previous command failed; retain its exit code in CI.
./gradlew :allure:allureReport
```

The default `:examples:test` includes the real Chromium acceptance methods in `WebReportTest`. A deterministic HTML checkout is fulfilled through Playwright's native routing, without an external site or listening HTTP server. A passing case fills a name, saves, and uses a native Locator assertion to check the receipt. A second case deliberately asserts the wrong receipt. Both are static nested fixtures launched through the official JUnit Launcher: the outer test expects one pass and one failure. Gradle excludes nested class files from independent discovery, so this deliberate failure does not make a healthy acceptance run fail. An unexpected browser startup failure or any missing evidence makes the outer test fail; no selected browser is skipped.

The same checkout/report and video fixtures can be selected for Firefox or WebKit with `-De2e.web.browser=firefox` or `webkit`; Chromium remains the default. Browser labels are checked in the raw Allure results. For the complete enabled engine matrix on a prepared node:

```sh
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium,firefox,webkit -PplaywrightWithDeps=true
./gradlew :web:browserMatrix
# Execute the report integration once per engine, retaining each task's exit status in CI:
./gradlew :examples:test -De2e.web.browser=chromium
./gradlew :examples:test -De2e.web.browser=firefox
./gradlew :examples:test -De2e.web.browser=webkit
```

The Web suite also drives deterministic iframe, popup, upload, download, and conditional-wait fixtures and two concurrent cases with independent cookies, local storage and evidence. No fixture needs a listening server or external business site. An explicitly selected missing engine fails. Browser engine differences are selected at the process/task boundary; the business smoke is shared.

The outer test parses genuine Allure JSON and attachment references. It checks failed/passed states, failure text, PNG signature, fixture page URL, console output, page-error text and Trace ZIP contents. It invokes the actual pinned CLI and verifies `index.html` plus the HTML summary's pass/fail counts. The standalone example reports are in `examples/build/web-report-acceptance/browser-html/` under Gradle. `junit-html/` validates the same status/report path without launching a browser. HTML is generated and its data inspected; opening the UI in a browser is a separate acceptance step.

Gradle configures `e2e.results.directory` as the repository-root `build/allure-results`. Nested fixtures write isolated subdirectories below that root, so the canonical `:allure:allureReport` command finds both the examples and their expected failing fixtures. The consolidated report intentionally includes those fixture failures; the outer acceptance result explains the contract. Use `:examples:test --tests dev.e2e.examples.WebReportTest` to run only this slice. For an existing browser outside Playwright's default location, pass `-De2e.acceptance.browserExecutable=/absolute/path/to/chromium`.

Web failure evidence is produced through Core's lifecycle/evidence SPI and consumed by the Allure listener. Screenshot, page URL, console log, page errors and Trace attach before context closure. `evidence.policy` accepts `failure_only` (default), `always`, or `none`. `evidence.screenshots=false` disables screenshots and Trace screenshot frames; `evidence.snapshots=false` disables Trace DOM snapshots. `evidence.logs=false` disables text diagnostics and Trace, which can contain console data. These switches prevent collection/publication of their corresponding data. Declare injected credential environment variable names with `sensitive.environment` (for example `E2E_SENSITIVE_ENVIRONMENT=LOGIN_PASSWORD,API_TOKEN`); known values are redacted from URL/log producers before materialization and from Allure text before serialization. Known-sensitive scopes never record screenshots, Trace or video; `evidence.sensitive=true` explicitly marks such a scope. Disable unknown-content evidence when reliable redaction is unavailable. Direct user prints and user-written artifacts remain the consumer's responsibility. Optional `web.video=true` records each page and popup, finalizes on context close, then attaches WebM through the same evidence sink while the Allure case remains active. `evidence.screenshots=false` also disables video. Temporary recordings remain outside archived results until publication is permitted; successful failure-only recordings are deleted. Real-browser fixtures verify WebM EBML headers, popup console/errors, policy `none`, and media/log switches.

This sandbox cannot start Gradle's socket-based file-lock service. Cached Chromium also exits before page creation because native crashpad `setsockopt` returns `Operation not permitted`. A real-browser acceptance pass, screenshot/Trace artifact check, or browser inspection of HTML therefore cannot be claimed here. The explicit offline fallback compiles all sources against real cached jars, runs official JUnit, and generates actual Allure HTML for the browser-independent cases:

```sh
JAVA_HOME=/tmp/e2e-implementation/jdk21 \
PATH=/tmp/e2e-implementation/jdk21/bin:$PATH \
E2E_JAVA_TEST_ARGS='-De2e.verification.excludeTags=web-browser,browser -De2e.allure.cli.home=/tmp/e2e-implementation/allure-cli/allure-2.34.1' \
python3 /tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-7 core junit web allure examples
```

The runner prints `excluded tags (not accepted)`; this is explicitly partial validation. Removing `browser` from that exclusion attempts the real selected Chromium test and must fail on the blocked node. No fake browser, fabricated attachment, or assumption skip is used. Offline reports are under the repository's `build/web-report-acceptance/` because that runner uses the repository root as its working directory.


Native Windows acceptance is a separate opt-in source set: `./gradlew :examples:desktopAcceptance`. It is never added to `test`/`check`; selecting it on Linux fails rather than skipping. See [the fixture guide](../fixtures/windows/README.md) for .NET 10 publish commands, native driver setup, exact JVM configuration and pending Windows certification. Default Web examples retain their Desktop-free runtime classpath. Java helper `src/fixtureSupport/java/dev/e2e/examples/WindowsFixtureWindow.java` supplies prepare/reset/import operations for Desktop and cross-platform consumers. To reuse it in another acceptance source set, add `sourceSets.fixtureSupport.output` to its compile/runtime classpaths and extend `fixtureSupportImplementation` / `fixtureSupportRuntimeOnly`.

The cross-end order example shares a real browser page object between Linux Web-only coverage and Windows mixed coverage. `src/webFixtureSupport/java/dev/e2e/examples/OrderWebPage.java` fills an order form, clicks Export, and saves the actual Playwright `Download`. The page creates UTF-8 JSON with `orderId` and `customer`; Java reads those downloaded bytes and passes the downloaded path to the native importer. `OrderWebTest` runs with default `:examples:test`, checking both the fixed `ORDER-001` / `Ada` contract and a Unicode customer. Its runtime contains Web, JUnit and Allure, with no Desktop adapter or binary. The page is a deterministic application fixture delivered by Playwright routing, with actual DOM interaction and download behavior; it does not mock the browser.

```sh
# Linux or Windows with the selected browser provisioned:
./gradlew :examples:test --tests dev.e2e.examples.OrderWebTest

# Windows 11 x64 interactive node, after publishing the fixture and installing the native driver:
./gradlew :examples:crossAcceptance -De2e.desktop.binary=C:/tools/agent-desktop.exe -De2e.desktop.application=C:/work/e2e/artifacts/windows-fixture/self-contained/E2e.WindowsFixture.exe
# Preserve the test exit code, and generate reports even when it failed:
./gradlew :allure:allureReport
```

The complete consumer case is `CrossOrderTest.OrderCases.transfersTheBrowserDownloadToNativeUi` in `src/crossAcceptance/java/dev/e2e/examples/CrossOrderTest.java`. It has stable `@CaseId("CROSS-ORDER-IMPORT")` and stable parameter keys (`order-001`, `web-failure`, `desktop-failure`). Each invocation is one logical Allure case. The successful path contains two ordered `context.step` calls: Web generates the file, then Desktop imports that exact path and asserts the native read-only result `Imported:ORDER-001:Ada`. The sessions come from Core's production providers and remain lazy and local to the invocation. Selecting `run.target=cross_platform` acquires the Desktop lease during preflight, before the Web step, and holds it through evidence and cleanup. Browser state and temporary order files are independent for every invocation. The native task also limits execution to one fork; the cross-process mutex remains the protection across JVMs.

`CrossOrderTest` is an outer launcher acceptance test. It requires one real cross-end pass plus two expected assertion failures after real browser/native operations. The Web failure ends after its first step and never starts the Desktop session or app. It verifies one result per invocation, step order/status, target/identity metadata, existing attachment references, Web diagnostics for each failure, and a Desktop UIA snapshot for the native failure. Evidence may attach to its correct case; it does not need to attach to a running step to remain associated. It generates `build/cross-report-acceptance/html/index.html` relative to the examples test working directory and checks the actual HTML summary (one pass, two intentional failures). Nested case class files inherit the root test exclusion and are only launched by the outer test, so deliberate failures do not make a healthy acceptance task fail. Raw nested results are under `build/allure-results/examples-fixtures/cross-order/<uuid>/` at the repository root; their expected failures appear in consolidated reports.

`CrossStepReportTest` is separate reporting-only JUnit coverage. Its lifecycle fixtures never create browser or Desktop sessions; they validate two named steps, stable parameter identity, and after-step failure attachment association using the real Allure serializer. They are explicitly not native cross-end evidence. The full Windows case, its native evidence assertions and its HTML remain pending until run on an interactive Windows node. The Web-only download case subsequently passed through the default suite in ordinary Linux Java 17 / Chromium [CI run 42564506335](https://github.com/blantonsbourbon/e2e-framework/actions/runs/42564506335), alongside genuine Allure generation/archive. This restricted implementation node still cannot launch Chromium because of the established EPERM failure. Explicit `:examples:crossAcceptance` selection on Linux fails during production preflight, with no assumption skip.

Restricted-node verification for this slice compiled every Java source set with `--release 17` and ran 107 browser-excluded public JUnit tests with zero skips, aborts or failures. Real Allure lifecycle serialization and the existing nonbrowser HTML integration passed. A separate official JUnit selection of all three cross-end invocations on Linux exited 1: three failed initializations, no skips/aborts, three `broken` results with `CROSS_PLATFORM` identity and zero business steps. This verifies selected-platform refusal before Web startup; it does not certify the Windows chain. Offline commands/logs are `/tmp/e2e-implementation/verify-ticket12-full.py`, `ticket12-green-final.log`, and `ticket12-linux.log`; normal consumers use the Gradle commands above.
