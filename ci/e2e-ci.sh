#!/usr/bin/env bash
# E2E CI pipeline (acceptance A17):
#   1. run the test suite — a test failure MUST produce a non-zero exit;
#   2. keep the raw Allure shard directories untouched so they can be archived;
#   3. merge shards and generate the HTML report AFTER tests, in a way that
#      can never flip the test exit status.
#
# Environment overrides:
#   E2E_TEST_TASKS   Gradle tasks to run            (default: build)
#   E2E_RESULTS_DIR  directory containing shard dirs (default: build/allure-results)
#   E2E_MERGED_DIR   merged results output          (default: build/allure-results-merged)
#   E2E_REPORT_DIR   HTML report output             (default: build/allure-report)
set -uo pipefail

cd "$(dirname "$0")/.."

RESULTS_DIR="${E2E_RESULTS_DIR:-build/allure-results}"
MERGED_DIR="${E2E_MERGED_DIR:-build/allure-results-merged}"
REPORT_DIR="${E2E_REPORT_DIR:-build/allure-report}"
TEST_TASKS="${E2E_TEST_TASKS:-build}"

echo "== e2e-ci: running './gradlew $TEST_TASKS'"
TEST_EXIT=0
# shellcheck disable=SC2086
./gradlew $TEST_TASKS "$@" || TEST_EXIT=$?

echo "== e2e-ci: raw Allure shards under $RESULTS_DIR are left untouched for archival"

MERGE_EXIT=0
SHARD_DIRS=""
if [ -d "$RESULTS_DIR" ]; then
    SHARD_DIRS=$(find "$RESULTS_DIR" -mindepth 1 -maxdepth 1 -type d | sort | paste -sd, -)
fi
if [ -n "$SHARD_DIRS" ]; then
    echo "== e2e-ci: merging shards -> $MERGED_DIR"
    ./gradlew :allure:mergeResults \
        -Pallure.merge.out="$MERGED_DIR" \
        -Pallure.merge.inputs="$SHARD_DIRS" || MERGE_EXIT=$?
else
    echo "== e2e-ci: no shard directories under $RESULTS_DIR — skipping merge"
fi

# Report generation runs only for diagnostics; its exit status is reported
# but NEVER replaces the test result (spec: 生成报告不能把测试任务的失败
# 退出状态改为成功).
REPORT_EXIT=0
if [ "$MERGE_EXIT" -eq 0 ] && [ -d "$MERGED_DIR" ]; then
    echo "== e2e-ci: generating HTML report -> $REPORT_DIR"
    ALLURE_BIN="$(find allure/build/allure-cli -type f -name allure -path '*/bin/*' 2>/dev/null | head -n1)"
    if [ -z "$ALLURE_BIN" ]; then
        ./gradlew :allure:prepareAllureCli >/dev/null 2>&1 || true
        ALLURE_BIN="$(find allure/build/allure-cli -type f -name allure -path '*/bin/*' 2>/dev/null | head -n1)"
    fi
    if [ -n "$ALLURE_BIN" ]; then
        # An inherited JAVA_HOME may point at a JDK with unusable security
        # policy files; let the CLI script resolve `java` from PATH instead.
        JAVA_HOME= "$ALLURE_BIN" generate "$MERGED_DIR" -o "$REPORT_DIR" --clean \
            || REPORT_EXIT=$?
    else
        echo "== e2e-ci: Allure CLI not found — skipping HTML generation"
        REPORT_EXIT=3
    fi
else
    echo "== e2e-ci: no merged results — skipping HTML generation"
    REPORT_EXIT=3
fi

echo "== e2e-ci: test_exit=$TEST_EXIT merge_exit=$MERGE_EXIT report_exit=$REPORT_EXIT"
exit "$TEST_EXIT"
