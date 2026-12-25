#!/usr/bin/env bash
# CI's gate job, in two steps (.github/workflows/ci.yml):
#
#   ci-validation.sh name   prints the name the gate reports under
#   ci-validation.sh        passes or fails it
#
# `validation` is the check that merging and releases require. It fails closed: skipped,
# cancelled or missing results never pass, and a PR passes only with the owner's `merge on pass`
# approval on its head. A PR that waits for approval reports `checks before approval` instead,
# which has the result of `check`.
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
gate_name() {
    if [[ "${EVENT_NAME:-}" != pull_request || "${MERGE_APPROVED:-}" == true || "${EVENT_ACTION:-}" == unlabeled ]]; then
        echo "$VALIDATION"
        return
    fi
    local passes
    passes=$(standing_passes)
    if [[ -n "$passes" ]]; then
        echo "$VALIDATION"
    else
        echo "$BEFORE_APPROVAL"
    fi
}

require_check() {
    [[ "${CHECK_RESULT:-}" == success ]] ||
        fail "./scripts/dev.sh check must pass; its job ended as '${CHECK_RESULT:-unknown}'."
}

case "${1:-}" in
    name)
        gate_name
        exit
        ;;
    '') ;;
    *) fail "Unknown argument: $1." ;;
esac

case "${EVENT_NAME:-}" in
    pull_request | push | merge_group | workflow_dispatch | workflow_call) ;;
    *) fail "Unknown CI event: ${EVENT_NAME:-none}." ;;
esac

if [[ "$EVENT_NAME" == pull_request ]]; then
    if [[ "${GATE_NAME:-}" == "$BEFORE_APPROVAL" ]]; then
        require_check
        report 'Checks passed. Merging still needs the "merge on pass" label, applied once functionality and design are approved.'
        exit
    fi
    [[ "${MERGE_APPROVED:-}" == true ]] ||
        fail 'This PR has no merge approval, so no earlier validation of its head counts. Apply the "merge on pass" label once functionality and design are approved.'
    require_check
    [[ "${PR_APPROVED_NOW:-}" == true ]] ||
        fail 'This PR no longer has current merge approval for its tested head.'
else
    require_check
fi

report "Checks passed for the tested commit."
