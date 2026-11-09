# CI entrypoints

The active [backend workflow](../.github/workflows/backend.yml) runs Linux Chromium/Firefox/WebKit, Windows Web, publication consumers, and validated multi-node reporting. Native Windows Desktop/cross-end acceptance is an explicit opt-in on an interactive node.

The shell entrypoint retained from the parallel implementation now uses the consolidated framework's pinned Gradle/Allure tasks:

```bash
./gradlew :web:installBrowsers -PplaywrightBrowsers=chromium -PplaywrightWithDeps=true
bash ci/e2e-ci.sh
E2E_TEST_TASKS="test :web:browserAcceptance" bash ci/e2e-ci.sh
E2E_RESULTS_DIR=build/custom-results bash ci/e2e-ci.sh
```

`E2E_TEST_TASKS` is a whitespace-separated list of Gradle tasks; further arguments are passed as literal arguments to the test invocation. `E2E_RESULTS_DIR` may be absolute or relative to the checkout. It is passed as `e2e.results.directory` so all selected modules write to one root.

After tests, the script always invokes `:allure:allureReport`. Raw shards remain unchanged; validated merged results are written to `allure/build/merged-allure-results`, and HTML to `allure/build/allure-report`. A failing test retains its original exit code even if report generation also fails. A report failure after passing tests also fails the script.

[The example workflow](github-actions.yml) demonstrates this shell entrypoint. The active backend workflow provides the full browser matrix, always-on archives, bounded dependency provisioning, and selection of each node's latest available artifact after selective CI reruns.

Use [JUnitLauncher](../junit/README.md) for explicit whole-case retries and zero-selection errors, [Core privacy configuration](../core/README.md) for declared environment secrets, and [Allure reporting](../allure/README.md) for raw-file filtering and shard merging. Previous alternative API/configuration names are superseded by these public APIs.
