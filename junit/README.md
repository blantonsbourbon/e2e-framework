# JUnit case entrypoint and adapter SPI

Use Java 17 and JUnit Jupiter 5.12.2. Add `dev.e2e:e2e-junit` and the desired adapter modules. There is no extension autodetection requirement: register `E2eExtension` explicitly.

```java
@ExtendWith(E2eExtension.class)
class CheckoutTest {
    @Test @CaseId("CHECKOUT-1")
    void submitsOrder(CaseContext context) throws Exception {
        context.step("submit order", () -> {
            // WebSession browser = context.session(WebSession.class);
        });
    }
}
```

`CaseContext` can be injected into the test, `@BeforeEach`, and `@AfterEach` methods; constructor and `@BeforeAll` injection are unsupported. `scope()` exposes the Core `CaseScope`; `config()` is the frozen per-invocation snapshot. `step(name, StepBody)` supports checked exceptions and nested steps. `evidence(EvidenceDescription)` forwards a materialized, policy-approved attachment. `cancel()` may be called from a cancellation signal; further session/actions reject work, while cleanup still runs.

For explicit overrides, register one extension instead of `@ExtendWith`:

```java
@RegisterExtension
static E2eExtension e2e = E2eExtension.builder()
    .overrides(Map.of("run.target", "web", "web.browser", "firefox"))
    .environmentConfig(CaseConfig.load(Path.of("test-environment.properties")))
    .build();
```

Resolution uses Core's precedence: case overrides, JVM properties, environment variables, environment config, defaults. Resolve happens once before per-test initialization. A fresh scope, session registry, execution UUID and deadlines are created for every invocation. The extension reads its one-based attempt from the request configuration parameter `e2e.attempt`, defaulting to one for ordinary IDE/Gradle runs. The public launcher below owns explicit whole-case retries. No driver action is automatically replayed.

## Identity and selection

Prefer an explicit, nonblank `@CaseId` on each test method. The fallback is the fully qualified Java method signature. Ordinary tests have an empty parameter key. For parameterized cases, supply a stable first argument and use `@ParameterizedTest(name = "{0}")`; the invocation display name is the parameter key. Choose unique, non-sensitive keys that do not include timestamps, temporary paths, run IDs or mutable object `toString()` output. The key, case ID and attempt are separate from the execution UUID.

Use standard JUnit `@Tag`, class/method selectors and parameterized invocation selectors. The framework does not replace discovery or filtering. No lifecycle runs for an unselected test. The extension validates the selected `run.target`; default is Web. Desktop selection without a Desktop provider fails with `EnvironmentException`, and installed Desktop providers must fail their preflight for unsupported environments. These conditions are failures, never assumption skips. Tagging a test `desktop` alone does not set its run target: configure `run.target=desktop` or `cross_platform` for the corresponding selection.

## Explicit execution and reruns

```java
var run = JUnitLauncher.builder()
    .selectors(DiscoverySelectors.selectClass(CheckoutTest.class))
    .filters(TagFilter.includeTags("smoke"))
    .retries(1)       // additional whole-case attempts; default zero
    .parallelism(2)   // actual fixed JUnit worker pool; default one
    .build().execute();
if (!run.successful()) throw new AssertionError("E2E run failed");
```

The selectors and filters are standard JUnit Platform objects. `selectMethod`, `selectUniqueId`, and `selectIteration(selectMethod(...), index)` work; iteration indexes are zero based. `configurationParameters(Map<String,String>)` supplies other request-local JUnit settings. Keep service auto-registration enabled for the official Allure integration.

The immutable `Result` exposes `attempts()`, `successful()` and `exitCode()`. Each `Attempt` exposes its number, actual selected count, invocation outcomes and container failures. Every `Invocation` retains its JUnit unique ID, display name, status and original failure. Failed invocation IDs alone select the next attempt, after the previous attempt's cleanup and result writing finish. The final outcome of each invocation decides the run exit code; earlier failures remain visible in the returned attempts and Allure. Disabled/aborted cases are not retried. Discovery/container failures remain failures. The extension's `CaseResult` still exposes the original failure and original cause in memory.

`retry.count` / `parallelism` system properties and environment variables supply launcher defaults; builder values take precedence. The launcher carries the effective policy and attempt in its own JUnit request, and snapshots that policy in each case. An extension cannot change a running launcher's worker count. Ordinary IDE/Gradle execution does not automatically add retries merely because a case config stores `retry.count`.

An empty discovered plan throws `IllegalStateException("Zero selected cases")`. Parameterized templates can discover zero leaves and still contain tests, so the launcher also verifies actual selected invocations after execution. Intentionally disabled cases and skipped/aborted templates count as selected, even if JUnit creates no leaf invocations for that template. A failed parameter source with no invocations remains a failing run.

Retries replay the **whole case**, including setup and business writes. Enable them only for work whose repetition is acceptable. Parameter sources must be deterministic across attempts, and parameter display keys must be unique and non-sensitive; invocation unique IDs are selection addresses, while the explicit case ID and key own long-term history.

From a consumer's runtime classpath, including its tests and Jupiter engine:

```sh
java -cp "$TEST_RUNTIME_CLASSPATH" dev.e2e.junit.JUnitLauncher \
  --class example.CheckoutTest --tag smoke --retries 1 --parallelism 2
```

`--method 'example.CheckoutTest#method'` selects a method. Repeated `--class`/`--method` options add selectors; repeated tags add normal JUnit include-tag filters. Unknown options, absent selections and failed runs exit nonzero. The CLI prints only a safe summary; each attempt's detailed diagnostic evidence remains in the report.

## Sensitive scopes

Set `E2E_SENSITIVE_ENVIRONMENT=LOGIN_PASSWORD,API_TOKEN` (or `-De2e.sensitive.environment=...`) to declare environment variable **names**, and inject their values through the process environment. Declare shared fixture privacy at process scope before launching JUnit. `sensitive.parameters` removes named parameters before serialization; `evidence.sensitive=true` explicitly suppresses unsafe media even without named values.

Known credential values are redacted from framework diagnostic text and a safe throwable graph is passed to JUnit/Gradle rendering. The original throwable remains available only in the public in-memory result; consumer listeners must handle it as sensitive. This does not intercept arbitrary user `System.out`, third-party debug logging, user-written files, or secrets transformed with an unknown encoding. Keep credentials out of case IDs, parameter keys and direct prints. Configure privacy before initialization; suppress unknown-content evidence when reliable redaction is unavailable.

## Core session SPI for Web and Desktop adapters

Adapters need only Core as a production dependency. Implement `dev.e2e.core.SessionProvider<T>`:

```java
public final class WebSessionProvider implements SessionProvider<WebSession> {
    public Class<WebSession> sessionType() { return WebSession.class; }
    public RunTarget target() { return RunTarget.WEB; }
    public void preflight(CaseScope scope) { /* selected environment validation only */ }
    public WebSession create(CaseScope scope) { return WebSession.open(scope); }
}
```

Register its class name in `META-INF/services/dev.e2e.core.SessionProvider`. Providers must have a public no-argument constructor; constructors and `sessionType()`/`target()` must not inspect dependencies, start drivers, or acquire resources. A provider targets `WEB` or `DESKTOP`; `CROSS_PLATFORM` is a case selection, not a provider target. `preflight(scope)` runs only when that provider's platform is selected. Do not create sessions in preflight. Driver/session creation remains lazy on the first `context.session(WebSession.class)` call. Two calls for the same class in one case return the same object. Factories and sessions are never shared across cases.

An explicit factory is also supported: `context.session(WebSession.class, WebSession::open)`. The Core signature is `SessionFactory<T>.create(CaseScope)`; the session must register all cleanup and diagnostics with that scope. The explicit factory is useful without SPI discovery; it is responsible for its own platform validation.

Register acquired resources immediately, including before any further initialization that can fail:

```java
scope.registerResource(new ResourceRegistration("browser", Ownership.FRAMEWORK_OWNED,
    budget -> nativeBrowser.close(/* use budget.requireRemaining("browser close") */)));
```

Callbacks run in reverse registration order. A registration is a cleanup action even when it describes a driver session attached to a user-owned application. Its callback must honor ownership: release the attached session without terminating the user's process. Do not register an application termination callback for an externally owned application.

For failure screenshots, trace finalization, and video, register a `dev.e2e.core.CaseLifecycle` **before risky initialization**. Retain acquired native handles on the lifecycle object so partial startup can still produce diagnostics:

```java
scope.registerLifecycle(new CaseLifecycle() {
    public void beforeCleanup(CaseScope scope, Throwable failure,
                              TimeoutBudget budget, EvidenceSink evidence) throws Exception {
        // failure == null on success; capture policy-approved evidence using existing handles.
    }
    public void afterCleanup(CaseScope scope, TimeoutBudget budget,
                             EvidenceSink evidence) throws Exception {
        // Attach finalized video/trace files here, while the report context is still active.
    }
});
```

The order is: config/scope creation → report initialization → selected-provider preflight → user initialization/body/teardown → lifecycle `beforeCleanup` → resource cleanup → lifecycle `afterCleanup` → lifecycle `release` → report completion. Hooks run in registration order. Per-test initialization failure also runs these hooks and closes any registered partial resources. User teardown should register native cleanup with the scope when evidence must precede native closure.

All hooks and native cleanup run on the owner thread. The cleanup deadline is independent of the case deadline and never resets. All pre-cleanup evidence hooks share one nested budget capped at half its current remainder, reserving time for resources. Resource callbacks and post-close evidence share the original remaining deadline. Callbacks must enforce this budget in native/process operations. Arbitrary blocking Java callbacks cannot be forcibly interrupted while preserving driver thread affinity. No callback starts once the budget has expired, and an overrun is reported as a cleanup failure. The scope is in cleanup mode during both hooks: new business actions and session creation are prohibited. Use existing native handles or `scope.find(type)` for diagnostics; do not call action methods that require an active business scope. Cancellation follows the same diagnostic path, and thread interruption is cleared for cleanup and restored afterward.

## Reporting SPI for the Allure adapter

Implement `dev.e2e.junit.CaseListener`, registered in `META-INF/services/dev.e2e.junit.CaseListener`, or pass a listener to `.listener(listener)`. It combines Core `StepListener` and `EvidenceSink` with `initialized(CaseContext)` and `completed(CaseResult)`. All methods have no-op defaults. Listener instances can serve concurrent cases: use thread-safe or thread-local per-case reporting state. Callbacks run on each case's owner thread.

`initialized` runs before provider/user initialization and `completed` runs after final attachments. A config-resolution failure still calls `completed`: the result contains identity, UUID, original failure and `INITIALIZATION` phase, with null config because no valid snapshot exists. The report adapter must work with the official JUnit adapter's existing case, preserving one result per JUnit invocation.

`CaseResult` exposes case ID, parameter key, one-based attempt, execution UUID, config, `CaseStatus`, first failure phase and the original failure. Assertion failures map to `FAILED`, other errors to `BROKEN`, and JUnit assumption aborts to `SKIPPED`. Additional evidence/cleanup failures are suppressed diagnostics and do not replace an existing failure. A cleanup-only error is a `ResourceCleanupException`, yields `BROKEN`, and is thrown from `AfterEachCallback` so the real JUnit task fails. No `TestWatcher` is used to change outcomes after they are finalized. Completion-sink failures also fail a previously successful JUnit invocation.

Evidence policy and sensitive-data filtering belong to the producing adapter before calling the sink. A null evidence step ID associates the attachment with the case; a supplied step ID associates it with that step. Steps use generated IDs and preserve nesting; report callback errors cannot replace an assertion raised by a step body.

## Verification

Canonical: `./gradlew :core:test :junit:test`. Launcher-based tests cover actual JUnit success/failure/aborted counts, lazy SPI discovery, unsupported Desktop selection, partial initialization, diagnostic ordering, cleanup-only errors, cancellation, stable parameter keys and selectors. In the restricted implementation node, `python3 /tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-3 core junit` compiles with Java release 17 and runs the cached official JUnit engine. This fallback is not a claim of a successful Gradle build or real Windows acceptance.

`CaseLifecycle.release(scope)` runs in reverse registration order after every budgeted evidence/resource callback and before report completion. It is guaranteed even when initialization failed or the cleanup budget expired. Use it only to release nonblocking coordination handles such as a desktop mutex; native cleanup/evidence belong in the budgeted callbacks. Release failures are cleanup failures. The Desktop provider registers this hook immediately after acquiring its per-user file lock, before native preflight can fail.


The entire case deadline starts before report initialization and selected-provider preflight, and includes user initialization/body/teardown. A daemon signal cancels the scope and interrupts only its owner thread when time expires. It never calls a driver or native Playwright API. A body that catches the interrupt and returns still fails the final active/deadline check, even if it performs no further actions. Existing primary exceptions retain their status and cause. Before independent cleanup starts, the signal is synchronously stopped, the incoming interrupt flag is cleared, and that flag is restored after result completion. An interrupt already consumed by user code is not reinstated. JUnit Platform 1.12.2 subsequently clears the worker flag after execution-finished notification to protect later cases.

A Java interrupt is cooperative: uninterruptible user/native work cannot be forcibly ended while preserving same-thread driver ownership. In particular Playwright close and trace-stop expose no timeout parameter. Set an outer worker/CI process deadline for this case; forcibly terminated workers may lack final artifacts and must be treated as infrastructure failures. This limitation does not turn explicitly selected unsupported platforms into skips.

`CaseResult.privacy()` retains the independently resolved privacy snapshot even if full configuration resolution failed and `config()` is null. Its immutable `runtimeFacts()` snapshot retains adapter observations after cleanup, without calling drivers from result listeners. Original failures and causes remain available in memory; listeners must apply the retained privacy before persistence.
