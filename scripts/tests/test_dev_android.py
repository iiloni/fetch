"""Tests for `./scripts/dev.sh android` against a fake Gradle wrapper and a fake adb.

Each test copies dev.sh into a throwaway repository whose `gradlew` writes a stand-in APK,
puts an `adb` that logs its calls first on PATH and gives the run its own slot directory, so
nothing touches a device, the real build or other worktrees' queue.
"""

import os
import shutil
import signal
import subprocess
import tempfile
import threading
import time
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
HAS_FLOCK = shutil.which("flock") is not None
HAS_JAVA = bool(os.environ.get("JAVA_HOME")) or shutil.which("java") is not None

FAKE_GRADLEW = r"""#!/usr/bin/env bash
# Logs its arguments and whether a dev slot is held, then writes the APK the task names.
root=$(cd "$(dirname "$0")" && pwd)
# dev.sh passes -p <checkout>.
[[ ${1:-} == -p ]] && shift 2
held=free
if command -v flock >/dev/null && ! flock -n "$DEV_TURN_DIR/slot-1.lock" true; then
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

FAKE_ADB = r"""#!/usr/bin/env bash
echo "${ANDROID_SERIAL:-} $*" >>"$FAKE_ADB_LOG"
case "$1 ${2:-}" in
    "devices ")
        echo "List of devices attached"
        for device in $FAKE_ADB_DEVICES; do printf '%s\tdevice\n' "$device"; done
        echo "offline-1	offline"
        ;;
    "shell getprop") printf 'arm64-v8a\r\n' ;;
    "install -r")
        if [[ -n ${FAKE_INSTALL_REFUSED:-} ]]; then
            echo "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]" >&2
            exit 1
        fi
        if [[ ${3:-} == --fastdeploy && -n ${FAKE_FASTDEPLOY_FAILS:-} ]]; then
            echo "Fast deploy is not supported" >&2
            exit 1
        fi
        echo Success
        ;;
esac
"""


class Harness:
    def __init__(self, test: unittest.TestCase):
        self.tmp = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.repo = self.tmp / "repo"
        (self.repo / "scripts").mkdir(parents=True)
        for name in ("dev.sh", "watch-sources.py"):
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
            "FETCH_TEST_SLOTS": "1",
            "FAKE_ADB_LOG": str(self.tmp / "adb.log"),
            "FAKE_ADB_DEVICES": "phone-1",
            "TMPDIR": str(self.tmp),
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

    def log(self, name: str) -> list[str]:
        path = self.tmp / name
        return path.read_text().splitlines() if path.exists() else []


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidArgumentsTest(unittest.TestCase):
    def setUp(self):
        self.h = Harness(self)

    def test_help_documents_live_reload_static_and_target(self):
        usage = self.h.run("help").stdout
        self.assertIn("android [--static] [--target <serial>] [gradle args]", usage)
        self.assertIn("live-reload loop", usage)
        self.assertIn("--fastdeploy", usage)

    def test_target_needs_a_serial(self):
        for args in (["--target"], ["--target="], ["--target", ""]):
            result = self.h.run("android", *args)
            self.assertEqual(result.returncode, 2, args)
            self.assertIn("--target needs a device serial", result.stderr)

    def test_several_devices_need_a_target(self):
        result = self.h.run("android", "--static", FAKE_ADB_DEVICES="phone-1 tablet-2")
        self.assertEqual(result.returncode, 1)
        self.assertIn("--target <serial> or ANDROID_SERIAL", result.stderr)

    def test_unknown_target_is_refused(self):
        for args, env in ((["--target", "tablet-2"], {}), ([], {"ANDROID_SERIAL": "tablet-2"})):
            result = self.h.run("android", "--static", *args, **env)
            self.assertEqual(result.returncode, 1)
            self.assertIn("Device tablet-2 is not connected; connected: phone-1.", result.stderr)
        self.assertEqual(self.h.log("gradle.log"), [])


@unittest.skipUnless(HAS_JAVA, "dev.sh needs a JDK on PATH or JAVA_HOME")
class AndroidStaticTest(unittest.TestCase):
    def setUp(self):
        self.h = Harness(self)

    def test_builds_installs_and_opens_dev_release_for_the_device_abi(self):
        result = self.h.run(
            "android", "--target=tablet-2", "--static", "--offline",
            FAKE_ADB_DEVICES="phone-1 tablet-2",
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        held = "held" if HAS_FLOCK else "free"
        self.assertEqual(self.h.log("gradle.log"), [f"{held} assembleDevRelease -Pfetch.abi=arm64-v8a --offline"])
        apk = self.h.repo / "app/build/outputs/apk/dev/release/app-dev-release.apk"
        self.assertEqual(
            [line for line in self.h.log("adb.log") if "devices" not in line],
            [
                "tablet-2 shell getprop ro.product.cpu.abi",
                f"tablet-2 install -r --fastdeploy {apk}",
                "tablet-2 shell am start -n org.iloni.fetch.dev/org.iloni.fetch.MainActivity",
            ],
        )

    def test_falls_back_to_a_full_install_without_fast_deploy(self):
        result = self.h.run("android", "--static", "--", "--info", FAKE_FASTDEPLOY_FAILS="1")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("retrying with a full install", result.stderr)
        self.assertTrue(self.h.log("gradle.log")[0].endswith("assembleDevRelease -Pfetch.abi=arm64-v8a --info"))
        apk = self.h.repo / "app/build/outputs/apk/dev/release/app-dev-release.apk"
        installs = [line for line in self.h.log("adb.log") if " install " in line]
        self.assertEqual(installs, [f"phone-1 install -r --fastdeploy {apk}", f"phone-1 install -r {apk}"])

    def test_a_refused_apk_is_not_pushed_twice(self):
        result = self.h.run("android", "--static", FAKE_INSTALL_REFUSED="1")

        self.assertNotEqual(result.returncode, 0)
        self.assertIn("INSTALL_FAILED_UPDATE_INCOMPATIBLE", result.stdout)
        self.assertEqual(len([line for line in self.h.log("adb.log") if " install " in line]), 1)

    def test_a_failed_build_installs_nothing(self):
        (self.h.repo / "FAIL").touch()
        result = self.h.run("android", "--static")

        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(any(" install " in line for line in self.h.log("adb.log")))


class LiveSession:
    """A running `dev.sh android` whose output is collected on a thread."""

    def __init__(self, harness: Harness, test: unittest.TestCase, **env: str):
        self.h = harness
        self.process = subprocess.Popen(
            [str(harness.repo / "scripts/dev.sh"), "android", "--offline"],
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

    def assert_slots_free(self):
        if not HAS_FLOCK:
            return
        for lock in (self.h.tmp / "turn/slot-1.lock", self.h.repo / ".git/fetch-turn.lock"):
            self.assertEqual(subprocess.run(["flock", "-n", str(lock), "true"]).returncode, 0, lock)

    def test_rebuilds_on_save_survives_failures_and_stops_cleanly(self):
        session = LiveSession(self.h, self, FETCH_WATCHER=self.watcher)
        up_to_date = "Fetch Dev is up to date. Watching"
        session.wait_for(up_to_date)
        # Idle in the watcher: no slot or checkout lock is held.
        self.assert_slots_free()

        # A broken save reports the failure and keeps watching.
        (self.h.repo / "FAIL").touch()
        self.h.source.write_text("fun main() {\n")
        session.wait_for("Build failed; fix the error above")
        self.assert_slots_free()

        # A burst of saves across modules builds once, then installs and reopens.
        (self.h.repo / "FAIL").unlink()
        self.h.source.write_text("fun main() {}\n// edited\n")
        other = self.h.repo / "core/data/src/main/kotlin/Data.kt"
        other.parent.mkdir(parents=True)
        other.write_text("object Data\n")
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


    def test_a_misconfigured_slot_pool_stops_the_session(self):
        result = self.h.run("android", FETCH_WATCHER="poll", FETCH_TEST_SLOTS="0")

        self.assertEqual(result.returncode, 2)
        self.assertIn("FETCH_TEST_SLOTS must be a positive integer", result.stderr)
        self.assertIn("No build ran", result.stderr)
        self.assertNotIn("Build failed", result.stderr)
        self.assertEqual(list(self.h.tmp.glob("fetch-android.*")), [])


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
