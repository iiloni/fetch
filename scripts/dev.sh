#!/usr/bin/env bash
# Builds, checks and installs Fetch from this checkout. See WORKTREES.md.
set -euo pipefail

repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

# From the checkout, whatever directory this was called from: Gradle's daemon notes that one as whose
# build it is, which build-memory.py goes by. Under a memory limit where systemd can set one, which a
# daemon keeps for later builds (memory-limit.py).
gradle() {
    local limit status=0
    if [[ -n ${GITHUB_ACTIONS:-} ]] || ! command -v systemd-run >/dev/null || ! command -v python3 >/dev/null; then
        (cd "$repo_root" && exec "$repo_root/gradlew" -p "$repo_root" "$@")
        return
    fi
    limit=$(python3 -I "$repo_root/scripts/memory-limit.py" prepare) || return
    # Each becomes the next, so a signal for the build reaches Gradle's client.
    (cd "$repo_root" && exec python3 -I "$repo_root/scripts/memory-limit.py" run "$limit" \
        "$repo_root/gradlew" -p "$repo_root" "$@") || status=$?
    python3 -I "$repo_root/scripts/memory-limit.py" explain "$limit" || true
    return "$status"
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

# At most this many Fetch runs hold a slot at once by default, whatever the host's slot count:
# one can take 9 GB with its Gradle and Kotlin daemons.
fetch_limit=2
# `light` for a run that needs less memory than the others (scripts/build-memory.py): a debug APK, or the
# tests of at most this many classes. Its slot's note says so, for the runs that count it.
run_size=heavy
light_classes=5

# Claims the first free slot of a pool on descriptor 9, waiting for one if need be. Waiters
# queue on the pool's gate lock, so the earliest takes the next free slot. Pool "" is the
# host-wide one, whose file names the companion repos share. Never unlink lock files: a
# waiter could still be locking the original inode.
claim_slot() {
    local run=$1 pool=$2 slots=$3 name=$4 slot lock status announced=false holders=()
    exec 7>>"$turn_dir/${pool}queue.lock"
    if ! flock -n 7; then
        echo "Queued behind earlier runs for a $name."
        # Should this run be killed here, flock outlives it until its turn comes; do not let it
        # keep the locks already taken.
        flock 7 5>&- 6>&- 8>&-
    fi
    while :; do
        for ((slot = 1; slot <= slots; slot++)); do
            lock="$turn_dir/${pool}slot-$slot.lock"
            exec 9>>"$lock"
            if flock -n 9; then
                echo "$run in $repo_root since $(date +%H:%M)" >"$lock"
                slot_lock=$lock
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
            echo "Waiting for a free $name. Active runs:"
            printf '%s\n' "${holders[@]}"
            announced=true
        fi
        sleep 1
    done
}

# Claims a slot of the shared pool with enough memory for the build, whose command line follows the
# slot count. The wait for memory is over before the run joins the shared queue, as nothing may wait
# there, or in a slot, for anything else. Queueing can take long, so it looks again once it has the
# slot, and gives that back if the memory is gone. Only one run at a time does that second look
# (descriptor 3): each counts the runs that hold a slot, so of two with one build's memory between
# them exactly one goes on.
claim_slot_with_memory() {
    local slots=$1 waited=0 begun status
    shift
    if [[ ! -r ${FETCH_PROC:-/proc}/meminfo ]] || ! command -v python3 >/dev/null; then
        claim_slot "$1" "" "$slots" "dev test slot"
        return
    fi
    while :; do
        begun=$SECONDS
        # Should this run be killed here, let it not keep the locks already taken.
        FETCH_TURN_DIR=$turn_dir FETCH_SLOT_LOCK='' FETCH_RUN_SIZE=$run_size \
            python3 -I "$repo_root/scripts/build-memory.py" wait "$waited" "$@" 5>&- 6>&- 8>&- || return
        # Time in the queue does not count, but each time around does, or it could go on forever.
        waited=$((waited + SECONDS - begun + 10))
        claim_slot "$1" "" "$slots" "dev test slot" || return
        exec 3>>"$turn_dir/fetch-memory.lock"
        flock 3 5>&- 6>&- 8>&- 9>&-
        status=0
        FETCH_TURN_DIR=$turn_dir FETCH_SLOT_LOCK=$slot_lock FETCH_RUN_SIZE=$run_size \
            python3 -I "$repo_root/scripts/build-memory.py" check "$@" 5>&- 6>&- 8>&- 9>&- || status=$?
        # The slot first, or the next run would count this one as building.
        ((status == 0)) || exec 9>&-
        exec 3>&-
        ((status == 75)) || return "$status"
    done
}

# Waits on descriptor 8 for other builds in this checkout.
lock_checkout() {
    local checkout
    checkout=$(git -C "$repo_root" rev-parse --absolute-git-dir)
    exec 8>>"$checkout/fetch-turn.lock"
    if ! flock -n 8; then
        echo "Waiting for another run in $repo_root."
        flock 8 5>&-
    fi
}

# Waits on descriptor 5 for other end-to-end runs in this checkout, which has one emulator and one
# place for its reports. Held until the run is over; other builds here pass once it has built.
lock_e2e() {
    command -v flock >/dev/null || return 0
    local checkout
    checkout=$(git -C "$repo_root" rev-parse --absolute-git-dir)
    exec 5>>"$checkout/fetch-e2e.lock"
    if ! flock -n 5; then
        echo "Waiting for another end-to-end run in $repo_root."
        flock 5
    fi
}

# Keep heavy runs in one checkout serial, then claim a slot in the host-wide pool shared
# with Catch, Throw, Bounce and Swell. Fetch's own limit is a pool of its own, claimed first: the
# head of the shared queue holds up every repo behind it, so a run must not wait there for
# another Fetch run while slots are free. Every run takes the locks in this order (end-to-end runs of
# the checkout, checkout, Fetch, shared, build), so none can deadlock over them. An end-to-end run
# queues for the emulator only after it has given up all of these but the first (scripts/e2e.py,
# Taking turns). Descriptors 4, 5, 6, 8 and 9 stay open, in Gradle's client too, until the command
# finishes, or an end-to-end run has built; build_locks lists those that are then closed.
wait_for_turn() {
    turn_dir='' build_locks=''
    if ! command -v flock >/dev/null; then
        echo "flock not found; running $1 without waiting for other worktrees." >&2
        return
    fi
    local slots setting detected=false cpus mem_kb
    if [[ -n ${FETCH_TEST_SLOTS+x} ]]; then
        slots=$FETCH_TEST_SLOTS setting=FETCH_TEST_SLOTS
    elif [[ -n ${DEV_TEST_SLOTS+x} ]]; then
        slots=$DEV_TEST_SLOTS setting=DEV_TEST_SLOTS
    else
        # The companion repos' rule: a quarter of the logical CPUs, up to four, on hosts
        # with at least 12 CPUs and 24 GiB of RAM; one slot otherwise.
        setting="The detected slot count" detected=true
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

    lock_checkout
    build_locks="4 8 9"
    if $detected && ((slots > fetch_limit)); then
        claim_slot "$1" fetch- "$fetch_limit" "Fetch build slot (at most $fetch_limit at once)" || return
        exec 6>&9 9>&-
        build_locks+=" 6"
    fi
    claim_slot_with_memory "$slots" "$@" || return
    lock_build
    # Not before it builds: until then a build in progress here is another one, of any size (`android`).
    [[ $run_size != light ]] || echo "$1 (light) in $repo_root since $(date +%H:%M)" >"$slot_lock"
}

# Waits on descriptor 4 for a build in progress in this checkout: two would write the same
# outputs. Always the last lock taken, so a run that is still queued for a slot does not hold it.
lock_build() {
    command -v flock >/dev/null || return 0
    local checkout
    checkout=$(git -C "$repo_root" rev-parse --absolute-git-dir)
    exec 4>>"$checkout/fetch-build.lock"
    if ! flock -n 4; then
        echo "Waiting for the build in progress in $repo_root."
        flock 4 5>&- 6>&- 8>&- 9>&-
    fi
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

# --- android -------------------------------------------------------------------------------
# Always the separate Fetch Dev app: a debug-signed build under a released id would make the
# installer remove that app and its data.
dev_activity=org.iloni.fetch.dev/org.iloni.fetch.MainActivity
# Seconds of quiet after a change before rebuilding, so a multi-file save builds once.
android_debounce=0.4
# The poller waits out a burst itself, by scans rather than by the clock, and prints it whole.
# What is left to drain then is only bursts that came in during a build.
android_poll_debounce=0.1
android_poll_interval=0.25

# Runs Gradle without queueing for a host slot: someone is waiting to try the app. Only a build
# in progress in this checkout is waited for. The subshell closes the lock as soon as Gradle
# exits, so neither an install nor the --watch loop sitting in the file watcher holds it.
android_build() {
    (
        lock_build
        gradle "$@"
    )
}

# What the device has confirmed so far on its connections with adb's server, in bytes. 0 if that can't
# be told: over USB, on an emulator or a device that adb found by itself, without ss, or on macOS.
android_arrived() {
    if [[ ${ANDROID_SERIAL:-} != *:* ]] || ! command -v ss >/dev/null; then
        echo 0
        return
    fi
    ss -tniH dst "$ANDROID_SERIAL" 2>/dev/null |
        awk 'match($0, /bytes_acked:[0-9]+/) { sum += substr($0, RSTART + 12, RLENGTH - 12) } END { printf "%.0f\n", sum }' || true
}

# android_show_sent <shell to stop with> <bytes confirmed before> <size of the APK> [file with adb's messages]
# Says how much of the APK has arrived, until it is ended. adb's own position in the file won't do: adb
# takes in several MB, or most of the APK, before they leave.
android_show_sent() {
    local shell=$1 begun=$2 size=$3 said=$4 same total percent shown=0 step=${INSTALL_STEP:-5}
    [[ $step =~ ^[1-9][0-9]*$ ]] || step=5
    # A terminal shows one line that changes; anything else gets one for every INSTALL_STEP percent.
    [[ ! -t 1 ]] || step=1
    while sleep 0.5 >/dev/null 3>&- && kill -0 "$shell"; do
        # Fast deploy says this before it sends the rest.
        same=$(sed -n 's/^\([0-9]*\) bytes are equal out of .*/\1/p' "${said:-/dev/null}")
        total=$((size - ${same:-0}))
        # Too little to be worth it: it would read "of 0 MB".
        ((total >= 500000)) || continue
        percent=$((($(android_arrived) - begun) * 100 / total))
        ((percent >= shown + step && percent <= 100)) || continue
        shown=$((percent - percent % step))
        [[ ! -t 1 ]] || printf '\r\e[K'
        printf 'Sending the app: %d%% of %d MB' "$shown" "$(((total + 500000) / 1000000))"
        [[ -t 1 ]] || echo
    done
}

# Passes lines on, each in place of the progress that a terminal shows on descriptor 3.
android_over_progress() {
    local line
    while IFS= read -r line || [[ -n $line ]]; do
        printf '\r\e[K' >&3
        printf '%s\n' "$line"
    done
}

# `adb install … <apk>`, saying on descriptor 3 how much of the APK has reached the device, where that
# can be told. adb itself gets none of the descriptors opened here: a server that it starts would keep
# them, and whoever reads this script's output would wait for that server to end.
android_adb_install() {
    # Read here: in what follows an & it would be the watcher's own.
    local shell=$BASHPID begun size said said_fd='' watcher status=0
    begun=$(android_arrived)
    if ((begun == 0)); then
        adb install "$@" 3>&-
        return
    fi
    size=$(stat -Lc %s "${!#}") || size=0
    if [[ $2 == --*fastdeploy ]] && said=$(mktemp); then
        # Without a name from here on, so nothing is left behind however this ends.
        exec {said_fd}<>"$said"
        rm -f "$said"
    fi
    android_show_sent "$shell" "$begun" "$size" "${said_fd:+/dev/fd/$said_fd}" >&3 2>/dev/null &
    watcher=$!
    if [[ -n $said_fd ]]; then
        adb install "$@" 2>&"$said_fd" 3>&- {said_fd}>&- || status=$?
    elif [[ -t 3 ]]; then
        # Both of adb's outputs on their own way, and its exit status through pipefail.
        { adb install "$@" 2>&1 >&4 3>&- 4>&- | android_over_progress >&2 4>&-; } 4>&1 | android_over_progress || status=$?
    else
        adb install "$@" 3>&- || status=$?
    fi
    kill "$watcher" 2>/dev/null || true
    wait "$watcher" 2>/dev/null || true
    [[ ! -t 3 ]] || printf '\r\e[K' >&3
    if [[ -n $said_fd ]]; then
        cat "/dev/fd/$said_fd" >&2
        exec {said_fd}>&-
    fi
    return "$status"
}

android_install() {
    local apk=$1 help fast='' output status=0
    # Fast deploy pushes only what changed in the APK. platform-tools 37.0.3 refuses --fastdeploy,
    # which its help still lists, and takes it under a new name that a later version will drop.
    help=$(adb help 2>&1) || true
    if [[ $help == *" --deprecated-fastdeploy:"* ]]; then
        fast=--deprecated-fastdeploy
    elif [[ $help == *" --fastdeploy:"* ]]; then
        fast=--fastdeploy
    fi
    if [[ -n $fast ]]; then
        output=$(android_adb_install -r "$fast" "$apk" 2>&1) || status=$?
        printf '%s\n' "$output"
        if ((status == 0)); then
            # platform-tools 37.0.1 cannot read the API level of Android 16 and 17, so it streams the
            # whole APK. devDebug compresses its native libraries and dex to keep that to about
            # 120 MB for one ABI; devRelease is about 205 MB.
            [[ $output != *"Fast Deploy is only compatible"* ]] ||
                echo "This version of adb sent the whole APK. Update platform-tools to send only what changed."
            return 0
        fi
        # The package manager refused the APK itself (another signing key, no space, ...); a
        # full install would fail the same way after pushing the whole APK again.
        if [[ $output == *INSTALL_FAILED_* || $output == *INSTALL_PARSE_FAILED_* ]]; then
            return "$status"
        fi
        echo "adb install $fast failed; retrying with a full install." >&2
    fi
    android_adb_install -r "$apk"
} 3>&1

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

# Whether an end-to-end run, from any checkout, started the emulator (scripts/e2e.py notes its
# serial). Installing there would end the test under way.
android_is_e2e() {
    grep -qsF "\"$1\"" "${XDG_CACHE_HOME:-$HOME/.cache}"/fetch-e2e/*/emulator.json
}

# Sets ANDROID_SERIAL to the device --target, else ANDROID_SERIAL, names: an exact serial, else
# the only serial prefix or model or device name match. With neither set, takes the only
# physical device, else the only emulator that no end-to-end run has, and asks (on a terminal)
# or fails when there are several: emulators usually belong to agents, which name theirs.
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
            if [[ -z $target ]] && android_is_e2e "$serial"; then
                echo "Leaving $serial alone: it belongs to an end-to-end run (dev.sh e2e)." >&2
                continue
            fi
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

# Whether a watcher path is a build input: module sources and the Gradle files.
android_build_input() {
    local path=${1#"$repo_root"/}
    path=${path#./}
    case ${path##*/} in
        # Editor swap, backup, probe and safe-write files.
        .*.sw? | *~ | .#* | '#'*'#' | 4913 | *.tmp | *___jb_tmp___ | *___jb_old___) return 1 ;;
    esac
    case $path in
        app/src/* | core/*/src/*) return 0 ;;
        build.gradle.kts | settings.gradle.kts | gradle.properties | gradle/libs.versions.toml) return 0 ;;
        app/build.gradle.kts | core/*/build.gradle.kts) return 0 ;;
    esac
    return 1
}

# Starts a watcher printing changed paths on descriptor $android_watch_fd: inotifywait when
# installed, otherwise a Python poller. FETCH_WATCHER=poll forces the poller.
android_start_watcher() {
    if [[ ${FETCH_WATCHER:-} != poll ]] && command -v inotifywait >/dev/null; then
        android_watcher=inotifywait
        # Watch "." from the root so the exclusions match paths inside the checkout only,
        # not a parent directory that happens to be called build.
        exec {android_watch_fd}< <(cd "$repo_root" && exec inotifywait -m -r -q --format '%w%f' \
            -e close_write,create,delete,move \
            --exclude '^\./(.*/)?(build|\.gradle|\.git|\.kotlin|\.idea|\.cxx)(/|$)' .)
    else
        android_watcher="polling (install inotify-tools for instant events)"
        exec {android_watch_fd}< <(exec python3 -I "$repo_root/scripts/watch-sources.py" \
            --interval "$android_poll_interval" "$repo_root")
        android_debounce=$android_poll_debounce
    fi
    android_watcher_pid=$!
    if [[ $android_watcher != inotifywait ]]; then
        # Its first line says that saves are seen from here on. If it died instead, the --watch
        # loop finds out on its next read.
        IFS= read -r -u "$android_watch_fd" _ || true
    fi
}

# Blocks until a build input changes, then waits out the rest of the burst. Sets
# android_changed to the first changed path. Fails when the watcher has stopped.
android_wait_for_change() {
    local path
    android_changed=
    while [[ -z $android_changed ]]; do
        IFS= read -r -u "$android_watch_fd" path || return 1
        if android_build_input "$path"; then
            android_changed=${path#"$repo_root"/}
            android_changed=${android_changed#./}
        fi
    done
    while IFS= read -r -t "$android_debounce" -u "$android_watch_fd" path; do :; done
    return 0
}

# One round of the --watch loop. Failures are reported and leave the loop waiting for the next save.
android_reload() {
    local apk="$repo_root/app/build/outputs/apk/dev/debug/app-dev-debug.apk"
    if ! android_build assembleDevDebug "-Pfetch.abi=$android_abi" "${android_gradle_args[@]}"; then
        echo >&2
        echo "Build failed; fix the error above and save to try again (Ctrl+C stops)." >&2
        return 0
    fi
    # An edit that leaves the APK alone (a comment, say) should not restart the app.
    if [[ -e $android_installed && ! $apk -nt $android_installed ]]; then
        echo "The APK is unchanged since the last install; not reinstalling."
        return 0
    fi
    echo "Installing Fetch Dev ($android_abi) on $ANDROID_SERIAL."
    if ! android_install "$apk"; then
        echo "Install failed; check the device and save again to retry (Ctrl+C stops)." >&2
        return 0
    fi
    touch -r "$apk" "$android_installed"
    android_launch || echo "Could not open Fetch Dev; open it on the device." >&2
    echo "Fetch Dev is up to date. Watching for changes (Ctrl+C stops)."
}

android_stop() {
    trap - INT TERM EXIT
    if [[ -n ${android_watcher_pid:-} ]]; then
        kill "$android_watcher_pid" 2>/dev/null || true
    fi
    if [[ -n ${android_state:-} ]]; then
        rm -rf "$android_state"
    fi
}

# Live reload: rebuilds, reinstalls and reopens Fetch Dev on every save until Ctrl+C.
android_watch() {
    android_state=$(mktemp -d "${TMPDIR:-/tmp}/fetch-android.XXXXXX")
    android_installed="$android_state/installed"
    trap 'android_stop; echo; echo "Stopped watching."; exit 130' INT
    trap 'android_stop; exit 143' TERM
    trap android_stop EXIT
    # Start watching before the first build, so saves made while it runs are not missed.
    android_start_watcher
    echo "Live reload of Fetch Dev on $ANDROID_SERIAL; watching sources with $android_watcher."
    android_reload
    while android_wait_for_change; do
        echo "Changed: $android_changed. Rebuilding."
        android_reload
    done
    echo "The file watcher stopped; exiting." >&2
    exit 1
}

android() {
    local static=false watch=false target="" apk label task
    android_gradle_args=()
    while (($#)); do
        case $1 in
            --static) static=true ;;
            --watch) watch=true ;;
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
                android_gradle_args+=("$@")
                break
                ;;
            *) android_gradle_args+=("$1") ;;
        esac
        shift
    done
    if $static && $watch; then
        echo "--watch rebuilds devDebug only; use it without --static." >&2
        exit 2
    fi

    require_toolchain
    android_select_device "$target"
    android_abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
    if [[ -z $android_abi ]]; then
        echo "Could not read the ABI of $ANDROID_SERIAL." >&2
        exit 1
    fi

    if $watch; then
        # Never returns: the loop runs until it is stopped.
        android_watch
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
    android_build "$task" "-Pfetch.abi=$android_abi" "${android_gradle_args[@]}"
    echo "Installing $label ($android_abi) on $ANDROID_SERIAL."
    android_install "$apk"
    android_launch
}

# --- e2e -----------------------------------------------------------------------------------
# Builds in a slot like any other run. Then e2e.py puts the APKs aside, gives the slot up and queues
# for the emulator. On GitHub nobody else is there to queue, so without the queue's directory the
# emulator is installed and boots while the app builds.
e2e() {
    local argument
    python3 -I "$repo_root/scripts/e2e.py" check "$@"
    for argument; do
        case $argument in
            # What follows is a filter, whatever it looks like.
            --) break ;;
            -h | --help) return ;;
            --stop)
                # Light, but not while a run in this checkout is using the emulator.
                lock_e2e
                exec python3 -I "$repo_root/scripts/e2e.py" run --stop
                ;;
        esac
    done
    require_toolchain
    lock_e2e
    wait_for_turn e2e "$@"
    [[ ${GITHUB_ACTIONS:-} != true ]] || turn_dir=''
    # In this shell's place, so what is meant to stop the run reaches what has to clean up. It
    # keeps the locks, which nothing it starts inherits.
    FETCH_TURN_DIR=$turn_dir FETCH_BUILD_LOCKS=$build_locks \
        exec python3 -I "$repo_root/scripts/e2e.py" run "$@"
}

# --- test ----------------------------------------------------------------------------------
# Whether a run's further arguments add no task or test to what dev.sh names, and no memory.
adds_nothing() {
    local argument
    for argument; do
        [[ $argument == -* && $argument != --tests* && $argument != *jvmargs* ]] || return 1
    done
}

# Sets test_args to Gradle's arguments for `test`, and run_size. What comes before the first option or Gradle path
# names modules (app, core/data) and test classes (TabGroupsTest, or a part of the name, with or
# without .method), whose modules are found by their sources. Nothing named means every module.
select_tests() {
    local name class module files=() modules=() names=() found=0
    # The classes to run by module, a line each as a method's name may have spaces, and the modules
    # that run whole.
    local -A classes=() whole=()
    test_args=()
    while (($#)) && [[ $1 != [-:]* ]]; do
        # The wildcards that Gradle's --tests would need.
        name=${1#\*} name=${name%\*}
        shift
        module=${name%/}
        if [[ -n $module && -d $repo_root/$module/src/test ]]; then
            whole[$module]=true classes[$module]=''
            continue
        fi
        class=${name%%.*}
        if [[ ! $class =~ ^[A-Za-z0-9_]+$ ]]; then
            echo "'$name' is no module and no test class. Name a class without its package." >&2
            return 2
        fi
        mapfile -t files < <(cd "$repo_root" &&
            grep -rlE --include='*.kt' "\bclass +\w*$class" app/src/test core/*/src/test |
            xargs -r -d '\n' grep -l '@Test')
        if ((${#files[@]} == 0)); then
            echo "No test class has '$class' in its name, and it is no module." >&2
            return 2
        fi
        mapfile -t modules < <(printf '%s\n' "${files[@]}" | sed 's|/src/test/.*||' | sort -u)
        # Gradle also takes the tests that have the name in their package or their own name.
        mapfile -t files < <(cd "$repo_root" &&
            grep -rlE --include='*.kt' "^package .*$class|\bclass +\w*$class|\bfun .*$class" "${modules[@]/%//src/test}")
        found=$((found + ${#files[@]}))
        for module in "${modules[@]}"; do
            classes[$module]+="$name"$'\n'
        done
    done
    if ((${#classes[@]} == 0)); then
        test_args=(testDevDebugUnitTest testDebugUnitTest)
    fi
    for module in "${!classes[@]}"; do
        if [[ $module == app ]]; then
            test_args+=(:app:testDevDebugUnitTest)
        else
            test_args+=(":${module//\//:}:testDebugUnitTest")
        fi
        [[ -z ${whole[$module]:-} ]] || continue
        mapfile -t names <<<"${classes[$module]%$'\n'}"
        for name in "${names[@]}"; do
            test_args+=(--tests "*$name*")
        done
    done
    test_args+=("$@")
    if ((found > 0 && found <= light_classes && ${#whole[@]} == 0)) && adds_nothing "$@"; then
        run_size=light
    fi
}

command=${1:-help}
[[ $# -eq 0 ]] || shift

case "$command" in
    check)
        # On GitHub, the scripts' tests have a job of their own beside this one (ci.yml).
        script_tests=true
        if [[ ${1:-} == --without-script-tests ]]; then
            script_tests=false
            shift
        fi
        require_toolchain
        wait_for_turn check "$@"
        static_checks
        ! $script_tests || python3 -I "$repo_root/scripts/script-tests.py" run
        gradle spotlessCheck lintDevDebug testDevDebugUnitTest testDebugUnitTest assembleDevDebug \
            compileDevDebugAndroidTestKotlin :linkapps:assembleDebug downloadPublishedDependencies "$@"
        ;;
    script-tests)
        python3 -I "$repo_root/scripts/script-tests.py" run "$@"
        ;;
    test)
        select_tests "$@"
        require_toolchain
        wait_for_turn test "${test_args[@]}"
        gradle "${test_args[@]}"
        ;;
    lint)
        require_toolchain
        wait_for_turn lint "$@"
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
        if [[ $build_type == debug ]] && adds_nothing "$@"; then
            run_size=light
        fi
        require_toolchain
        wait_for_turn build "$@"
        gradle "assemble$(capitalize "$channel")$(capitalize "$build_type")" "$@"
        echo "APKs: $repo_root/app/build/outputs/apk/$channel/$build_type/"
        ;;
    android)
        android "$@"
        ;;
    e2e)
        e2e "$@"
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
                       Android lint, every module's unit tests and the devDebug APK. Also
                       downloads what only release builds need. GitHub runs it for every push
                       to a pull request, and must pass it there. Run it here only for a
                       failure that targeted tests do not reproduce. There, with
                       --without-script-tests as the first option, the script tests have a job
                       of their own
  script-tests [quick | slow | name]...
                       The scripts' own tests (scripts/tests): all of them, or only the test files
                       with one of these in their name (script-tests commit_runs dev_e2e). slow
                       has those that take nearly all the time, and quick the others. Needs no
                       build and never queues
  test [module | class]... [gradle args]
                       Unit tests of every module, or only of the ones named: modules (app,
                       core/data) and test classes, by a part of their name and in whatever
                       module they are, with .method for one test (test TabGroups
                       AddressResolverTest). Queues, unlike the gradle command
  lint [gradle args]   ktlint (Spotless) and Android lint
  build [channel] [type] [gradle args]
                       Assemble an APK: channel dev (default), preview or stable; type debug
                       (default) or release. Release builds split into arm64-v8a and universal
                       APKs (-Pfetch.abi=<abi> packages one ABI instead). Preview and stable
                       release APKs are unsigned outside the release workflow; dev release
                       APKs are signed with the debug key
  android [--static | --watch] [--target <serial>] [gradle args]
                       Build Fetch Dev for the connected device's ABI only, install it (sending
                       only what changed, if adb can) and open it, once. For a device connected as
                       <address>:<port> it says how much of the app has arrived, for every 5% or
                       INSTALL_STEP percent (Linux, with ss). Builds devDebug by default;
                       --static builds an R8-optimized devRelease, signed with the debug key so
                       it replaces devDebug and keeps its data. --watch keeps running as a
                       live-reload loop: devDebug is rebuilt, reinstalled and reopened on every
                       saved change to app/src, core/*/src or the Gradle files until Ctrl+C, and
                       a failed build waits for the next save (FETCH_WATCHER=poll skips
                       inotifywait). The only physical device is preferred over emulators.
                       --target (or ANDROID_SERIAL) picks another: a serial, or an unambiguous
                       serial prefix or part of the model or device name in adb devices -l
                       (100.92., sm_f966)
  e2e [--full-size] [--keep] [--repeat <n>] [--repeat-failed <n>] [--shard <i>/<n>] [filter]
                       End-to-end tests (app/src/androidTest): the real app and engine on a
                       headless emulator that this run creates and removes again. No other
                       device is ever touched. Run them here to write or debug a test or for
                       a recording the owner asks for, and otherwise on GitHub: those for what changed with
                       gh workflow run e2e.yml --ref <branch> -f filter=<filter>, and the full set
                       with the run e2e label. filter runs only the tests whose Class#name
                       contains it, or any of several names separated by commas, each of which
                       must match a test. The display has half a phone's pixels, and Fetch is compiled
                       and not debuggable. --full-size has all of them and the plain debug build, as
                       run-as and a debugger need. --repeat runs them n times over, and --shard 2/4 only the
                       second quarter of all that, as GitHub's runners share the full set.
                       --repeat-failed runs each test that failed n times more on a new emulator, and
                       passes if it then passes every time, as the full runs on main do. --keep
                       leaves the emulator up for the next run while you write tests, and e2e
                       --stop stops it. While another checkout waits for an emulator, that ends
                       it once it has been unused for 5 minutes, or after a run once the other
                       has waited 15. A failure's screenshot, logs and results are in
                       app/build/reports/e2e.
                       FETCH_E2E_GPU and FETCH_E2E_IMAGE pick another graphics mode or system
                       image. --ublock-upgrade runs only the test of uBlock Origin's upgrade,
                       which no other run includes, as it needs the network
  format               Apply ktlint formatting (spotlessApply)
  icons [--check]      Regenerate launcher icons from branding/
  brand                Validate the brand source package
  gradle <args>        Run the Gradle wrapper with this checkout's environment. It neither queues
                       nor waits for memory: not for tests or builds, which have commands above

ANDROID_HOME defaults to ~/Android/Sdk. JDK 21 or newer is required.

check, test, lint, build and e2e queue for a host-wide pool of dev test slots shared with
the companion repos ($DEV_TURN_DIR, default $XDG_RUNTIME_DIR/dev-turn-slots-<uid>). android
never queues; it waits only for a build in progress in this checkout. e2e gives its slot up once
it has built, and only then waits its turn for the emulator and for any other one to stop. It
tests what it built, whatever happens in the checkout meanwhile. On GitHub (GITHUB_ACTIONS), where
nobody queues, its emulator is installed and boots while the app builds.
Before they join the queue they wait, for up to an hour, until there is memory for a build: 9 GB for
a debug APK or the tests of up to 5 classes, 10 GB for anything else, or half of a smaller machine's.
An idle Gradle daemon they can take over counts as available. An emulator waits for 9 GB of its own,
or that half. FETCH_BUILD_MEMORY_MB sets another amount for builds, and 0 turns both off.
Where systemd can set one, a build has a memory limit of 12 GB and an emulator one of 8 GB, and a
run that reaches its limit says so. FETCH_MEMORY_LIMIT_MB sets another for both, and 0 none.
The pool has one slot, or a quarter of the logical CPUs up to four on hosts with at least
12 logical CPUs and 24 GiB RAM. At most two Fetch runs hold a slot at once; a third waits
outside the shared queue, so the companion repos can use the other slots. Set DEV_TEST_SLOTS
(or FETCH_TEST_SLOTS, which wins) to override both the slot count and Fetch's limit.
USAGE
        ;;
    *)
        echo "Unknown command: $command" >&2
        echo "Run ./scripts/dev.sh help for available commands." >&2
        exit 2
        ;;
esac
