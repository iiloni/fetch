#!/usr/bin/env bash
# Builds, checks and installs Fetch from this checkout. See WORKTREES.md.
set -euo pipefail

repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

gradle() {
    "$repo_root/gradlew" -p "$repo_root" "$@"
}

require_toolchain() {
    if [[ ! -d "$ANDROID_HOME" ]]; then
        echo "Android SDK not found at $ANDROID_HOME. Install it or set ANDROID_HOME." >&2
        exit 1
    fi
    local java=java version
    [[ -n "${JAVA_HOME:-}" ]] && java="$JAVA_HOME/bin/java"
    if ! version=$("$java" -XshowSettings:properties -version 2>&1 | awk -F' = ' '/java.specification.version/ {print $2}') ||
        [[ -z "$version" ]]; then
        echo "No Java found. Install JDK 21 and put it on PATH or set JAVA_HOME." >&2
        exit 1
    fi
    if ((${version%%.*} < 21)); then
        echo "Fetch builds with JDK 21 or newer; found Java $version. Set JAVA_HOME to a JDK 21." >&2
        exit 1
    fi
}

# Keep heavy runs in one checkout serial, then claim a slot in the host-wide pool shared
# with Catch, Throw and Bounce. Waiters queue on one gate lock, so the earliest takes the
# next free slot. Keep the descriptors open until the command finishes. Never unlink lock
# files: a waiter could still be locking the original inode.
wait_for_turn() {
    if ! command -v flock >/dev/null; then
        echo "flock not found; running $1 without waiting for other worktrees." >&2
        return
    fi
    local slots setting turn_dir checkout lock slot status cpus mem_kb
    if [[ -n ${FETCH_TEST_SLOTS+x} ]]; then
        slots=$FETCH_TEST_SLOTS setting=FETCH_TEST_SLOTS
    elif [[ -n ${DEV_TEST_SLOTS+x} ]]; then
        slots=$DEV_TEST_SLOTS setting=DEV_TEST_SLOTS
    else
        # The companion repos' rule: a quarter of the logical CPUs, up to four, on hosts
        # with at least 12 CPUs and 24 GiB of RAM; one slot otherwise.
        setting="The detected slot count"
        cpus=$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 1)
        mem_kb=$(awk '/^MemTotal:/ {print $2}' /proc/meminfo 2>/dev/null || echo 0)
        if [[ $cpus =~ ^[0-9]+$ && $mem_kb =~ ^[0-9]+$ ]] && ((cpus >= 12 && mem_kb >= 24 * 1024 * 1024)); then
            slots=$((cpus / 4 < 4 ? cpus / 4 : 4))
        else
            slots=1
        fi
    fi
    if [[ ! $slots =~ ^[1-9][0-9]*$ ]]; then
        echo "$setting must be a positive integer (FETCH_TEST_SLOTS takes precedence over DEV_TEST_SLOTS)." >&2
        return 2
    fi

    turn_dir=${DEV_TURN_DIR:-${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/dev-turn-slots-$(id -u)}
    # Only the slot directory itself needs to be private.
    # shellcheck disable=SC2174
    mkdir -p -m 700 "$turn_dir"
    if [[ ! -O $turn_dir ]]; then
        echo "$turn_dir belongs to another user; set DEV_TURN_DIR to a directory of your own." >&2
        return 2
    fi

    checkout=$(git -C "$repo_root" rev-parse --absolute-git-dir)
    exec 8>>"$checkout/fetch-turn.lock"
    if ! flock -n 8; then
        echo "Waiting for another run in $repo_root."
        flock 8
    fi

    exec 7>>"$turn_dir/queue.lock"
    if ! flock -n 7; then
        echo "Queued behind earlier runs for a dev test slot."
        flock 7
    fi
    local announced=false holders=()
    while :; do
        for ((slot = 1; slot <= slots; slot++)); do
            lock="$turn_dir/slot-$slot.lock"
            exec 9>>"$lock"
            if flock -n 9; then
                echo "$1 in $repo_root since $(date +%H:%M)" >"$lock"
                # Let the next run in line take the head of the queue.
                exec 7>&-
                return 0
            else
                status=$?
                [[ $status == 1 ]] || return "$status"
            fi
            exec 9>&-
            if ! $announced; then
                holders+=("  Slot $slot: $(<"$lock")")
            fi
        done
        if ! $announced; then
            echo "Waiting for a free dev test slot. Active runs:"
            printf '%s\n' "${holders[@]}"
            announced=true
        fi
        sleep 1
    done
}

capitalize() {
    printf '%s%s' "$(printf '%s' "${1:0:1}" | tr '[:lower:]' '[:upper:]')" "${1:1}"
}

static_checks() {
    python3 -I "$repo_root/branding/validation/validate.py"
    python3 -I "$repo_root/scripts/generate-launcher-icons.py" --check
    if command -v shellcheck >/dev/null; then
        shellcheck "$repo_root"/scripts/*.sh
    else
        echo "shellcheck not found; skipping shell script lint." >&2
    fi
}

command=${1:-help}
[[ $# -eq 0 ]] || shift

case "$command" in
    check)
        require_toolchain
        wait_for_turn check
        static_checks
        gradle spotlessCheck lintDevDebug testDevDebugUnitTest testDebugUnitTest assembleDevDebug "$@"
        ;;
    test)
        require_toolchain
        wait_for_turn test
        gradle testDevDebugUnitTest testDebugUnitTest "$@"
        ;;
    lint)
        require_toolchain
        wait_for_turn lint
        gradle spotlessCheck lintDevDebug "$@"
        ;;
    build)
        channel=${1:-dev}
        build_type=${2:-debug}
        [[ $# -eq 0 ]] || shift
        [[ $# -eq 0 ]] || shift
        case "$channel" in dev | preview | stable) ;; *)
            echo "Unknown channel '$channel'; use dev, preview or stable." >&2
            exit 2
            ;;
        esac
        case "$build_type" in debug | release) ;; *)
            echo "Unknown build type '$build_type'; use debug or release." >&2
            exit 2
            ;;
        esac
        require_toolchain
        wait_for_turn build
        gradle "assemble$(capitalize "$channel")$(capitalize "$build_type")" "$@"
        echo "APKs: $repo_root/app/build/outputs/apk/$channel/$build_type/"
        ;;
    android)
        # Always the separate Fetch Dev app: a debug build under a released id would make the
        # installer remove that app and its data.
        require_toolchain
        command -v adb >/dev/null || {
            echo "adb not found; install Android platform-tools." >&2
            exit 1
        }
        mapfile -t devices < <(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')
        if ((${#devices[@]} == 0)); then
            echo "No Android device connected. Plug one in over USB or run 'adb connect <ip>:<port>'." >&2
            exit 1
        fi
        if [[ -z "${ANDROID_SERIAL:-}" ]]; then
            if ((${#devices[@]} > 1)); then
                echo "Several devices are connected (${devices[*]}); set ANDROID_SERIAL to pick one." >&2
                exit 1
            fi
            export ANDROID_SERIAL=${devices[0]}
        fi
        abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
        wait_for_turn android
        # Package only the device's ABI: GeckoView's libraries are about 200 MB per ABI.
        gradle assembleDevDebug "-Pfetch.debugAbi=$abi" "$@"
        apk="$repo_root/app/build/outputs/apk/dev/debug/app-dev-debug.apk"
        echo "Installing Fetch Dev ($abi) on $ANDROID_SERIAL."
        adb install -r "$apk"
        adb shell am start -n org.iloni.fetch.dev/org.iloni.fetch.MainActivity >/dev/null
        ;;
    format)
        require_toolchain
        gradle spotlessApply "$@"
        ;;
    icons)
        python3 -I "$repo_root/scripts/generate-launcher-icons.py" "$@"
        ;;
    brand)
        python3 -I "$repo_root/branding/validation/validate.py"
        ;;
    gradle)
        require_toolchain
        gradle "$@"
        ;;
    help | -h | --help)
        cat <<'USAGE'
Usage: ./scripts/dev.sh <command>

  check [gradle args]  Brand and icon validation, shellcheck, ktlint (Spotless), Android lint,
                       every module's unit tests and the devDebug APK. Must pass before a PR.
  test [gradle args]   Unit tests of every module
  lint [gradle args]   ktlint (Spotless) and Android lint
  build [channel] [type] [gradle args]
                       Assemble an APK: channel dev (default), preview or stable; type debug
                       (default) or release. Release builds split into arm64-v8a and universal
                       APKs and are unsigned outside the release workflow
  android [gradle args]
                       Build Fetch Dev for the connected device's ABI, install it with
                       adb install -r and open it (ANDROID_SERIAL picks among several devices)
  format               Apply ktlint formatting (spotlessApply)
  icons [--check]      Regenerate launcher icons from branding/
  brand                Validate the brand source package
  gradle <args>        Run the Gradle wrapper with this checkout's environment

ANDROID_HOME defaults to ~/Android/Sdk. JDK 21 or newer is required.

check, test, lint, build and android queue for a host-wide pool of dev test slots shared
with the companion repos ($DEV_TURN_DIR, default $XDG_RUNTIME_DIR/dev-turn-slots-<uid>).
The pool has one slot, or a quarter of the logical CPUs up to four on hosts with at least
12 logical CPUs and 24 GiB RAM. Set DEV_TEST_SLOTS (or FETCH_TEST_SLOTS, which wins) to override.
USAGE
        ;;
    *)
        echo "Unknown command: $command" >&2
        echo "Run ./scripts/dev.sh help for available commands." >&2
        exit 2
        ;;
esac
