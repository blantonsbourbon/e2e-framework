# Native desktop process API

The process layer pins the native **agent-desktop 1.2.0** release and independently accepts only JSON envelope **2.6**. These constants are `DesktopCli.BINARY_VERSION` and `DesktopCli.PROTOCOL_VERSION`. Install the native executable from the [official v1.2.0 release](https://github.com/vercel-labs/agent-desktop/releases/tag/v1.2.0); Windows consumers use the native Windows x64 archive. The adapter invokes the executable directly with `ProcessBuilder` argument lists. No shell, npm launcher, JNI, JNA, or bridge service is required.

```java
DesktopCli cli = new DesktopCli(new DesktopProcessConfig(
    Path.of("C:/tools/agent-desktop.exe"),
    Path.of("C:/work"),
    Path.of("C:/work/run-123/desktop-state"),
    Duration.ofSeconds(10)));
DesktopBinaryVersion identity = cli.verifyVersion();
DesktopCommandResult result = cli.execute("snapshot", List.of("--app", "Fixture"));
JsonNode data = result.data();
```

`DesktopProcessConfig(Path, workingDirectory, stateDirectory, timeout)` uses 4 MiB stdout and 64 KiB stderr limits. A bare executable name searches PATH; explicit relative executable paths resolve against the caller's directory. Working and state directories become absolute paths. The working directory must exist. The native binary creates its private state directory under `AGENT_DESKTOP_HOME`; provide a dedicated state directory per execution. Inherited `AGENT_DESKTOP_SESSION` and `AGENT_DESKTOP_AGENT_ID` are removed so the adapter owns namespace selection; an explicit native `--session` or `--agent-id` argument can select one. The record constructor accepts an immutable executable prefix list and explicit byte limits for Java CLI contract doubles. Production uses the Path constructor.

`verifyVersion()` runs the native `version` command and validates `data.version`, `data.target`, and `data.os`. `execute(command, arguments)` validates the binary lazily if necessary. The overload taking `Duration` applies the smaller of that cap and the configured timeout to the entire call, including lazy version validation, process exit, and stream draining. The overload taking `Duration, BooleanSupplier cancelled` polls a signal such as `scope::cancelled` throughout execution. Cleanup calls can use the overload without the case cancellation signal. Every call uses fresh process resources; concurrent calls should be coordinated by the session layer.

`DesktopCommandResult` contains the matching command name, a defensively copied Jackson `JsonNode` for successful `data`, and `DesktopProcessOutput`. This foundation validates the envelope and object results (and the native array result for `list-windows`); command-specific schema validation belongs to the typed desktop layer. Envelope keys are `version`, `ok`, `command`, and exactly one of `data` or `error`, matching the [v1.2.0 upstream contract](https://github.com/vercel-labs/agent-desktop/blob/v1.2.0/docs/json-output.md). Unknown optional fields are accepted. Missing required fields, duplicate keys, trailing JSON, incompatible versions, mismatched commands, truncated stdout, and `ok=true` with a nonzero exit are rejected as `DriverProtocolException`. A successful envelope does not prove application-level persistence.

`DesktopCommandException` implements Core's `FrameworkFailure` through `E2eException` with category `DRIVER_OPERATION`. Its `error()` exposes native code, message, delivery, retry, suggestion, recovery, and details. `output()` retains bounded stdout/stderr and exit status. An `ok=false` result fails even with exit code zero. No operation is retried here. Downstream retry decisions must inspect delivery and native recovery metadata; process timeout/interruption/cancellation establish no safe-delivery evidence.

Missing or unstartable executables raise `EnvironmentException` (`BINARY_START_FAILED`). Other diagnostic codes include `EMPTY_STDOUT`, `MALFORMED_JSON`, `INVALID_ENVELOPE`, `UNSUPPORTED_PROTOCOL`, `UNSUPPORTED_BINARY`, `COMMAND_MISMATCH`, `INCONSISTENT_EXIT`, `STDOUT_LIMIT`, `STREAM_FAILURE`, `CALL_TIMEOUT`, `CALL_INTERRUPTED`, and `CALL_CANCELLED`. Failures retain command and available bounded stream diagnostics. These strings describe adapter faults; native errors preserve their original native code.

The two streams drain concurrently. Captured bytes remain bounded while excess bytes are consumed and discarded; output reports original byte counts and independent truncation flags. Oversized stderr remains available as truncated diagnostic output and does not turn a valid success into failure. Oversized stdout always fails. Timeout, interruption, or cancellation forcibly terminates the CLI and observed descendants, reaps the parent, closes streams, and shuts down reader tasks. Process cleanup has a separate allowance of up to 750 ms, followed by up to one second for reader shutdown. Caller interruption is restored after cleanup. Successful calls do not terminate descendants, since native `launch` can create an application owned by the later session layer. Java process handles cannot guarantee containment of descendants that detach before they can be observed; an OS job/container is needed for that stronger guarantee.

Contract tests run real Java fake CLI processes on Linux. They exercise protocol faults, both versions, exit status, literal arguments (including shell metacharacters), state/working directories, separately bounded output, chatty stderr, timeout with a child process, cancellation, interruption, and missing binaries. These are not Windows desktop acceptance. Real Windows 11 x64 interactive validation remains a later ticket.

Run `./gradlew :desktop:test` on a node with normal Gradle process/socket access. In this restricted implementation environment, `/tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-8 core desktop` compiles Java 17 sources and runs cached official JUnit artifacts; this is an offline fallback, not a Gradle build claim.


## Typed application, window, and locator API

The injected construction seam is `new DesktopSession(CaseScope, DesktopCli)`. It has no JUnit production dependency. The lifecycle/provider layer builds on this seam to add selected-platform preflight, desktop locking and resource cleanup; the injected constructor itself does not acquire a desktop lock or terminate application processes.

```java
DesktopSession desktop = new DesktopSession(scope, cli);
DesktopApplication app = desktop.launch(Path.of("C:/fixtures/Fixture.exe"), List.of("--fixture"));
// Or: DesktopApplication app = desktop.attach(knownRunningPid);
DesktopWindow window = app.window("Document"); // exact title, bounded inventory polling
// Or use app.windowById(id) for a native exact window ID.
DesktopLocator order = window.locator(
    DesktopQuery.controlType(DesktopControlType.EDIT).automationId("order-id").name("Order"));
order.setValue("order-123"); // one delivery attempt, then fresh observations verify value
window.locator(DesktopQuery.role("button").name("Submit")).click();
window.locator(DesktopQuery.byAutomationId("result")).expectText("Complete");
```

`launch(Path, List<String>)` invokes real native `launch <path> --no-attach --arg=... --timeout ...`. It records `Ownership.FRAMEWORK_OWNED` only for that fresh-launch mode. A launch response proves process startup and may omit `window`; subsequent window selection polls `list-windows --app ... --timeout-ms ...` without activating the foreground. `attach(long pid)` inventories `list-apps`, requires one matching PID plus its native `process_instance`, and records `Ownership.USER_PROVIDED`. Neither mode chooses an application by a potentially ambiguous name alone. `DesktopApplication` exposes immutable `name()`, `pid()`, `processInstance()` and `ownership()` metadata for lifecycle integration. Cleanup must use the exact owned process identity rather than `close-app <name>` when names can identify multiple processes.

Window selection filters app name, PID and process generation before comparing exact title or ID. Multiple matches fail immediately with Core `LocatorAmbiguityException`; no first-match selector is exposed. Every locator use obtains a fresh, unshaped `snapshot --app NAME --window-id ID --timeout-ms MS`. The response must identify the same window, PID, process generation and application. Identity changes raise `DesktopStaleReferenceException`. Missing identity fields fail closed. Observations must contain a valid snapshot ID, boolean completeness, a well-formed tree and refs qualified by that snapshot ID.

`DesktopQuery.role(...)`, `controlType(...)` and `byAutomationId(...)` create immutable conditions. Fluent `name(...)`, `automationId(...)`, and `nativeId(kind, value)` add conditions. `automationId` matches `native_id.value`; `nativeId` also checks its explicit kind (`automation_id` is the native Windows kind). If a node exposes no native identifier, a query containing both role and name can fall back to those fields; an exposed, conflicting identifier does not match. `parentLocator.locator(childQuery)` adds a descendant condition, and every level is resolved again on each use. A snapshot ref cannot be used as a query condition. The API stores conditions, never saved refs or element handles.

`value()` reads a fresh snapshot value. `text()` follows native display-text semantics: value first for editable/value-bearing roles, accessible name first for other roles, then the other field. Static labels do not need action refs. `state(DesktopState)` uses native `is REF --property ...` after fresh resolution and returns `DesktopStateValue.TRUE`, `FALSE`, or `UNKNOWN`; native `applicable: false` stays unknown. `expectValue`, `expectText`, and `expectState` poll fresh observations, with overloads accepting a `Duration`. Polling is capped by assertion and case budgets; failures are Core `AssertionFailure` with expected value, last observed value, property, locator, window ID and timeout reason. An interrupted or cancelled case stops further work.

`setValue(String)` uses native `set-value REF VALUE --timeout-ms MS`, validates the action report, and polls the actual value within the original action budget. `click()` dispatches native `click REF --timeout-ms MS` once and checks a fresh observation of the source window; callers must explicitly assert the resulting business state as in the example. This simple click form expects its source window to remain observable. A native command acknowledgement or `delivered_verified` element state alone does not prove application-level persistence.

No write is automatically retried, including a write refused as safe before delivery. Semantic state reads permit at most one re-resolution within the original budget, only for explicit `not_delivered` + `safe` evidence with `recovery.strategy = refresh_snapshot_then_retry_original`, `retryable: true` and `requires_fresh_snapshot: true`. The retry re-runs the original query on a fresh snapshot. Ambiguity (including a refusal nested in a native timeout), explicit `details.retryable: false` at either level, missing recovery hints, unknown delivery and unsafe delivery never authorize a retry. No recovery command string is executed.

`DesktopStaleReferenceException` wraps native `STALE_REF` and `SNAPSHOT_NOT_FOUND`. `DesktopObservationIncompleteException` distinguishes partial trees, truncated subtrees, advertised children omitted from the returned tree, incomplete application inventories and native incomplete-identity reads. A snapshot with `identity_unproven: true` is an ambiguity failure. The original native exception remains the cause when available, preserving delivery and recovery metadata. Partial observations never establish absence or uniqueness.

The public model tests use actual Java CLI subprocesses with native v1.2.0 command syntax and v2.6 payload shapes. They cover fresh refs, missing windows after launch, app/window/process isolation, twin controls/windows, stale and expired refs, partial observations, malformed command data, retry refusals, semantic unknown states, postcondition contradictions, labels and polling diagnostics. They do not certify real Windows interaction. Canonical verification remains `./gradlew :core:test :junit:test :desktop:test`; the restricted-node fallback is `python3 /tmp/e2e-implementation/verify-java.py <checkout> core junit desktop`.
