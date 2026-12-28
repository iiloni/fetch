"""Tests for `./scripts/dev.sh android` against a fake Gradle wrapper and a fake adb.

Each test copies dev.sh into a throwaway repository whose `gradlew` writes a stand-in APK,
puts an `adb` that logs its calls first on PATH and gives the run its own slot directory, so
nothing touches a device, the real build or other worktrees' queue.
"""

import os
import pty
import select
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
HAS_FLOCK = shutil.which("flock") is not None
HAS_JAVA = bool(os.environ.get("JAVA_HOME")) or shutil.which("java") is not None

FAKE_GRADLEW = r"""#!/usr/bin/env bash
# Logs its arguments and whether this checkout's build lock is held, then writes the APK the task names.
root=$(cd "$(dirname "$0")" && pwd)
# dev.sh passes -p <checkout>.
[[ ${1:-} == -p ]] && shift 2
held=free
if command -v flock >/dev/null && ! flock -n "$root/.git/fetch-build.lock" true; then
    held=held
fi
echo "$held $*" >>"$root/../gradle.log"
[[ -e $root/FAIL ]] && { echo "e: Fake.kt:1:1 Unresolved reference" >&2; exit 1; }
for arg; do
    case $arg in
        assembleDevDebug) apk=$root/app/build/outputs/apk/dev/debug/app-dev-debug.apk ;;
        assembleDevRelease) apk=$root/app/build/outputs/apk/dev/release/app-dev-release.apk ;;
    esac
done
mkdir -p "$(dirname "$apk")"
# Like Gradle, leave an up-to-date APK alone.
if [[ ! -e $apk ]] || [[ -n $(find "$root/app/src" -newer "$apk" -type f) ]]; then
    sleep 0.01
    date +%s%N >"$apk"
fi
"""

# What `adb help` prints about fast deploy, by platform-tools version. "later" is a guess at one
# that has dropped it.
ADB_HELP = {
    "37.0.1": """\
     --streaming: force streaming APK directly into Package Manager
     --fastdeploy: use fast deploy
     --no-fastdeploy: prevent use of fast deploy
""",
    "37.0.3": """\
     --streaming: force streaming APK directly into Package Manager
     --fastdeploy: [deprecated] use --deprecated-fastdeploy or `android install`
     --deprecated-fastdeploy: use fast deploy (temporary; will be removed)
     --no-fastdeploy: prevent use of fast deploy
""",
    "later": """\
     --streaming: force streaming APK directly into Package Manager
""",
}

FAKE_ADB = r"""#!/usr/bin/env bash
if [[ $1 == help ]]; then
    printf '%s' "$FAKE_ADB_HELP"
    exit
fi
echo "${ANDROID_SERIAL:-} $*" >>"$FAKE_ADB_LOG"
case "$1 ${2:-}" in
    "devices -l")
        # Each device is <serial>[,<model>,<device name>].
        echo "List of devices attached"
        for entry in $FAKE_ADB_DEVICES; do
            IFS=, read -r serial model name <<<"$entry"
            printf '%-22s device product:fake%s%s transport_id:1\n' \
                "$serial" "${model:+ model:$model}" "${name:+ device:$name}"
        done
        echo "offline-1              offline transport_id:9"
        echo
        ;;
    "shell getprop") printf 'arm64-v8a\r\n' ;;
    "install -r")
        if [[ -n ${FAKE_SENDING:-} ]]; then
            echo "$$" >"$FAKE_SENDING.pid"
            # What a server started here would keep open, besides what it closes itself.
            for descriptor in /proc/$$/fd/*; do
                [[ ${descriptor##*/} -lt 3 ]] || readlink "$descriptor"
            done | grep -E '^pipe:|^/dev/pts|deleted' >>"$FAKE_SENDING.kept"
            [[ -z ${FAKE_WARNING:-} ]] || echo "$FAKE_WARNING" >&2
            [[ ${3:-} != --*fastdeploy || -z ${FAKE_EQUAL:-} ]] || echo "$FAKE_EQUAL bytes are equal out of 9" >&2
            # What the device has confirmed, in steps slow enough for each to be seen.
            for bytes in $FAKE_SENT; do
                echo "$bytes" >"$FAKE_SENDING"
                sleep 1.2
            done
        fi
        if [[ -n ${FAKE_INSTALL_REFUSED:-} ]]; then
            echo "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]" >&2
            exit 1
        fi
        if [[ ${3:-} == --*fastdeploy && -n ${FAKE_FASTDEPLOY_FAILS:-} ]]; then
            echo "Fast deploy is not supported" >&2
            exit 1
        fi
        if [[ ${3:-} == --*fastdeploy && -n ${FAKE_FASTDEPLOY_IGNORED:-} ]]; then
            echo "Fast Deploy is only compatible with devices of API version 24 or higher, ignoring."
        fi
        echo Success
        ;;
    "shell am")
        if [[ -n ${FAKE_LAUNCH_FAILS:-} ]]; then
            echo "Error: Activity class does not exist." >&2
            exit 1
        fi
        ;;
esac
"""


# Two connections to the device, of which the second has not moved.
FAKE_SS = r"""#!/usr/bin/env bash
echo "$*" >>"$FAKE_SENDING.ss"
[[ -z ${FAKE_SS_FAILS:-} ]] || exit 1
sent=$(cat "$FAKE_SENDING" 2>/dev/null || echo 0)
echo "ESTAB 0 0 10.0.0.1:50000 10.0.0.2:5555 cubic rto:204 bytes_sent:99999999 bytes_acked:$((1000 + sent)) segs_out:9"
echo "ESTAB 0 0 10.0.0.1:50001 10.0.0.2:5555 cubic rto:204 bytes_sent:500 bytes_acked:500 segs_out:9"
"""


class Harness:
    def __init__(self, test: unittest.TestCase):
        self.tmp = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.repo = self.tmp / "repo"
        (self.repo / "scripts").mkdir(parents=True)
        for name in ("dev.sh", "memory-limit.py", "watch-sources.py"):
            shutil.copy2(SCRIPTS / name, self.repo / "scripts" / name)
        self.source = self.repo / "app/src/main/kotlin/Main.kt"
        self.source.parent.mkdir(parents=True)
        self.source.write_text("fun main() {}\n")
        (self.repo / "docs").mkdir()
        self._executable(self.repo / "gradlew", FAKE_GRADLEW)
        subprocess.run(["git", "init", "-q", str(self.repo)], check=True)

        bin_dir = self.tmp / "bin"
        bin_dir.mkdir()
        self._executable(bin_dir / "adb", FAKE_ADB)
        (self.tmp / "sdk").mkdir()
        self.env = {
            **os.environ,
            "PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}",
            "ANDROID_HOME": str(self.tmp / "sdk"),
            "DEV_TURN_DIR": str(self.tmp / "turn"),
            # Only test_memory_limit.py asks systemd for anything.
            "FETCH_MEMORY_LIMIT_MB": "0",
            "FETCH_TEST_SLOTS": "1",
            "FAKE_ADB_LOG": str(self.tmp / "adb.log"),
            "FAKE_ADB_DEVICES": "phone-1",
            "FAKE_ADB_HELP": ADB_HELP["37.0.1"],
            "TMPDIR": str(self.tmp),
            "XDG_CACHE_HOME": str(self.tmp / "cache"),
        }
        self.env.pop("ANDROID_SERIAL", None)

    @staticmethod
    def _executable(path: Path, text: str):
        path.write_text(text)
        path.chmod(0o755)

    def run(self, *args: str, **env: str) -> subprocess.CompletedProcess:
        return subprocess.run(
            [str(self.repo / "scripts/dev.sh"), *args],
            env={**self.env, **env},
            capture_output=True,
            text=True,
            timeout=60,
        )

    def save(self, files: dict[Path, str]):
        """Saves files as one burst: written elsewhere first, so only renames can be spread out."""
        staged = []
        for i, (path, text) in enumerate(files.items()):
            path.parent.mkdir(parents=True, exist_ok=True)
            staged.append((self.tmp / f"staged-{i}", path))
            staged[-1][0].write_text(text)
        for source, path in staged:
            source.replace(path)

    def log(self, name: str) -> list[str]:
        path = self.tmp / name
        return path.read_text().splitlines() if path.exists() else []


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidArgumentsTest(unittest.TestCase):
    def setUp(self):
        self.h = Harness(self)

    def test_help_documents_static_watch_and_target(self):
        usage = self.h.run("help").stdout
        self.assertIn("android [--static | --watch] [--target <serial>] [gradle args]", usage)
        self.assertIn("live-reload loop", usage)
        self.assertIn("only what changed", usage)
        self.assertIn("preferred over emulators", usage)

    def test_target_needs_a_serial(self):
        for args in (["--target"], ["--target="], ["--target", ""]):
            result = self.h.run("android", *args)
            self.assertEqual(result.returncode, 2, args)
            self.assertIn("--target needs a device serial", result.stderr)

    def test_static_and_watch_do_not_combine(self):
        result = self.h.run("android", "--static", "--watch")
        self.assertEqual(result.returncode, 2)
        self.assertIn("--watch rebuilds devDebug only", result.stderr)
        self.assertEqual(self.h.log("gradle.log"), [])

    def test_unknown_target_is_refused(self):
        for args, env in ((["--target", "tablet-2"], {}), ([], {"ANDROID_SERIAL": "tablet-2"})):
            result = self.h.run("android", "--static", *args, **env)
            self.assertEqual(result.returncode, 1)
            self.assertIn("Device tablet-2 is not connected; connected: phone-1.", result.stderr)
        self.assertEqual(self.h.log("gradle.log"), [])


FOLD = "100.92.236.123:37335,SM_F966U1,q7q"
TABLET = "R52X1,SM_X910,gts9u"
EMULATORS = "emulator-5554,sdk_gphone64_x86_64,emu64x emulator-5580,sdk_gphone64_x86_64,emu64x"


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidDeviceSelectionTest(unittest.TestCase):
    def setUp(self):
        self.h = Harness(self)

    def select(self, devices: str, *args: str, **env: str) -> subprocess.CompletedProcess:
        return self.h.run("android", "--static", *args, FAKE_ADB_DEVICES=devices, **env)

    def assert_installed_on(self, serial: str):
        calls = [line for line in self.h.log("adb.log") if "devices -l" not in line]
        self.assertEqual({line.split(" ")[0] for line in calls}, {serial})
        self.assertEqual(sum(" install " in line for line in calls), 1)

    def assert_refused(self, result: subprocess.CompletedProcess):
        self.assertEqual(result.returncode, 1, result.stdout)
        self.assertEqual(self.h.log("gradle.log"), [])
        self.assertFalse(any("devices -l" not in line for line in self.h.log("adb.log")))

    def test_the_only_physical_device_wins_over_emulators(self):
        result = self.select(f"{EMULATORS} {FOLD}")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(
            "Using physical device 100.92.236.123:37335 "
            "(ignoring emulator-5554 emulator-5580; pass --target to override).",
            result.stdout.splitlines(),
        )
        self.assert_installed_on("100.92.236.123:37335")

    def test_a_lone_physical_device_needs_no_note(self):
        result = self.select(FOLD)

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("Using", result.stdout)
        self.assert_installed_on("100.92.236.123:37335")

    def test_a_lone_emulator_is_used(self):
        result = self.select("emulator-5580")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assert_installed_on("emulator-5580")

    def test_an_end_to_end_runs_emulator_is_used_only_when_named(self):
        record = self.h.tmp / "cache/fetch-e2e/0123456789/emulator.json"
        record.parent.mkdir(parents=True)
        record.write_text('{"pid": 1, "serial": "emulator-5554", "started": "1"}')

        self.assert_refused(self.select("emulator-5554"))
        self.assertEqual(self.select("emulator-5554 emulator-5580").returncode, 0)
        self.assert_installed_on("emulator-5580")

        (self.h.tmp / "adb.log").unlink()
        self.assertEqual(self.select("emulator-5554", "--target", "emulator-5554").returncode, 0)
        self.assert_installed_on("emulator-5554")

    def test_no_device_is_an_error(self):
        result = self.select("")
        self.assert_refused(result)
        self.assertIn("No Android device connected", result.stderr)

    def test_several_physical_devices_need_a_target_without_a_terminal(self):
        result = self.select(f"{FOLD} emulator-5554 {TABLET}")

        self.assert_refused(result)
        self.assertIn("--target <serial> or ANDROID_SERIAL", result.stderr)
        self.assertIn("  100.92.236.123:37335 (SM_F966U1)\n  R52X1 (SM_X910)\n", result.stderr)
        self.assertNotIn("emulator-5554", result.stderr)

    def test_several_emulators_need_a_target_without_a_terminal(self):
        result = self.select(EMULATORS)

        self.assert_refused(result)
        self.assertIn("--target <serial> or ANDROID_SERIAL", result.stderr)
        self.assertIn("  emulator-5554 (sdk_gphone64_x86_64)\n  emulator-5580", result.stderr)

    def test_an_exact_serial_wins(self):
        for args, env in ((["--target", "emulator-5580"], {}), ([], {"ANDROID_SERIAL": "emulator-5580"})):
            with self.subTest(args=args, env=env):
                (self.h.tmp / "adb.log").unlink(missing_ok=True)
                result = self.select(f"{FOLD} {EMULATORS}", *args, **env)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertNotIn("Using", result.stdout)
                self.assert_installed_on("emulator-5580")

    def test_an_exact_serial_wins_over_longer_ones_it_prefixes(self):
        result = self.select("phone-1 phone-12", "--target", "phone-1")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assert_installed_on("phone-1")

    def test_target_wins_over_android_serial(self):
        result = self.select(f"{FOLD} {EMULATORS}", "--target", "sm_f966", ANDROID_SERIAL="emulator-5580")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assert_installed_on("100.92.236.123:37335")

    def test_an_unambiguous_prefix_model_or_device_name_is_enough(self):
        pixel = "4A1,Pixel_10_Pro_Fold,rango"
        cases = {
            "100.92.": "100.92.236.123:37335",
            "sm_f966": "100.92.236.123:37335",
            "Q7Q": "100.92.236.123:37335",
            "r52": "R52X1",
            "fold": "4A1",
            "emulator-558": "emulator-5580",
        }
        for wanted, serial in cases.items():
            for args, env in ((["--target", wanted], {}), ([], {"ANDROID_SERIAL": wanted})):
                with self.subTest(args=args, env=env):
                    (self.h.tmp / "adb.log").unlink(missing_ok=True)
                    result = self.select(f"{FOLD} {TABLET} {pixel} {EMULATORS}", *args, **env)
                    self.assertEqual(result.returncode, 0, result.stderr)
                    self.assertIn(f"Using {serial} (", result.stdout)
                    self.assert_installed_on(serial)

    def test_an_ambiguous_target_lists_its_matches(self):
        for wanted in ("sm_", "SM_"):
            result = self.select(f"{FOLD} {TABLET} emulator-5554", "--target", wanted)
            self.assert_refused(result)
            self.assertIn(f"{wanted} matches several devices", result.stderr)
            self.assertIn("  100.92.236.123:37335 (SM_F966U1)\n  R52X1 (SM_X910)\n", result.stderr)
            self.assertNotIn("emulator-5554", result.stderr)

    def test_a_target_is_not_a_pattern_or_a_serial_infix(self):
        for wanted in ("*", "SM.F966", "236.123", "emulator-5582"):
            result = self.select(f"{FOLD} {EMULATORS}", "--target", wanted)
            self.assert_refused(result)
            self.assertIn(f"Device {wanted} is not connected", result.stderr)

    def pick(self, devices: str, *keys: tuple[str, str]) -> tuple[int, str]:
        """Runs on a pseudo-terminal, typing each key once its text shows after the last one."""
        master, slave = pty.openpty()
        self.addCleanup(os.close, master)
        process = subprocess.Popen(
            [str(self.h.repo / "scripts/dev.sh"), "android", "--static"],
            env={**self.h.env, "FAKE_ADB_DEVICES": devices},
            stdin=slave,
            stdout=slave,
            stderr=slave,
            start_new_session=True,
        )
        os.close(slave)
        output, seen, pending = "", 0, list(keys)
        deadline = time.monotonic() + 30
        try:
            while time.monotonic() < deadline:
                if not select.select([master], [], [], 0.1)[0]:
                    continue
                try:
                    chunk = os.read(master, 4096)
                except OSError:  # Linux reports the closed terminal as EIO.
                    break
                if not chunk:
                    break
                output += chunk.decode().replace("\r\n", "\n")
                if pending and (at := output.find(pending[0][0], seen)) >= 0:
                    seen = at + len(pending[0][0])
                    os.write(master, pending.pop(0)[1].encode())
            return process.wait(timeout=5), output
        finally:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()

    def test_a_terminal_picks_a_physical_device_with_one_key(self):
        status, output = self.pick(f"{FOLD} emulator-5554 {TABLET}", ("Device [1-2]: ", "2"))

        self.assertEqual(status, 0, output)
        self.assertIn("  1) 100.92.236.123:37335 (SM_F966U1)\n  2) R52X1 (SM_X910)\n", output)
        self.assertNotIn("emulator-5554", output)
        self.assert_installed_on("R52X1")

    def test_a_terminal_picks_among_emulators_and_asks_again_after_a_wrong_key(self):
        prompt = "Device [1-2]: "
        status, output = self.pick(EMULATORS, (prompt, "3"), (prompt, "x"), (prompt, "1"))

        self.assertEqual(status, 0, output)
        self.assertEqual(output.count("Pick a number from 1 to 2"), 2)
        self.assert_installed_on("emulator-5554")

    def test_ten_devices_are_picked_by_line(self):
        devices = " ".join(f"phone-{i}" for i in range(1, 11))
        status, output = self.pick(devices, ("Device [1-10]: ", "10\n"))

        self.assertEqual(status, 0, output)
        self.assert_installed_on("phone-10")

    def test_closing_the_picker_installs_nothing(self):
        status, output = self.pick(f"{FOLD} {TABLET}", ("Device [1-2]: ", "\x04"))

        self.assertEqual(status, 1, output)
        self.assertIn("No device picked.", output)
        self.assertEqual(self.h.log("gradle.log"), [])


class OneShotTests:
    """What `android` does with either build; the subclasses say which."""

    flags: tuple[str, ...]
    task: str
    apk: str
    label: str

    def setUp(self):
        self.h = Harness(self)
        self.apk_path = self.h.repo / "app/build/outputs/apk/dev" / self.apk

    def adb_calls(self, text: str) -> list[str]:
        return [line for line in self.h.log("adb.log") if text in line]

    def assert_build_lock_free(self):
        if not HAS_FLOCK:
            return
        lock = self.h.repo / ".git/fetch-build.lock"
        self.assertEqual(subprocess.run(["flock", "-n", str(lock), "true"]).returncode, 0, lock)

    def test_builds_installs_and_opens_once_for_the_device_abi(self):
        result = self.h.run(
            "android", "--target=tablet-2", *self.flags, "--offline",
            FAKE_ADB_DEVICES="phone-1 tablet-2",
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(f"Installing {self.label} (arm64-v8a) on tablet-2.", result.stdout.splitlines())
        held = "held" if HAS_FLOCK else "free"
        self.assertEqual(self.h.log("gradle.log"), [f"{held} {self.task} -Pfetch.abi=arm64-v8a --offline"])
        self.assertEqual(
            [line for line in self.h.log("adb.log") if "devices" not in line],
            [
                "tablet-2 shell getprop ro.product.cpu.abi",
                f"tablet-2 install -r --fastdeploy {self.apk_path}",
                "tablet-2 shell am start -n org.iloni.fetch.dev/org.iloni.fetch.MainActivity",
            ],
        )
        self.assert_build_lock_free()

    def test_falls_back_to_a_full_install_without_fast_deploy(self):
        result = self.h.run("android", *self.flags, "--", "--info", FAKE_FASTDEPLOY_FAILS="1")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("retrying with a full install", result.stderr)
        self.assertTrue(self.h.log("gradle.log")[0].endswith(f"{self.task} -Pfetch.abi=arm64-v8a --info"))
        self.assertEqual(
            self.adb_calls(" install "),
            [f"phone-1 install -r --fastdeploy {self.apk_path}", f"phone-1 install -r {self.apk_path}"],
        )
        self.assertEqual(len(self.adb_calls("am start")), 1)

    def test_uses_the_fast_deploy_flag_that_adb_has(self):
        for version, flag in (
            ("37.0.1", "--fastdeploy "),
            ("37.0.3", "--deprecated-fastdeploy "),
            ("later", ""),
        ):
            with self.subTest(version=version):
                (self.h.tmp / "adb.log").unlink(missing_ok=True)
                result = self.h.run("android", *self.flags, FAKE_ADB_HELP=ADB_HELP[version])

                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertNotIn("Update platform-tools", result.stdout)
                self.assertNotIn("retrying", result.stderr)
                self.assertEqual(self.adb_calls(" install "), [f"phone-1 install -r {flag}{self.apk_path}"])
                self.assertEqual(len(self.adb_calls("am start")), 1)

    def test_says_when_adb_sent_the_whole_apk(self):
        result = self.h.run("android", *self.flags, FAKE_FASTDEPLOY_IGNORED="1")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(
            "This version of adb sent the whole APK. Update platform-tools to send only what changed.",
            result.stdout.splitlines(),
        )
        self.assertEqual(len(self.adb_calls(" install ")), 1)

    def test_a_refused_apk_is_not_pushed_twice_or_opened(self):
        for version, text in ADB_HELP.items():
            with self.subTest(version=version):
                (self.h.tmp / "adb.log").unlink(missing_ok=True)
                result = self.h.run("android", *self.flags, FAKE_INSTALL_REFUSED="1", FAKE_ADB_HELP=text)

                self.assertNotEqual(result.returncode, 0)
                # A plain install's output is not captured, so it stays on stderr.
                output = result.stderr if version == "later" else result.stdout
                self.assertIn("INSTALL_FAILED_UPDATE_INCOMPATIBLE", output)
                self.assertEqual(len(self.adb_calls(" install ")), 1)
                self.assertEqual(self.adb_calls("am start"), [])

    def test_a_failed_build_installs_nothing(self):
        (self.h.repo / "FAIL").touch()
        result = self.h.run("android", *self.flags)

        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Unresolved reference", result.stderr)
        self.assertEqual(len(self.h.log("gradle.log")), 1)
        self.assertEqual(self.adb_calls(" install "), [])
        self.assertEqual(self.adb_calls("am start"), [])
        self.assert_build_lock_free()

    def test_a_failed_launch_fails_the_run(self):
        result = self.h.run("android", *self.flags, FAKE_LAUNCH_FAILS="1")

        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Activity class does not exist", result.stderr)


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidDebugTest(OneShotTests, unittest.TestCase):
    flags = ()
    task = "assembleDevDebug"
    apk = "debug/app-dev-debug.apk"
    label = "Fetch Dev"


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidStaticTest(OneShotTests, unittest.TestCase):
    flags = ("--static",)
    task = "assembleDevRelease"
    apk = "release/app-dev-release.apk"
    label = "optimized Fetch Dev"


@unittest.skipUnless(sys.platform == "linux", "the progress needs ss and /dev/fd")
@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidProgressTest(unittest.TestCase):
    """How much of the app has reached the device, by a fake `ss`."""

    serial = "10.0.0.2:5555"
    size = 10_000_000

    def setUp(self):
        self.h = Harness(self)
        self.h._executable(self.h.tmp / "bin/ss", FAKE_SS)
        self.apk = self.h.repo / "app/build/outputs/apk/dev/debug/app-dev-debug.apk"
        self.apk.parent.mkdir(parents=True)
        with self.apk.open("wb") as apk:
            apk.truncate(self.size)
        self.sending = self.h.tmp / "sent"
        self.env = {
            "FAKE_ADB_DEVICES": self.serial,
            "FAKE_ADB_HELP": ADB_HELP["37.0.3"],
            "FAKE_SENDING": str(self.sending),
            "FAKE_SENT": "0 4600000 9000000",
        }

    def run_android(self, **env: str) -> subprocess.CompletedProcess:
        result = self.h.run("android", **{**self.env, **env})
        # The file with adb's messages.
        self.assertEqual(list(self.h.tmp.glob("tmp.*")), [])
        return result

    @staticmethod
    def progress(output: str) -> list[str]:
        return [line for line in output.splitlines() if "Sending" in line]

    def assert_ends(self, pid: int):
        """Soon, as a process that was killed is there until init has collected it. By itself the fake takes a minute."""
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            try:
                os.kill(pid, 0)
            except ProcessLookupError:
                return
            time.sleep(0.05)
        self.fail(f"adb ({pid}) is still running")

    def test_a_line_for_every_step_without_a_terminal(self):
        for step, percent in (({}, 45), ({"INSTALL_STEP": "1"}, 46)):
            with self.subTest(step=step):
                self.sending.unlink(missing_ok=True)
                result = self.run_android(**step)

                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(
                    self.progress(result.stdout),
                    [f"Sending the app: {percent}% of 10 MB", "Sending the app: 90% of 10 MB"],
                )
                self.assertIn("Success", result.stdout.splitlines())
                self.assertNotIn("\x1b", result.stdout)
        self.assertIn(f"-tniH dst {self.serial}", (self.h.tmp / "sent.ss").read_text().splitlines())

    def test_fast_deploy_counts_only_what_it_sends(self):
        result = self.run_android(FAKE_EQUAL="8000000", FAKE_SENT="0 500000 1000000")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(
            self.progress(result.stdout),
            ["Sending the app: 25% of 2 MB", "Sending the app: 50% of 2 MB"],
        )
        self.assertIn("8000000 bytes are equal out of 9", result.stdout.splitlines())

    def test_the_full_install_after_fast_deploy_starts_over(self):
        # The fake's count goes on from the first install's, as a connection's does.
        result = self.run_android(FAKE_FASTDEPLOY_FAILS="1", FAKE_SENT="4000000 8000000")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("retrying with a full install", result.stderr)
        self.assertIn("Fast deploy is not supported", result.stdout)
        installs = [line for line in self.h.log("adb.log") if " install " in line]
        self.assertEqual(
            installs,
            [
                f"{self.serial} install -r --deprecated-fastdeploy {self.apk}",
                f"{self.serial} install -r {self.apk}",
            ],
        )
        # The second begins at 8,000,000 confirmed, so it has nothing to say until past that.
        self.assertEqual(
            self.progress(result.stdout),
            ["Sending the app: 40% of 10 MB", "Sending the app: 80% of 10 MB"],
        )

    def test_a_refused_install_keeps_its_status_and_message(self):
        for version, text in ADB_HELP.items():
            with self.subTest(version=version):
                (self.h.tmp / "adb.log").unlink(missing_ok=True)
                result = self.run_android(FAKE_INSTALL_REFUSED="1", FAKE_ADB_HELP=text, FAKE_SENT="0")

                self.assertEqual(result.returncode, 1)
                output = result.stderr if version == "later" else result.stdout
                self.assertIn("INSTALL_FAILED_UPDATE_INCOMPATIBLE", output)
                calls = self.h.log("adb.log")
                self.assertEqual(len([line for line in calls if " install " in line]), 1)
                self.assertFalse(any("am start" in line for line in calls))

    def test_installs_without_progress_where_it_cannot_be_told(self):
        cases = {
            "USB": {"FAKE_ADB_DEVICES": "R52X1"},
            "emulator": {"FAKE_ADB_DEVICES": "emulator-5554"},
            "ss fails": {"FAKE_SS_FAILS": "1"},
        }
        for name, env in cases.items():
            with self.subTest(name):
                (self.h.tmp / "adb.log").unlink(missing_ok=True)
                self.sending.unlink(missing_ok=True)
                result = self.run_android(FAKE_SENT="4600000", **env)

                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(result.stderr, "")
                self.assertEqual(self.progress(result.stdout), [])
                self.assertIn("Success", result.stdout.splitlines())
                self.assertEqual(len([line for line in self.h.log("adb.log") if " install " in line]), 1)

    def run_in_terminal(self, **env: str) -> str:
        master, slave = pty.openpty()
        self.addCleanup(os.close, master)
        process = subprocess.Popen(
            [str(self.h.repo / "scripts/dev.sh"), "android"],
            env={**self.h.env, **self.env, **env},
            stdin=subprocess.DEVNULL,
            stdout=slave,
            stderr=slave,
        )
        os.close(slave)
        output = b""
        while True:
            try:
                data = os.read(master, 4096)
            except OSError:  # The last process has closed the terminal.
                break
            if not data:
                break
            output += data
        self.last_status = process.wait(timeout=10)
        return output.decode()

    def test_one_changing_line_in_a_terminal(self):
        shown = "\r\x1b[KSending the app: 46% of 10 MB\r\x1b[KSending the app: 90% of 10 MB\r\x1b[K"
        # With fast deploy and without.
        for version in ("37.0.3", "later"):
            with self.subTest(version=version):
                self.sending.unlink(missing_ok=True)
                output = self.run_in_terminal(FAKE_ADB_HELP=ADB_HELP[version])
                self.assertEqual(self.last_status, 0, output)
                self.assertIn(shown + "Success\r\n", output)
                self.assert_adb_kept_nothing()

    def test_a_full_install_in_a_terminal_keeps_its_status_and_messages(self):
        output = self.run_in_terminal(
            FAKE_ADB_HELP=ADB_HELP["later"], FAKE_INSTALL_REFUSED="1", FAKE_WARNING="Careful", FAKE_SENT="4600000 4600000"
        )
        self.assertEqual(self.last_status, 1, output)
        # The warning as it comes, not at the end.
        self.assertLess(output.index("Careful\r\n"), output.index("Sending the app: 46%"))
        self.assertIn("\r\x1b[KFailure [INSTALL_FAILED_UPDATE_INCOMPATIBLE", output)

    def assert_adb_kept_nothing(self):
        self.assertEqual((self.h.tmp / "sent.kept").read_text(), "")

    def test_adb_gets_no_descriptor_that_its_server_would_keep(self):
        for name, env in {
            "fast deploy": {},
            "full": {"FAKE_ADB_HELP": ADB_HELP["later"]},
            "USB": {"FAKE_ADB_DEVICES": "R52X1", "FAKE_ADB_HELP": ADB_HELP["later"]},
        }.items():
            with self.subTest(name):
                self.assertEqual(self.run_android(FAKE_SENT="0", **env).returncode, 0)
                self.assert_adb_kept_nothing()

    def test_a_step_that_is_no_number_is_the_usual_one(self):
        for step in ("0", "08", "often"):
            with self.subTest(step=step):
                self.sending.unlink(missing_ok=True)
                result = self.run_android(INSTALL_STEP=step, FAKE_SENT="0 4600000")
                self.assertEqual(self.progress(result.stdout), ["Sending the app: 45% of 10 MB"])

    def test_cancelling_ends_adb_and_the_progress(self):
        for number in (signal.SIGINT, signal.SIGTERM):
            with self.subTest(number=number):
                pid_file = self.h.tmp / "sent.pid"
                pid_file.unlink(missing_ok=True)
                self.sending.unlink(missing_ok=True)
                process = subprocess.Popen(
                    [str(self.h.repo / "scripts/dev.sh"), "android"],
                    env={**self.h.env, **self.env, "FAKE_SENT": "0 4600000 " + "9000000 " * 50},
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                    start_new_session=True,
                )
                for line in process.stdout:
                    if "Sending" in line:
                        break
                os.killpg(process.pid, number)
                # Reads until the last process that could still print has ended.
                rest, _ = process.communicate(timeout=10)
                self.assertNotEqual(process.returncode, 0)
                self.assertNotIn("Success", rest)
                self.assert_ends(int(pid_file.read_text()))
                self.assertEqual(list(self.h.tmp.glob("tmp.*")), [])


class LiveSession:
    """A running `dev.sh android --watch` whose output is collected on a thread."""

    def __init__(self, harness: Harness, test: unittest.TestCase, **env: str):
        self.h = harness
        self.process = subprocess.Popen(
            [str(harness.repo / "scripts/dev.sh"), "android", "--watch", "--offline"],
            env={**harness.env, **env},
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            start_new_session=True,
        )
        test.addCleanup(self._kill)
        self.lines: list[str] = []
        self.reader = threading.Thread(target=self._collect, daemon=True)
        self.reader.start()

    def _collect(self):
        for line in self.process.stdout:
            self.lines.append(line.rstrip("\n"))

    def _drain(self):
        # The process can exit before the reader has taken its last lines from the pipe. The
        # timeout is for a stray child that still holds the pipe open.
        self.reader.join(timeout=5)

    def _kill(self):
        if self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGKILL)
            self.process.wait()
        self._drain()
        self.process.stdout.close()

    def wait_for(self, text: str, count: int = 1, timeout: float = 20) -> None:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            exited = self.process.poll() is not None
            if exited:
                self._drain()
            if sum(text in line for line in self.lines) >= count:
                return
            if exited:
                break
            time.sleep(0.05)
        raise AssertionError(f"Expected {count}x {text!r}; output:\n" + "\n".join(self.lines))

    def interrupt(self) -> int:
        os.killpg(self.process.pid, signal.SIGINT)
        status = self.process.wait(timeout=10)
        self._drain()
        return status


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidLiveReloadTest(unittest.TestCase):
    watcher = "poll"

    def setUp(self):
        self.h = Harness(self)

    def assert_build_lock_free(self):
        if not HAS_FLOCK:
            return
        lock = self.h.repo / ".git/fetch-build.lock"
        self.assertEqual(subprocess.run(["flock", "-n", str(lock), "true"]).returncode, 0, lock)

    def test_rebuilds_on_save_survives_failures_and_stops_cleanly(self):
        session = LiveSession(self.h, self, FETCH_WATCHER=self.watcher)
        up_to_date = "Fetch Dev is up to date. Watching"
        session.wait_for(up_to_date)
        # Idle in the watcher: the build lock is not held.
        self.assert_build_lock_free()

        # A broken save reports the failure and keeps watching.
        (self.h.repo / "FAIL").touch()
        self.h.save({self.h.source: "fun main() {\n"})
        session.wait_for("Build failed; fix the error above")
        self.assert_build_lock_free()

        # A burst of saves across modules builds once, then installs and reopens.
        (self.h.repo / "FAIL").unlink()
        other = self.h.repo / "core/data/src/main/kotlin/Data.kt"
        self.h.save({self.h.source: "fun main() {}\n// edited\n", other: "object Data\n"})
        session.wait_for(up_to_date, count=2)

        # Files outside the build inputs are ignored.
        (self.h.repo / "docs/notes.md").write_text("notes\n")
        time.sleep(1.5)

        self.assertEqual(session.interrupt(), 130)
        self.assertIn("Stopped watching.", session.lines)
        builds = self.h.log("gradle.log")
        self.assertEqual(len(builds), 3, builds)
        held = "held" if HAS_FLOCK else "free"
        self.assertTrue(all(b == f"{held} assembleDevDebug -Pfetch.abi=arm64-v8a --offline" for b in builds), builds)
        apk = self.h.repo / "app/build/outputs/apk/dev/debug/app-dev-debug.apk"
        installs = [line for line in self.h.log("adb.log") if " install " in line]
        self.assertEqual(installs, [f"phone-1 install -r --fastdeploy {apk}"] * 2)
        launches = [line for line in self.h.log("adb.log") if "am start" in line]
        self.assertEqual(len(launches), 2)
        self.assertEqual(list(self.h.tmp.glob("fetch-android.*")), [])

    def test_an_unchanged_apk_is_not_reinstalled(self):
        session = LiveSession(self.h, self, FETCH_WATCHER=self.watcher)
        session.wait_for("Fetch Dev is up to date. Watching")
        # Touching a build file without changing sources leaves the fake APK as it was.
        (self.h.repo / "settings.gradle.kts").write_text("// settings\n")
        session.wait_for("The APK is unchanged since the last install")

        self.assertEqual(session.interrupt(), 130)
        self.assertEqual(len([line for line in self.h.log("adb.log") if " install " in line]), 1)


@unittest.skipUnless(shutil.which("inotifywait"), "inotifywait is not installed")
class AndroidLiveReloadInotifyTest(AndroidLiveReloadTest):
    watcher = ""

    def test_a_parent_directory_named_build_is_still_watched(self):
        parent = self.h.tmp / "build"
        parent.mkdir()
        self.h.repo = self.h.repo.rename(parent / "repo")
        self.h.source = self.h.repo / "app/src/main/kotlin/Main.kt"
        session = LiveSession(self.h, self, FETCH_WATCHER=self.watcher)
        session.wait_for("Fetch Dev is up to date. Watching")
        self.h.source.write_text("fun main() {}\n// edited\n")
        session.wait_for("Changed: app/src/main/kotlin/Main.kt.")

        self.assertEqual(session.interrupt(), 130)


if __name__ == "__main__":
    unittest.main()
