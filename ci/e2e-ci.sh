#!/usr/bin/env bash
# Preserve test failure while generating diagnostics with the pinned framework tasks.
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

RESULTS_DIR="${E2E_RESULTS_DIR:-$PWD/build/allure-results}"
if [[ "$RESULTS_DIR" != /* ]]; then RESULTS_DIR="$PWD/$RESULTS_DIR"; fi
read -r -a TEST_TASKS <<< "${E2E_TEST_TASKS:-build}"
if (( ${#TEST_TASKS[@]} == 0 )); then
    echo "E2E_TEST_TASKS must select at least one Gradle task" >&2
    exit 2
fi

TEST_EXIT=0
./gradlew --no-daemon "${TEST_TASKS[@]}" "-De2e.results.directory=$RESULTS_DIR" "$@" || TEST_EXIT=$?

# Raw shards remain untouched. This task validates the merge and runs pinned Allure.
REPORT_EXIT=0
./gradlew --no-daemon :allure:allureReport "-PallureResults=$RESULTS_DIR" || REPORT_EXIT=$?
echo "e2e-ci: test_exit=$TEST_EXIT report_exit=$REPORT_EXIT"

if (( TEST_EXIT != 0 )); then exit "$TEST_EXIT"; fi
exit "$REPORT_EXIT"
