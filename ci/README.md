# CI integration (ticket #14, acceptance A14–A17)

`ci/e2e-ci.sh` is the reference pipeline. It runs the Gradle suite, leaves
the raw per-shard Allure result directories untouched for archival, merges
them, generates the HTML report, and exits with the **test** exit code —
report generation can never turn a failing suite green.

```bash
bash ci/e2e-ci.sh                      # ./gradlew build + merge + report
E2E_TEST_TASKS="test" bash ci/e2e-ci.sh
E2E_RESULTS_DIR=build/web-slice/allure-results bash ci/e2e-ci.sh
```

`ci/github-actions.yml` shows the same flow as a GitHub Actions workflow:
artifacts are uploaded with `if: always()` so raw results and the report
survive test failures.

## Reruns (A15)

Whole-case reruns are opt-in via `execution.max-reruns` and executed by the
single execution layer `dev.e2e.junit.E2eExecution` — never implicitly, and
never by retrying individual actions:

```java
E2eExecution.Run run = E2eExecution.run(request);
// run.results() contains EVERY attempt; CaseResult.attempt() is the
// 1-based rerun ordinal, caseId/paramKey/uniqueId stay stable.
```

In Allure, attempts of one logical case share `case.id`, `case.param` and
`historyId` (Allure groups them as retries) and are distinguished by the
`case.attempt` parameter/label. For Gradle-driven runs, wrap test execution
in a `JavaExec`/custom task that calls `E2eExecution.run(...)`, or set
`execution.max-reruns` only where `E2eExecution` is the entry point.

`E2eExecution` also fails loudly when a selection contains **zero tests**
(A17) unless `execution.allow-empty=true` is set explicitly.

## Secrets (A16)

- Credentials are environment-injected; `dev.e2e.core.secret.Secrets`
  auto-collects env vars with credential-bearing names
  (`*PASSWORD*`, `*SECRET*`, `*TOKEN*`, `*_API_KEY`, …) and also accepts
  explicit `Secrets.register(value)`.
- Everything serialized is masked **before** it reaches disk: step
  parameters (sensitive names collapse to `***`), step/case text,
  status-details messages and traces, diagnostic attachments, and text
  evidence payloads — enforced again at the `AllureResultsWriter` boundary
  (`SecretMaskingResultsWriter`) so even adapter-written fields are covered.
- `Evidence.sensitive()` content is never attached; binary artifacts that
  cannot be reliably masked must use it.
- `attachments.sensitive-screenshots=false` suppresses screenshots and UIA
  snapshots entirely (they may show credentials that cannot be redacted).

## Report merge (A14)

Each execution shard writes to `<results.allure-directory>/<run-uuid>/`.
Merge them before `allure generate`:

```bash
./gradlew :allure:mergeResults \
    -Pallure.merge.out=build/allure-results-merged \
    -Pallure.merge.inputs=build/allure-results/<uuid1>,build/allure-results/<uuid2>
allure generate build/allure-results-merged -o build/allure-report
```

or programmatically: `AllureMerger.merge(outDir, List.of(shardDirs...))` /
`java -cp ... dev.e2e.allure.AllureMerger <out> <dir>...`.

The merger validates attachment references, namespaces attachment payloads
per shard (no filename collisions), refuses duplicate result UUIDs (no
overwrite/double-count), and preserves `e2e.node`/`e2e.shard` labels so
per-node source attribution survives the merge. Node identity comes from
`e2e.node.name` / `E2E_NODE_NAME` / `CI_NODE_NAME` / hostname.
