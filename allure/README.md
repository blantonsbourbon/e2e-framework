# Allure reporting

Add `dev.e2e:e2e-allure:0.1.0-SNAPSHOT` beside the chosen driver adapter and register `E2eExtension` as described in `junit/README.md`. The module includes Allure Java **2.34.0**, its official JUnit 5/platform listener, and runtime API. JUnit listener auto-registration must remain enabled. No AspectJ agent or JUnit extension autodetection is required for framework steps and evidence.

```java
@ExtendWith(E2eExtension.class)
class CheckoutTest {
    @Test @CaseId("CHECKOUT-1") @Tag("web")
    void checkout(CaseContext context) throws Exception {
        Allure.parameter("customer", "customer-a");
        context.step("submit order", () -> {
            Allure.step("confirm receipt");
        });
    }
}
```

Use `io.qameta.allure.Allure` for runtime parameters, tags (`Allure.label("tag", "smoke")`) and nested steps. `CaseContext.step` and driver-produced Core steps join that same official result. Every real JUnit invocation has one result; the framework never schedules a second synthetic test. The CaseListener is discovered through ServiceLoader and supports concurrent invocations.

The JUnit launcher session bootstrap installs one shared official `AllureLifecycle` with a routing results writer **before** the official execution listener is constructed. Keep launcher session listener auto-registration enabled. Do not register a second official Allure execution listener or replace the lifecycle yourself. Arbitrary custom launchers that disable these services must restore the same service registration; ordinary Gradle, IDE and `LauncherFactory` execution needs no manual wiring.

Results go to `<results.directory>/<run UUID>/<shard>/`. `results.directory` is Core configuration, so explicit extension overrides, `-De2e.results.directory=...`, and `E2E_RESULTS_DIRECTORY` follow the usual precedence. A config-resolution failure uses the JVM property/environment/default output directory because no valid case snapshot exists. The official writer writes directly to these paths; it does not also emit root `allure-results` copies.

Optional JVM properties configure execution provenance:

| Property | Default | Meaning |
| --- | --- | --- |
| `e2e.allure.run.id` | Random UUID per JVM | Set one UUID before launcher creation to correlate shards across nodes. |
| `e2e.allure.shard` | Random UUID per JVM | Unique shard name; only letters, digits, dot, underscore and hyphen are accepted. |
| `e2e.allure.node` | `HOSTNAME`, then `unknown` | Node label on each case. |
| `e2e.allure.source` | `junit` | Execution source label, for example a CI job URL. |

Use a distinct shard name for every worker/process writing to shared storage. Result and attachment names use official/random UUIDs. Containers spanning configured output directories are split by child reference; fixture attachments are copied where referenced. Case labels retain run, execution, node, source, shard, target, browser, OS, case ID, parameter key and attempt. No mixed-node facts are written to report-wide `environment.properties`.

History identity hashes stable case ID, parameter key, selected target, normalized actual OS (`linux`, `windows` or `macos`), and browser when the target includes Web. Run UUID, temporary directories, node, source and attempt do not enter history identity; each attempt retains a different execution UUID. Use stable non-sensitive parameter display names as documented by the JUnit module. The public `JUnitLauncher` owns explicit whole-case retries, disabled by default; earlier attempts remain visible in the report. Never enable retries for work that cannot safely be repeated.

Assertions are `failed`; environment, driver, protocol, initialization and cleanup-only failures are `broken`; assumptions are `skipped`. The writer applies the final framework classification after the official listener finishes. Suppressed evidence/cleanup errors become a diagnostic text attachment while the original failure remains primary. Later completion-sink failures remain failures in the official result.

Materialized evidence uses `CaseContext.evidence(EvidenceDescription)`. A null step ID explicitly attaches to the case; an existing generated step ID attaches to that step even after it has finished. Driver `CaseLifecycle.afterCleanup` hooks can attach finalized video or trace while the case remains open. Evidence collection policy belongs to the producing driver adapter.

Configure `sensitive.parameters` (a Java `List<String>` override, or one name through scalar properties) to exclude known parameter names, case-insensitively. Matching parameters are removed recursively **before JSON serialization**, including runtime and fixture parameters; Allure parameters marked HIDDEN or MASKED are also removed from raw data.

Declare secret environment variable **names** with `-De2e.sensitive.environment=TOKEN,PASSWORD` or `E2E_SENSITIVE_ENVIRONMENT=TOKEN,PASSWORD`; inject their values through the environment. Core's immutable `Privacy` snapshot reads those values without storing credentials in configuration. All free model text and permitted UTF-8 attachments are scrubbed before the official writer; producers scrub diagnostics before materializing source files. Shared `beforeAll` fixtures must use process-level privacy declarations because case overrides are unavailable then. Original `CaseResult` failures remain in memory; the JUnit throwable graph renders configured secrets redacted.

Set `evidence.sensitive=true` to suppress screenshot, trace, video and other unsafe media. Disable evidence with unknown content when it cannot be reliably scrubbed. Arbitrary consumer or native `System.out` output is not intercepted: never print credentials or put them in case IDs, parameter keys or display names.

Generate HTML with the pinned Allure CLI **2.34.1**:

```sh
./gradlew :allure:test
./gradlew :allure:allureReport -PallureResults=examples/build/allure-results
```

`allureResults` is relative to the repository root (absolute paths also work); the default is `build/allure-results`. The task first runs `:allure:mergeAllureResults`, which discovers the closed shard directories beneath that root and publishes validated records to `allure/build/merged-allure-results`. It then resolves/extracts the official pinned distribution and runs its Java entrypoint against that single merged directory. It needs no installed CLI, shell bridge or Gradle Allure plugin. HTML is written to `allure/build/allure-report/index.html`. Execute report generation as a separate CI step after tests so it still runs after test failure, and preserve the test exit code. Archive raw results and attachments as well as HTML. Open the report through an HTTP file server or Allure's open command when browser local-file restrictions apply.

`AllureIntegrationTest` launches real Jupiter fixtures, parses genuine result JSON and attachment/container references, checks status/identity/shard/concurrency behavior, and invokes the pinned CLI to verify `index.html` and `widgets/summary.json`. The restricted implementation node cannot start Gradle's network file-lock service. Its offline fallback uses the actual cached jars and pinned CLI; it is not a successful Gradle-build claim:

```sh
JAVA_HOME=/tmp/e2e-implementation/jdk21 \
PATH=/tmp/e2e-implementation/jdk21/bin:$PATH \
E2E_JAVA_TEST_ARGS='-De2e.allure.cli.home=/tmp/e2e-implementation/allure-cli/allure-2.34.1' \
python3 /tmp/e2e-implementation/verify-java.py /tmp/e2e-ticket-5 core junit allure
```

The copied JDK restores its genuine packaged config files; no custom security policy is required. HTML acceptance artifacts from that fallback are in `build/allure-integration-report`.

## Merging closed shards

The public Java merger accepts the complete set of shard directories, each containing its own standard Allure result/container JSON and referenced attachments:

```java
var summary = dev.e2e.allure.ResultShardMerger.merge(
    List.of(Path.of("downloaded/linux/run/shard"), Path.of("downloaded/windows/run/shard")),
    Path.of("reports/merged-results"));
System.out.println(summary.resultCount());
```

The output directory must not exist and must not overlap any input shard. Inputs must be closed before merging and remain unchanged during the operation. The returned `MergeResult` exposes the absolute output directory and unique result, container and attachment counts. Its CLI uses the consumer's normal runtime dependency classpath:

```sh
java -cp "$RUNTIME_CLASSPATH" dev.e2e.allure.ResultShardMerger reports/merged-results downloaded/linux/run/shard downloaded/windows/run/shard
```

Validation completes in staging before publication. Invalid JSON/UUIDs, conflicting UUID content or record types, unresolved/cyclic container children, missing/non-regular attachments, unsafe relative paths, and symbolic links fail with `IOException` (nonzero CLI exit). Nested case/fixture/step attachment references are validated. All symbolic links are rejected, including links within the shard. Input records and labels are preserved as lossless JSON trees, including unknown fields; node/source labels and links are retained. An identical UUID/content reimport counts once; different UUIDs with the same history remain separate attempts. Same attachment name and SHA-256 bytes deduplicate; different bytes fail before output appears. Sources and an existing output directory remain untouched on rejection.

Only result/container records and referenced attachments are copied. Per-shard `environment.properties`, `executor.json`, `categories.json`, history directories and unreferenced files are ignored. The aggregation owner may add report-wide metadata and one history directory to the merged output after the merge and before invoking Allure CLI. The Gradle report task uses no per-shard metadata/history. Archive original shards separately when retaining all raw producer files is required.

`ResultShardMergerTest` exercises the public API and a child Java CLI against genuine Allure serialization. Its pinned HTML acceptance retains four raw attempts as three logical cases, including a recovered retry, separate browser/platform histories, both node labels and readable nested fixture attachments. The offline acceptance artifact is `build/allure-merged-report/index.html`; it proves HTML generation and reference integrity, without a browser-rendering claim.

Per-case `runtime.*` labels include the observed OS name/version/architecture, loaded Playwright SDK version, measured browser version, and verified Desktop binary version/target/OS and envelope protocol version when available. These labels use the same privacy filtering as other model text and do not change stable history identity. Unstarted or failed native initialization never supplies a guessed browser/Desktop version; verified observations collected before a later failure remain available. Initialization failures use `CaseResult.privacy()` even when there is no resolved configuration.
