#!/usr/bin/env bash
# Local release helper (docs/releases.md). It creates annotated tags locally and prints
# changelogs; it never fetches, pushes or publishes.
#
#   ./scripts/release.sh <stable|preview> <major|minor|patch> [--dry-run]
#   ./scripts/release.sh stable promote [vMAJOR.MINOR.PATCH-preview] [--dry-run]
#   ./scripts/release.sh changelog [vMAJOR.MINOR.PATCH[-preview]] [--channel stable|preview] [--json]
set -euo pipefail

script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
if [[ "${1:-}" == changelog ]]; then
    shift
    exec python3 -I "$script_dir/release.py" changelog "$@"
fi
exec python3 -I "$script_dir/release.py" tag "$@"
