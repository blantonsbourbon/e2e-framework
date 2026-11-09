# Playwright Web sessions

Add `dev.e2e:e2e-web:0.1.0-SNAPSHOT` and `dev.e2e:e2e-junit:0.1.0-SNAPSHOT` to a Java 17 test project. Web production dependencies are Core and Playwright Java **1.61.0**; Web does not depend on JUnit, Desktop, or Allure. Its native Playwright types are exported to consumers.

```java
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.E2eExtension;
import dev.e2e.web.WebSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

@ExtendWith(E2eExtension.class)
class GreetingTest {
    @Test void savesName(CaseContext context) {
        WebSession web = context.session(WebSession.class);
        web.page().setContent("<label>Name<input aria-label='Name'></label>");
        web.page().getByLabel("Name").fill("Ada");
        assertThat(web.page().getByLabel("Name")).hasValue("Ada");
    }
}
```

`META-INF/services/dev.e2e.core.SessionProvider` discovers `WebSessionProvider` automatically. Provider construction is inert; selected Web preflight validates configuration and explicit executable/storage-state paths without starting a driver. The session is created lazily on the first request; repeated requests return the case-local instance. `context.session(WebSession.class, WebSession::open)` is the explicit factory alternative and performs the same validation.

Each case creates its own Playwright instance, browser, isolated `BrowserContext`, and initial `Page` on its JUnit worker. There is no cross-case browser, page, cookie, storage, or mutable session reuse. Parallel workers create and close their own instances. Case cleanup owns all these resources; consumers should register additional lifecycle diagnostics with `context.scope().registerLifecycle(...)` rather than closing the context early.

## Configuration

Core precedence applies: explicit case overrides, `e2e.*` JVM properties, `E2E_*` environment variables, environment config, defaults. The case snapshot is immutable. See [Core](../core/README.md) and [JUnit](../junit/README.md).

| Key | Default | Meaning |
| --- | --- | --- |
| `web.browser` | `chromium` | `chromium`, `firefox`, `webkit` |
| `web.headed` | `false` | Native launch headless is the inverse |
| `web.storage.state` | absent | Read-only input file, loaded freshly for each case; never overwritten or implicitly saved |
| `web.trace` | `true` | Record native trace and finalize before context close |
| `web.video` | `false` | Record native video; context close finalizes files and post-close diagnostics attach them |
| `base.url` | `http://localhost` | Native context base URL |
| `timeout.driver` | 30 seconds | Browser launch bounded by remaining case budget |
| `timeout.action` | 10 seconds | Native context default action/navigation timeout, refreshed on page/context access |
| `timeout.assertion` | 10 seconds | Available through `assertionTimeoutMillis()` for explicit native assertion options |
| `web.options` | empty map | Java-only nested `launch` and `context` maps described below |

`web.options.launch` accepts `executablePath` (Path or text), `channel` (text; Chromium distributions only), `args` (list of argument strings), and `slowMo` (nonnegative milliseconds). `web.options.context` accepts Boolean `acceptDownloads`, `ignoreHTTPSErrors`, `javaScriptEnabled`, `bypassCSP`; text `locale`, `timezoneId`, `userAgent`; and `viewportSize` as a map with positive integer `width` and `height`. Unsupported options fail preflight. Browser selection, headed mode, storage-state, trace, video, and timeout budgets use the named framework keys and cannot be silently overridden in native maps. More advanced operations remain available through the native case context/page.

```java
E2eExtension.builder().overrides(java.util.Map.of(
    "web.browser", "firefox",
    "web.headed", true,
    "web.storage.state", java.nio.file.Path.of("fixtures/login.json"),
    "web.options", java.util.Map.of("context", java.util.Map.of(
        "locale", "en-US", "viewportSize", java.util.Map.of("width", 1280, "height", 720)))
)).build();
```

Missing browser executables fail as `EnvironmentException` with the original driver cause and a matching install command. Install browser binaries and OS dependencies as a separate node-preparation step, using this module's exact runtime classpath:

```sh
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium
# Equivalent direct Java invocation:
java -cp '<runtime-classpath>' com.microsoft.playwright.CLI install chromium
# On a supported Linux build node with package-install permissions:
java -cp '<runtime-classpath>' com.microsoft.playwright.CLI install --with-deps chromium
```

Use `firefox` or `webkit` for the other engines. Test startup sets `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` for the driver; it never installs browsers implicitly.

## Native API, ownership, and diagnostics

`WebSession` exposes:

- `Page page()`, `BrowserContext browserContext()`, and native `Browser browser()` for active business operations.
- `double actionTimeoutMillis()` and `double assertionTimeoutMillis()` for explicit native timeout options.
- `Optional<Page> existingPage()`, `Optional<BrowserContext> existingContext()`, `Optional<Browser> existingBrowser()` for already acquired handles during partial initialization and cleanup.
- `Optional<Path> artifactDirectory()`, `Optional<Path> tracePath()`, `List<Path> videoPaths()`, `List<String> consoleMessages()`, and `List<String> pageErrors()` for evidence adapters. Diagnostic buffers retain the latest 256 entries, each bounded to 4096 characters.

All session methods and native operations belong on the creating worker thread. Native Page/Locator handles must never escape to another thread or be retained across cases. Framework access checks owner, cancellation, and remaining case budget. Escaped native handles retain Playwright's own API contract; the framework cannot intercept native method calls, cancellation, or timeouts on a previously saved native object. Reacquire the page/context before actions, or supply the current `actionTimeoutMillis()` / `assertionTimeoutMillis()` to native options. Playwright assertion defaults otherwise remain unchanged.

The session registers a Core `CaseLifecycle` before risky initialization and each acquired native resource immediately. Core/JUnit runs diagnostics before cleanup, resource callbacks in reverse creation order, and post-close diagnostics on the same owner thread using a shared independent cleanup budget. `existing*()` remains usable during these hooks; it never creates a session. Trace is finalized in `beforeCleanup`; video becomes available after context closure. Artifacts use `results.directory/web-artifacts/<execution-uuid>/`. The Web lifecycle applies `evidence.policy` before publication and automatically forwards screenshot, page URL, console log, page errors and Trace through Core `EvidenceSink`; the Allure adapter supplies the report destination. Each capture is best effort and independent, with capture errors retained as cleanup diagnostics. URL and cached text diagnostics are published before the native screenshot so a slow screenshot cannot consume their evidence slice. `none` prevents collection, `failure_only` publishes only on failure, and `always` also publishes successful evidence. Successful failure-only traces are discarded. Screenshot and snapshot switches also control Trace frames/DOM snapshots. `evidence.logs=false` disables text diagnostics and Trace because Trace may contain console data. Declare known injected credentials with `sensitive.environment`; their values are redacted from producer text before materialization. Known-sensitive scopes suppress unsafe media, and unknown-content evidence must be disabled when reliable redaction is unavailable. With `web.video=true`, every page and popup records its own WebM. Raw recording files use a temporary directory outside archived results. After context closure, policy-approved videos move to the case artifact directory and attach as `Web video 1`, `Web video 2`, etc.; successful failure-only recordings are deleted. `videoPaths()` lists published filenames after cleanup. `evidence.screenshots=false` also disables video recording; `none` disables both Trace and video. A forced process termination may leave temporary files outside results, so ephemeral CI workers should discard their temporary directory. Console and page-error events are observed at context level to include popup initial scripts, tagged with their page URL, and buffered and published on the case owner thread.

Playwright 1.61.0 offers no timeout parameter for browser/context/Playwright close or trace stop. These callbacks check the cleanup budget before and after the native call and report overruns. A native close that hangs cannot be forcibly interrupted while preserving owner-thread affinity; a CI process deadline is still necessary. No timer thread invokes native Playwright.

## Verification

`./gradlew :web:test` runs browser-independent JUnit entrypoint checks. `./gradlew :web:browserAcceptance` explicitly runs real browser tests tagged `web-browser`; selected environment failures fail the task, with no assumption skips or simulated driver. It covers the same core form smoke on every selected engine, native iframe and popup interaction, upload/download byte checks, condition waits, popup initial console/errors, owner-thread access, close ordering, readable Trace ZIP contents, two concurrent cases with separate cookies/local storage and evidence directories, and read-only storage-state loading across cases. Fixtures use native request fulfillment and in-page HTML, with no listening HTTP server or external site dependency.

On prepared Linux/Windows nodes run the acceptance task for each engine with `-De2e.web.browser=chromium`, `firefox`, or `webkit`, and with `-De2e.web.headed=true` on a graphical node. An existing non-default executable may be selected for these tests with `-De2e.acceptance.browserExecutable=/path/to/browser`; this is test-fixture configuration, not a framework config key.

To provision and execute all enabled engines on a supported node:

```sh
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium,firefox,webkit -PplaywrightWithDeps=true
./gradlew :web:browserMatrix
# Restrict the enabled matrix explicitly; each enabled engine must pass:
./gradlew :web:browserMatrix -PwebBrowsers=chromium,firefox
# One selected engine, or a separate engine task:
./gradlew :web:browserAcceptance -De2e.web.browser=webkit
./gradlew :web:browserAcceptanceFirefox
```

`browserAcceptanceChromium`, `browserAcceptanceFirefox` and `browserAcceptanceWebkit` run the identical suite in separate test processes. `browserMatrix` defaults to all three and rejects unknown/empty selections. Test tasks never install or skip an enabled browser. Do not pass a Chromium-only `e2e.acceptance.browserExecutable` to the full matrix. The [examples](../examples/README.md) additionally validate real Allure attachments, browser identity labels, evidence switches, and finalized WebM videos through the public JUnit launcher.

In the restricted implementation node, direct Java compilation and official JUnit execution use:

```sh
E2E_JAVA_TEST_ARGS='-De2e.verification.excludeTags=web-browser' \
  python3 /tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-7 core junit web
```

The exclusion is explicit and is **not** browser acceptance. All sources compile against the actual Playwright 1.61.0 jars. The selected real Chromium smoke cannot pass here: cached Chromium exits during native crashpad `setsockopt` with `Operation not permitted`. Browser interaction, isolation, trace/video artifacts, engine matrix, headed mode, and native close checks therefore require execution on an unrestricted browser node. No successful Gradle build or real browser acceptance is claimed from this sandbox.

API references: [Playwright Java introduction](https://playwright.dev/java/docs/intro), [threading contract](https://playwright.dev/java/docs/multithreading), [isolation](https://playwright.dev/java/docs/browser-contexts), [authentication state](https://playwright.dev/java/docs/auth), [BrowserContext close](https://playwright.dev/java/docs/api/class-browsercontext#browser-context-close).

For a known-sensitive scope, configure `sensitive.environment` with injected credential environment variable names, or set `evidence.sensitive=true`. The adapter never starts Trace/video or captures screenshots in that scope, even when their flags request them. URL/console/page-error buffers are redacted before materializing files under `web-artifacts`; text evidence remains useful. `none` still suppresses collection, and successful failure-only recordings in ordinary scopes are still deleted. Disable evidence for content whose sensitivity cannot be reliably identified. Native/user debug streams and user-authored files are outside this producer policy.

Web preflight records `playwright.version` from the loaded SDK jar's implementation metadata when present. A launched browser adds its actual `Browser.version()` as `browser.version` on the owner thread. The Core runtime-facts snapshot survives native cleanup; a browser that never launched contributes no browser version.
