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
    # The scripts' own tests, including `android` against a fake Gradle and adb.
    python3 -I -m unittest discover -s "$repo_root/scripts/tests"
    if command -v shellcheck >/dev/null; then
        shellcheck "$repo_root"/scripts/*.sh
    else
        echo "shellcheck not found; skipping shell script lint." >&2
    fi
}

# --- android -------------------------------------------------------------------------------
# Always the separate Fetch Dev app: a debug-signed build under a released id would make the
# installer remove that app and its data.
dev_activity=org.iloni.fetch.dev/org.iloni.fetch.MainActivity

# Runs Gradle holding a host slot only while it builds. The subshell closes the lock
# descriptors wait_for_turn opens as soon as Gradle exits, so other runs do not wait
# for the install.
android_build() {
    (
        wait_for_turn android
        gradle "$@"
    )
}

android_install() {
    local apk=$1 output status=0
    # Fast deploy pushes only what changed in the APK. adb 37.0.1 cannot read an Android 17
    # device's API level for it and falls back to streaming the whole APK. devDebug compresses its native
    # libraries and dex to keep that to about 120 MB for one ABI; devRelease is about 205 MB.
    output=$(adb install -r --fastdeploy "$apk" 2>&1) || status=$?
    printf '%s\n' "$output"
    ((status != 0)) || return 0
    # The package manager refused the APK itself (another signing key, no space, ...); a
    # full install would fail the same way after pushing the whole APK again.
    if [[ $output == *INSTALL_FAILED_* || $output == *INSTALL_PARSE_FAILED_* ]]; then
        return "$status"
    fi
    echo "adb install --fastdeploy failed; retrying with a full install." >&2
    adb install -r "$apk"
}

android_launch() {
    adb shell am start -n "$dev_activity" >/dev/null
}

# "<serial> (<model>)" for each serial, one per line, by android_select_device's models.
android_describe() {
    local serial
    for serial; do
        printf '%s%s\n' "$serial" "${models[$serial]:+ (${models[$serial]})}"
    done
}

# Asks on the terminal which of the given serials to use and sets target to it: one keystroke,
# or a line once there are ten.
android_pick_device() {
    local choice i=0 line read_args=()
    (($# > 9)) || read_args+=(-n 1)
    echo "Several devices are connected:" >&2
    while IFS= read -r line; do
        echo "  $((++i))) $line" >&2
    done < <(android_describe "$@")
    while :; do
        # Reading a single key, bash gets Ctrl+D as a character rather than the end of input.
        if ! read -r "${read_args[@]}" -p "Device [1-$#]: " choice || [[ $choice == $'\004' ]]; then
            echo >&2
            echo "No device picked." >&2
            exit 1
        fi
        (($# > 9)) || echo >&2
        if [[ $choice =~ ^[1-9][0-9]?$ ]] && ((choice <= $#)); then
            target=${!choice}
            return
        fi
        echo "Pick a number from 1 to $#, or Ctrl+C to stop." >&2
    done
}

# Sets ANDROID_SERIAL to the device --target, else ANDROID_SERIAL, names: an exact serial, else
# the only serial prefix or model or device name match. With neither set, takes the only
# physical device, else the only emulator, and asks (on a terminal) or fails when there are
# several: emulators usually belong to agents, which name theirs.
android_select_device() {
    local target=${1:-${ANDROID_SERIAL:-}} serial model name wanted
    local devices=() physical=() emulators=() matches=()
    local -A models=()
    command -v adb >/dev/null || {
        echo "adb not found; install Android platform-tools." >&2
        exit 1
    }
    wanted=${target,,}
    while IFS='|' read -r serial model name; do
        devices+=("$serial")
        models[$serial]=$model
        if [[ $serial == emulator-* ]]; then
            emulators+=("$serial")
        else
            physical+=("$serial")
        fi
        if [[ ${serial,,} == "$wanted"* || ${model,,} == *"$wanted"* || ${name,,} == *"$wanted"* ]]; then
            matches+=("$serial")
        fi
    done < <(adb devices -l | awk 'NR > 1 && $2 == "device" {
        model = name = ""
        for (i = 3; i <= NF; i++) {
            if ($i ~ /^model:/) model = substr($i, 7)
            if ($i ~ /^device:/) name = substr($i, 8)
        }
        print $1 "|" model "|" name
    }')
    if ((${#devices[@]} == 0)); then
        echo "No Android device connected. Plug one in over USB or run 'adb connect <ip>:<port>'." >&2
        exit 1
    fi

    if [[ -n $target ]]; then
        if ! printf '%s\n' "${devices[@]}" | grep -qxF -- "$target"; then
            if ((${#matches[@]} == 0)); then
                echo "Device $target is not connected; connected: ${devices[*]}." >&2
                exit 1
            elif ((${#matches[@]} > 1)); then
                echo "$target matches several devices; name one with --target <serial> or ANDROID_SERIAL:" >&2
                android_describe "${matches[@]}" | sed 's/^/  /' >&2
                exit 1
            fi
            target=${matches[0]}
            echo "Using $(android_describe "$target")."
        fi
    else
        local candidates=("${physical[@]}")
        ((${#physical[@]} > 0)) || candidates=("${emulators[@]}")
        if ((${#candidates[@]} == 1)); then
            target=${candidates[0]}
            if ((${#physical[@]} == 1 && ${#emulators[@]} > 0)); then
                echo "Using physical device $target (ignoring ${emulators[*]}; pass --target to override)."
            fi
        elif [[ -t 0 && -t 2 ]]; then
            android_pick_device "${candidates[@]}"
        else
            echo "Several devices are connected; pick one with --target <serial> or ANDROID_SERIAL:" >&2
            android_describe "${candidates[@]}" | sed 's/^/  /' >&2
            exit 1
        fi
    fi
    export ANDROID_SERIAL=$target
}

android() {
    local static=false target="" abi apk label task gradle_args=()
    while (($#)); do
        case $1 in
            --static) static=true ;;
            --target)
                if (($# < 2)) || [[ -z $2 ]]; then
                    echo "--target needs a device serial; see adb devices." >&2
                    exit 2
                fi
                target=$2
                shift
                ;;
            --target=*)
                target=${1#--target=}
                if [[ -z $target ]]; then
                    echo "--target needs a device serial; see adb devices." >&2
                    exit 2
                fi
                ;;
            --)
                shift
                gradle_args+=("$@")
                break
                ;;
            *) gradle_args+=("$1") ;;
        esac
        shift
    done

    require_toolchain
    android_select_device "$target"
    abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
    if [[ -z $abi ]]; then
        echo "Could not read the ABI of $ANDROID_SERIAL." >&2
        exit 1
    fi

    if $static; then
        # R8-minified and resource-shrunk like a release, signed with the debug key so it
        # installs over devDebug and keeps its data.
        task=assembleDevRelease label="optimized Fetch Dev"
        apk="$repo_root/app/build/outputs/apk/dev/release/app-dev-release.apk"
    else
        task=assembleDevDebug label="Fetch Dev"
        apk="$repo_root/app/build/outputs/apk/dev/debug/app-dev-debug.apk"
    fi
    # Only the device's ABI is packaged.
    android_build "$task" "-Pfetch.abi=$abi" "${gradle_args[@]}"
    echo "Installing $label ($abi) on $ANDROID_SERIAL."
    android_install "$apk"
    android_launch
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
        android "$@"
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

  check [gradle args]  Brand and icon validation, script tests, shellcheck, ktlint (Spotless),
                       Android lint, every module's unit tests and the devDebug APK. Must pass
                       before a PR.
  test [gradle args]   Unit tests of every module
  lint [gradle args]   ktlint (Spotless) and Android lint
  build [channel] [type] [gradle args]
                       Assemble an APK: channel dev (default), preview or stable; type debug
                       (default) or release. Release builds split into arm64-v8a and universal
                       APKs (-Pfetch.abi=<abi> packages one ABI instead). Preview and stable
                       release APKs are unsigned outside the release workflow; dev release
                       APKs are signed with the debug key
  android [--static] [--target <serial>] [gradle args]
                       Build Fetch Dev for the connected device's ABI only, install it (adb
                       install -r --fastdeploy) and open it, once. Builds devDebug by default;
                       --static builds an R8-optimized devRelease, signed with the debug key so
                       it replaces devDebug and keeps its data. The only physical device is
                       preferred over emulators. --target (or ANDROID_SERIAL) picks another: a
                       serial, or an unambiguous serial prefix or part of the model or device
                       name in adb devices -l (100.92., sm_f966)
  format               Apply ktlint formatting (spotlessApply)
  icons [--check]      Regenerate launcher icons from branding/
  brand                Validate the brand source package
  gradle <args>        Run the Gradle wrapper with this checkout's environment

ANDROID_HOME defaults to ~/Android/Sdk. JDK 21 or newer is required.

check, test, lint, build and android queue for a host-wide pool of dev test slots shared
with the companion repos ($DEV_TURN_DIR, default $XDG_RUNTIME_DIR/dev-turn-slots-<uid>);
android holds a slot only while Gradle builds, not while it installs.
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
