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

Resolution uses Core's precedence: case overrides, JVM properties, environment variables, environment config, defaults. Resolve happens once before per-test initialization. A fresh scope, session registry, execution UUID and deadlines are created for every invocation. The extension does not implement automatic retries; attempt is currently one. It never silently reruns a business action.

## Identity and selection

Prefer an explicit, nonblank `@CaseId` on each test method. The fallback is the fully qualified Java method signature. Ordinary tests have an empty parameter key. For parameterized cases, supply a stable first argument and use `@ParameterizedTest(name = "{0}")`; the invocation display name is the parameter key. Choose unique, non-sensitive keys that do not include timestamps, temporary paths, run IDs or mutable object `toString()` output. The key, case ID and attempt are separate from the execution UUID.

Use standard JUnit `@Tag`, class/method selectors and parameterized invocation selectors. The framework does not replace discovery or filtering. No lifecycle runs for an unselected test. The extension validates the selected `run.target`; default is Web. Desktop selection without a Desktop provider fails with `EnvironmentException`, and installed Desktop providers must fail their preflight for unsupported environments. These conditions are failures, never assumption skips. Tagging a test `desktop` alone does not set its run target: configure `run.target=desktop` or `cross_platform` for the corresponding selection.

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
