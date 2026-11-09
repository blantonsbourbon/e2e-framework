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

`DesktopCommandResult` contains the matching command name, a defensively copied Jackson `JsonNode` for successful `data`, and `DesktopProcessOutput`. This foundation validates the envelope and object result; command-specific schema validation belongs to the typed desktop layer. Envelope keys are `version`, `ok`, `command`, and exactly one of `data` or `error`, matching the [v1.2.0 upstream contract](https://github.com/vercel-labs/agent-desktop/blob/v1.2.0/docs/json-output.md). Unknown optional fields are accepted. Missing required fields, duplicate keys, trailing JSON, incompatible versions, mismatched commands, truncated stdout, and `ok=true` with a nonzero exit are rejected as `DriverProtocolException`. A successful envelope does not prove application-level persistence.

`DesktopCommandException` implements Core's `FrameworkFailure` through `E2eException` with category `DRIVER_OPERATION`. Its `error()` exposes native code, message, delivery, retry, suggestion, recovery, and details. `output()` retains bounded stdout/stderr and exit status. An `ok=false` result fails even with exit code zero. No operation is retried here. Downstream retry decisions must inspect delivery and native recovery metadata; process timeout/interruption/cancellation establish no safe-delivery evidence.

Missing or unstartable executables raise `EnvironmentException` (`BINARY_START_FAILED`). Other diagnostic codes include `EMPTY_STDOUT`, `MALFORMED_JSON`, `INVALID_ENVELOPE`, `UNSUPPORTED_PROTOCOL`, `UNSUPPORTED_BINARY`, `COMMAND_MISMATCH`, `INCONSISTENT_EXIT`, `STDOUT_LIMIT`, `STREAM_FAILURE`, `CALL_TIMEOUT`, `CALL_INTERRUPTED`, and `CALL_CANCELLED`. Failures retain command and available bounded stream diagnostics. These strings describe adapter faults; native errors preserve their original native code.

The two streams drain concurrently. Captured bytes remain bounded while excess bytes are consumed and discarded; output reports original byte counts and independent truncation flags. Oversized stderr remains available as truncated diagnostic output and does not turn a valid success into failure. Oversized stdout always fails. Timeout, interruption, or cancellation forcibly terminates the CLI and observed descendants, reaps the parent, closes streams, and shuts down reader tasks. Process cleanup has a separate allowance of up to 750 ms, followed by up to one second for reader shutdown. Caller interruption is restored after cleanup. Successful calls do not terminate descendants, since native `launch` can create an application owned by the later session layer. Java process handles cannot guarantee containment of descendants that detach before they can be observed; an OS job/container is needed for that stronger guarantee.

Contract tests run real Java fake CLI processes on Linux. They exercise protocol faults, both versions, exit status, literal arguments (including shell metacharacters), state/working directories, separately bounded output, chatty stderr, timeout with a child process, cancellation, interruption, and missing binaries. These are not Windows desktop acceptance. Real Windows 11 x64 interactive validation remains a later ticket.

Run `./gradlew :desktop:test` on a node with normal Gradle process/socket access. In this restricted implementation environment, `/tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-8 core desktop` compiles Java 17 sources and runs cached official JUnit artifacts; this is an offline fallback, not a Gradle build claim.
