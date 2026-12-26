#!/usr/bin/env bash
# CI's gate job, in two steps (.github/workflows/ci.yml):
#
#   ci-validation.sh plan   prints the job outputs `name`, which the gate reports under, and
#                           `tested`, true if a pass of the commit has to be taken back
#   ci-validation.sh        passes or fails it
#
# `validation` is the check that merging and releases require. It fails closed: skipped,
# cancelled or missing results never pass, and a PR passes only with the owner's `merge on pass`
# approval on its head. A PR that waits for approval reports `checks before approval` instead,
# which has the result of the jobs that test it, and so does a run by hand on a branch other than main.
# If an earlier run has passed on the same files (SOURCE, from scripts/ci-reuse.py), the jobs that
# test them are skipped, and only then may they be. The approval is required either way.
set -euo pipefail

readonly VALIDATION='validation'
readonly BEFORE_APPROVAL='checks before approval'

report() {
    echo "$1"
    if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
        printf '%s\n' "$1" >>"$GITHUB_STEP_SUMMARY"
    fi
}

fail() {
    report "$1"
    exit 1
}

# The passed `validation` runs of the PR's head, whichever PR or run they came from.
standing_passes() {
    local attempt
    for attempt in 1 2 3; do
        if gh api --paginate \
            "repos/$GITHUB_REPOSITORY/commits/$HEAD_SHA/check-runs?check_name=$VALIDATION&filter=all&per_page=100" \
            --jq '.check_runs[] | select(.conclusion == "success") | .id'; then
            return
        fi
        [[ $attempt == 3 ]] || sleep "${RETRY_SECONDS:-5}"
    done
    echo "Could not read the checks of $HEAD_SHA." >&2
    return 1
}

# GitHub goes by the latest `validation` on a commit, so without approval one is reported only
# to replace a pass: as the label is removed, and on a commit that has one from before (a PR
# reopened after its label was removed, an old commit pushed again, another PR's head).
plan() {
    local name="$VALIDATION" tested=false passes
    if [[ "${EVENT_NAME:-}" == pull_request && "${MERGE_APPROVED:-}" != true ]]; then
        passes=$(standing_passes)
        if [[ -n "$passes" ]]; then
            tested=true
        elif [[ "${EVENT_ACTION:-}" != unlabeled ]]; then
            name="$BEFORE_APPROVAL"
        fi
    elif [[ "${EVENT_NAME:-}" == workflow_dispatch && "${REF:-}" != refs/heads/main && "${REF:-}" != refs/tags/* ]]; then
        # Its commit may be a PR's, which this must not approve. Releases use main and tags.
        name="$BEFORE_APPROVAL"
    fi
    printf 'name=%s\ntested=%s\n' "$name" "$tested"
}

require_checks() {
    local each name result
    [[ -n "${CHECK_RESULTS:-}" ]] || fail 'No job has tested this commit.'
    for each in $CHECK_RESULTS; do
        name=${each%%=*} result=${each#*=}
        [[ "$result" == success ]] && continue
        [[ "$result" == skipped && "${SOURCE:-}" =~ ^[1-9][0-9]*$ ]] && continue
        fail "The job '$name' must pass; it ended as '${result:-unknown}'."
    done
    if [[ -n "${SOURCE:-}" ]]; then
        report "The same files have passed before, in https://github.com/$GITHUB_REPOSITORY/actions/runs/$SOURCE"
    fi
}

case "${1:-}" in
    plan)
        plan
        exit
        ;;
    '') ;;
    *) fail "Unknown argument: $1." ;;
esac

case "${EVENT_NAME:-}" in
    pull_request | push | merge_group | workflow_dispatch | workflow_call) ;;
    *) fail "Unknown CI event: ${EVENT_NAME:-none}." ;;
esac

if [[ "${GATE_NAME:-}" == "$BEFORE_APPROVAL" ]]; then
    require_checks
    report 'Checks passed. Merging still needs the "merge on pass" label, applied once functionality and design are approved.'
    exit
fi

if [[ "$EVENT_NAME" == pull_request ]]; then
    [[ -n "${GATE_NAME:-}" ]] ||
        fail 'Could not find out what this run has to report; see its gate-name job, then re-run it.'
    [[ "${MERGE_APPROVED:-}" == true ]] ||
        fail 'This PR has no merge approval, so no earlier validation of its head counts ('"${CHECK_RESULTS:-unknown}"'). Apply the "merge on pass" label once functionality and design are approved.'
    require_checks
    [[ "${PR_APPROVED_NOW:-}" == true ]] ||
        fail 'This PR no longer has current merge approval for its tested head.'
else
    require_checks
fi

report "Checks passed for the tested commit."
