#!/usr/bin/env bash
# The required `validation` check. It fails closed: skipped, cancelled or missing results
# never pass, and a PR passes only with the owner's `merge on pass` approval on its head.
set -euo pipefail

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

case "${EVENT_NAME:-}" in
    pull_request | push | merge_group | workflow_dispatch | workflow_call) ;;
    *) fail "Unknown CI event: ${EVENT_NAME:-none}." ;;
esac

[[ "${CHECK_RESULT:-}" == success ]] ||
    fail "./scripts/dev.sh check must pass; its job ended as '${CHECK_RESULT:-unknown}'."

if [[ "$EVENT_NAME" == pull_request ]]; then
    [[ "${MERGE_APPROVED:-}" == true ]] ||
        fail 'Checks passed, but merge approval is still required. Apply the "merge on pass" label once functionality and design are approved.'
    [[ "${PR_APPROVED_NOW:-}" == true ]] ||
        fail 'This PR no longer has current merge approval for its tested head.'
fi

report "Checks passed for the tested commit."
