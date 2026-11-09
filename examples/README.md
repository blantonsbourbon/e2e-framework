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

Web failure evidence is produced through Core's lifecycle/evidence SPI and consumed by the Allure listener. Screenshot, page URL, console log, page errors and Trace attach before context closure. `evidence.policy` accepts `failure_only` (default), `always`, or `none`. `evidence.screenshots=false` disables screenshots and Trace screenshot frames; `evidence.snapshots=false` disables Trace DOM snapshots. `evidence.logs=false` disables text diagnostics and Trace, which can contain console data. These switches prevent collection/publication of their corresponding data; arbitrary page content and URLs are not automatically redacted. Disable evidence that may contain secrets. Optional `web.video=true` records each page and popup, finalizes on context close, then attaches WebM through the same evidence sink while the Allure case remains active. `evidence.screenshots=false` also disables video. Temporary recordings remain outside archived results until publication is permitted; successful failure-only recordings are deleted. Real-browser fixtures verify WebM EBML headers, popup console/errors, policy `none`, and media/log switches.

This sandbox cannot start Gradle's socket-based file-lock service. Cached Chromium also exits before page creation because native crashpad `setsockopt` returns `Operation not permitted`. A real-browser acceptance pass, screenshot/Trace artifact check, or browser inspection of HTML therefore cannot be claimed here. The explicit offline fallback compiles all sources against real cached jars, runs official JUnit, and generates actual Allure HTML for the browser-independent cases:

```sh
JAVA_HOME=/tmp/e2e-implementation/jdk21 \
PATH=/tmp/e2e-implementation/jdk21/bin:$PATH \
E2E_JAVA_TEST_ARGS='-De2e.verification.excludeTags=web-browser,browser -De2e.allure.cli.home=/tmp/e2e-implementation/allure-cli/allure-2.34.1' \
python3 /tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-7 core junit web allure examples
```

The runner prints `excluded tags (not accepted)`; this is explicitly partial validation. Removing `browser` from that exclusion attempts the real selected Chromium test and must fail on the blocked node. No fake browser, fabricated attachment, or assumption skip is used. Offline reports are under the repository's `build/web-report-acceptance/` because that runner uses the repository root as its working directory.
