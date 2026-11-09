# Pure Java E2E Framework

Java 17 libraries for JUnit 5 tests that drive Web applications with Playwright Java and Windows applications with the native agent-desktop CLI. Core supplies configuration, case ownership, deadlines, steps and evidence; the official Allure JUnit adapter writes standard results and HTML. No Spring container, service or database is required. Framework code, business objects and tests are Java; browser engines, Playwright's bundled driver and the Windows executable are runtime dependencies.

Choose the adapters your tests use:

| Artifact (`dev.e2e`, version `0.1.0-SNAPSHOT`) | Responsibility |
| --- | --- |
| `e2e-core` | Dependency-free production API: configuration, scope, budgets and evidence |
| `e2e-junit` | JUnit extension, case context, selection and explicit whole-case retries |
| `e2e-web` | Native Playwright `Page`, `Locator` and per-case browser context |
| `e2e-desktop` | Typed Windows application/window queries, actions and state assertions |
| `e2e-allure` | Official Allure integration, privacy filtering and validated shard merge |

A Web-only consumer adds `e2e-web`, `e2e-junit` and `e2e-allure`; its transitive classpath contains no Desktop adapter and needs no Desktop executable. Desktop consumers replace Web with `e2e-desktop`; cross-end consumers add both. Playwright's own condition waits and typed DOM API remain available, while Desktop uses application/window scopes and fresh UIA observations.

## Build and consume

Use JDK 17 or newer. The wrapper pins Gradle 8.14.3, and all Java sources compile with `--release 17`. Dependency versions are pinned in [the version catalog](gradle/libs.versions.toml). Initial dependency resolution needs the Gradle distribution service and Maven Central.

```sh
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium
# Linux nodes needing browser OS packages add -PplaywrightWithDeps=true.
./gradlew build
./gradlew verifyPublications
```

On Windows use `gradlew.bat`. The default build includes real Chromium examples, so provision the selected browser first. Optional native source sets compile with `:examples:desktopAcceptanceClasses :examples:crossAcceptanceClasses`; they execute only when their acceptance tasks are selected.

`publish` writes standard jars, sources, Javadocs, POMs and Gradle module metadata to `build/repository`. `verifyPublications` invokes local publication and checks these artifacts, Java 17 bytecode and Core's empty production dependency graph. `publishToMavenLocal` is also available. No remote package release is configured.

For a Gradle consumer, set the local repository to your framework checkout's absolute `build/repository` path:

```groovy
repositories {
    maven { url = uri('/absolute/framework/build/repository') }
    mavenCentral()
}
dependencies {
    testImplementation 'dev.e2e:e2e-web:0.1.0-SNAPSHOT'
    testImplementation 'dev.e2e:e2e-junit:0.1.0-SNAPSHOT'
    testImplementation 'dev.e2e:e2e-allure:0.1.0-SNAPSHOT'
    testRuntimeOnly 'org.junit.jupiter:junit-jupiter-engine:5.12.2'
}
test { useJUnitPlatform() }
```

Maven uses the same coordinates and a `file:///absolute/framework/build/repository` repository. Add these three dependencies with `test` scope, Jupiter Engine 5.12.2, and a JUnit Platform-capable Surefire plugin. The complete [standalone Maven POM](verification/consumer/pom.xml) and [standalone Gradle build](verification/consumer/build.gradle) compile and load published public APIs and reject a transitive Desktop dependency:

```sh
./gradlew -p verification/consumer -Pe2eRepository=/absolute/framework/build/repository verifyConsumer
mvn -f verification/consumer/pom.xml -De2e.repository=file:///absolute/framework/build/repository verify
```

## Java test entrypoint

Register the extension explicitly; session providers and the Allure listener are discovered from the selected dependencies:

```java
@ExtendWith(E2eExtension.class)
class CheckoutTest {
    @Test @org.junit.jupiter.api.Tag("smoke") @CaseId("CHECKOUT-SAVE")
    void saves(CaseContext context) throws Exception {
        context.step("save customer", () -> {
            var page = context.session(WebSession.class).page();
            page.setContent("<input aria-label='Customer'><button onclick=\"document.querySelector('output').textContent='Saved'\">Save</button><output></output>");
            page.getByLabel("Customer").fill("Ada");
            page.getByText("Save", new Page.GetByTextOptions().setExact(true)).click();
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("output")).hasText("Saved");
        });
    }
}
```

Imports are `dev.e2e.junit.*`, `dev.e2e.web.WebSession`, `com.microsoft.playwright.Page`, `org.junit.jupiter.api.Test` and `org.junit.jupiter.api.extension.ExtendWith`. Keep native handles and page/window objects local to each case and its owner thread. Sessions initialize lazily; framework-owned resources close after evidence collection. Attached Windows applications remain running.

For Desktop, register an extension with `.overrides(Map.of("run.target", "desktop"))`, configure the native binary/application, and use the typed API inside a test:

```java
var app = context.session(DesktopSession.class).launch(
    context.config().get(ConfigKeys.DESKTOP_APPLICATION), List.of());
var window = app.window("E2E Windows Fixture - Main");
window.locator(DesktopQuery.byAutomationId("customerInput")).setValue("Ada");
window.locator(DesktopQuery.byAutomationId("saveButton")).click();
window.locator(DesktopQuery.byAutomationId("result")).expectValue("Saved:Ada");
```

The [Windows fixture guide](fixtures/windows/README.md) describes agent-desktop 1.2.0 provisioning and the WPF fixture. Desktop execution requires Windows 11 x64, a signed-in unlocked interactive desktop, compatible elevation and one execution slot per node. A cross-process lease covers the entire selected Desktop/cross-end lifecycle. Explicit Desktop selection on Linux or with missing dependencies fails.

The executable [cross-end example](examples/src/crossAcceptance/java/dev/e2e/examples/CrossOrderTest.java) sets `run.target=cross_platform`: one case exports actual downloaded JSON through Web, then imports that file into the native fixture and asserts its visible business result. Both named steps belong to one Allure case. Run it on the prepared interactive Windows node:

```text
gradlew.bat :examples:desktopAcceptance :examples:crossAcceptance -De2e.desktop.binary=C:/tools/agent-desktop.exe -De2e.desktop.application=C:/work/E2e.WindowsFixture.exe
gradlew.bat :allure:allureReport
```

The parallel implementation's [WinForms fixture](fixtures/e2e-desktop-fixture/README.md)
is retained as an additional Windows test target, with a current [Desktop usage guide](docs/desktop-testing.md).
The [shell CI entrypoint](ci/README.md) also uses the consolidated framework tasks.

## Selection, parallelism and attempts

IDE and ordinary Gradle/JUnit execution use the extension without retries. The production launcher owns explicit whole-case retries and treats zero selected cases as an error:

```java
var result = JUnitLauncher.builder()
    .selectors(org.junit.platform.engine.discovery.DiscoverySelectors.selectClass(CheckoutTest.class))
    .filters(org.junit.platform.launcher.TagFilter.includeTags("smoke & !slow"))
    .configurationParameters(Map.of("junit.jupiter.testinstance.lifecycle.default", "per_method"))
    .retries(1)
    .parallelism(2)
    .build().execute();
if (!result.successful()) throw new AssertionError("Selected E2E suite failed");
```

Use `DiscoverySelectors.selectMethod(...)`, `selectIteration(...)` or `selectUniqueId(...)` for precise method/parameter selection. JUnit invocation indices are zero based. The launcher CLI uses the consumer's test runtime classpath:

```sh
java -cp "$TEST_CLASSPATH" dev.e2e.junit.JUnitLauncher --class example.CheckoutTest --tag smoke --retries 1 --parallelism 2
java -cp "$TEST_CLASSPATH" dev.e2e.junit.JUnitLauncher --method 'example.CheckoutTest#saves(dev.e2e.junit.CaseContext)'
```

Retries default to zero; a retry count is the number of additional attempts. Only failed selected invocations rerun, after cleanup, with fresh scope/sessions and execution UUIDs. A recovered final attempt succeeds while `result.attempts()` and Allure retain earlier failures. Exhausted tests, container/discovery failures and empty selection fail. JUnit annotations/resource restrictions and the Desktop lease still constrain parallelism. Native business actions are never automatically replayed; opt into whole-case retries only where repeating business work is acceptable.

Use stable `@CaseId` values and unique, non-sensitive parameter display keys (`@ParameterizedTest(name = "{0}")`). Parameter sources must remain deterministic across attempts. History includes logical case/parameter, selected target, relevant Web browser and actual OS dimensions, and excludes run/node/attempt/temporary paths. Different attempts remain distinct raw results. Allure HTML groups retries under their logical case, so its case total can be smaller than the raw attempt count.

## Evidence and secrets

Configuration resolves once per case: explicit extension overrides, JVM `-De2e.*` properties, `E2E_*` environment variables, environment properties, then defaults. See [Core](core/README.md), [JUnit](junit/README.md), [Web](web/README.md), [Desktop](desktop/README.md), [Allure](allure/README.md) and [examples](examples/README.md) for the typed APIs and configuration keys.

Inject credentials through environment variables and list their **names**, never their values, in `E2E_SENSITIVE_ENVIRONMENT` (or `-De2e.sensitive.environment`). For example, set `E2E_SENSITIVE_ENVIRONMENT=LOGIN_PASSWORD,API_TOKEN` while your secret store supplies those variables. Values are snapshotted and redacted before framework diagnostic/report persistence. `sensitive.parameters` removes named Allure parameters before serialization; Allure's display-only hidden/masked flags do not remove raw values.

Known sensitive cases disable screenshot/trace/video capture because those formats cannot be reliably text-redacted. Set `evidence.sensitive=true` explicitly when application content is sensitive even without a configured secret value. `evidence.policy=none` disables evidence collection; individual screenshot/snapshot/log switches further restrict collection. Text evidence and framework diagnostics are filtered before writing. Do not print credentials through user `System.out`, test names/argument displays, third-party logs or external tools: those independent outputs remain the consumer's responsibility. Keep credentials out of source files and JVM argument values.

The case deadline interrupts cooperative Java work and prevents later actions; cleanup and evidence have bounded budgets on the owner thread. Uninterruptible native calls, including APIs lacking close timeouts, still require an outer worker/CI process deadline. Forced process termination cannot guarantee final results.

## Reports and CI

Raw results live under `build/allure-results/<run>/<shard>/`, including isolated nested acceptance fixtures. Run HTML generation separately after test failure and preserve the original test exit status:

```sh
./gradlew :allure:allureReport
# allure/build/allure-report/index.html
```

The report task validates/merges result-bearing shards before invoking pinned Allure CLI 2.34.1. For downloaded node artifacts, use `-PallureResults=/absolute/node-results`. The public merge API accepts exact shard directories and an output path that does not exist:

```java
ResultShardMerger.merge(List.of(linuxShard, windowsShard), mergedOutput);
```

Its CLI is `java -cp "$REPORT_CLASSPATH" dev.e2e.allure.ResultShardMerger OUTPUT SHARD...`. It validates UUIDs, container children, nested attachments, safe paths and bytes before publishing output. Identical duplicate UUIDs/attachments deduplicate; conflicting copies fail. Input shards remain untouched. Per-shard report-wide environment/executor/category/history data are ignored; the aggregation owner adds common metadata and history after merging. See [merge details](allure/README.md).

[Backend CI](.github/workflows/backend.yml) runs on pull requests and manual dispatch, without duplicate push runs. Linux selects Chromium/Firefox/WebKit; hosted Windows selects Chromium and the Java build. Linux also compiles every optional Java source set and validates published artifacts with both consumers. Tests retain failing status while separate `always()` steps generate HTML and archive raw results. The aggregate job requires every selected node's raw results, validates attachment links, and creates a combined report. Expected-failure acceptance fixtures appear as failures inside reports; their outer tests assert those outcomes. `:examples:ciFailureContract` separately verifies a production launcher process really exits nonzero and its retained raw results still generate HTML, plus a zero-selected process failure.

Native acceptance is opt-in through manual dispatch input `native_windows=true`. Configure a self-hosted runner with labels `Windows`, `X64`, `e2e-interactive`, one execution slot and an unlocked interactive user session; set repository variable `E2E_DESKTOP_BINARY` to its pinned native executable. It downloads the compiled fixture, runs selected Desktop/cross-end tasks, and archives diagnostics even after failures. Pull requests do not queue for unavailable interactive hardware.

When individual CI jobs are rerun, aggregation selects the latest available artifact for each required node from that workflow run. Previously passed nodes retain their archived results; every framework retry attempt inside each selected shard remains present.

| Validation | Evidence / current limit |
| --- | --- |
| Linux Java 17 build, real Chromium, Allure HTML/archive | Passed in [CI run 42564506335](https://github.com/blantonsbourbon/e2e-framework/actions/runs/42564506335) before the final hardening changes |
| Windows x64 self-contained WPF compile/publish | Passed with .NET SDK 10.0.402 in the same CI run; compilation does not certify native UI behavior |
| Expanded browser/Windows matrix, local publication consumers, final hardening | Executed by [Backend validation](https://github.com/blantonsbourbon/e2e-framework/actions/workflows/backend.yml); inspect the revision's checks and archived raw/HTML reports |
| Real Windows UIA, foreground input and cross-end chain | Pending interactive Windows node execution; no certified control/application coverage claimed |
| Restricted implementation node | Cached real Java/JUnit/Allure checks available; Gradle socket locking, Chromium crashpad sockets and Windows interop blocked |
