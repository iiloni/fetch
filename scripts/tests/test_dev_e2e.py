"""Tests for `./scripts/dev.sh e2e` against a fake SDK, Gradle wrapper and process list.

What matters most is what it must never do: a phone with the owner's own Fetch Dev is often
connected, so no command may reach anything but the emulator the run started. The fakes log
every call, with a phone listed beside the emulator. Nothing here starts a real emulator, talks
to the real adb or takes a turn in the real queue.
"""

import os
import shutil
import signal
import subprocess
import tempfile
import time
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
HAS_FLOCK = shutil.which("flock") is not None
HAS_JAVA = bool(os.environ.get("JAVA_HOME")) or shutil.which("java") is not None
PHONE = "100.64.0.7:5555"

# "Boots" at once: it notes its process in the fake /proc, as the kernel would, and runs until killed.
# Like the real one's network simulator, its helper is in a session of its own, outlives it and
# writes to the temporary directory as it ends.
FAKE_EMULATOR = r"""#!/usr/bin/env python3
import os, shutil, signal, sys, time
from pathlib import Path
Path(os.environ["FAKE_LOG"]).joinpath("emulator.log").open("a").write(" ".join(sys.argv[1:]) + "\n")
if os.environ.get("FAKE_EMULATOR_DIES"):
    sys.exit("PANIC: Broken AVD system path")
proc = Path(os.environ["FETCH_PROC"])
emulator = os.getpid()
def end(*_):
    if os.getpid() != emulator:
        stats = Path(os.environ["TMPDIR"], "netsimd")
        stats.mkdir(parents=True, exist_ok=True)
        stats.joinpath("stats.json").touch()
    shutil.rmtree(proc / str(os.getpid()))
    os._exit(0)
signal.signal(signal.SIGTERM, end)
helper = os.fork()
if helper:
    (proc / str(helper)).mkdir()
    (proc / str(helper) / "environ").write_text("HOME=/\0TMPDIR=" + os.environ["TMPDIR"] + "\0")
    own = proc / str(emulator)
    own.mkdir()
    own.joinpath("stat").write_text(f"{emulator} (qemu) S " + " ".join(str(n) for n in range(4, 30)))
    own.joinpath("status").write_text(f"VmRSS:\t{os.environ.get('FAKE_RSS_MB', '4000')}000 kB\n")
    own.joinpath("cmdline").write_text("\0".join(["/sdk/emulator/qemu/qemu-system-x86_64-headless", *sys.argv[1:]]))
else:
    os.setsid()
while True:
    time.sleep(0.05)
"""

FAKE_ADB = r"""#!/usr/bin/env bash
echo "$*" >>"$FAKE_LOG/adb.log"
case "$*" in
    devices) printf 'List of devices attached\n%s\tdevice\n\n' "$FAKE_PHONE"; exit ;;
    start-server) exit ;;
esac
shift 2
case "$*" in
    "emu avd name")
        # Nobody answers at the port unless the emulator is there.
        compgen -G "$FETCH_PROC/*/cmdline" >/dev/null || { echo "error: could not connect to TCP port"; exit 1; }
        name=$(sed -n 's/.*-avd \([^ ]*\).*/\1/p' "$FAKE_LOG/emulator.log" | tail -1)
        printf '%s\r\nOK\r\n' "${FAKE_AVD_NAME:-$name}"
        ;;
    "shell getprop sys.boot_completed") echo 1 ;;
    # What was installed, by what the build wrote.
    "install "*) cat "${!#}" >>"$FAKE_LOG/installed.log" ;;
    "shell pm path "*) echo "package:/data/app/${FAKE_REPLACED:+$RANDOM$RANDOM}/base.apk" ;;
    "shell dumpsys connectivity") echo "Active default network: none" ;;
    # A dialog that is there until its app is stopped.
    "shell dumpsys window windows") [[ -e $FAKE_LOG/stopped ]] || echo "  Window{1 u0 Application Not Responding: com.example.launcher}" ;;
    # What the last test had open, for as many more looks as the file has lines. Other apps' tasks stay.
    "shell dumpsys activity activities")
        cat <<'END'
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #0 (activities from top to bottom):
  * Task{a1b2c3d #2 type=home A=10101:com.example.launcher}
    * Hist  #0: ActivityRecord{1234567 u0 com.example.launcher/.Home t2}
END
        if [[ -s $FAKE_LOG/leftover ]]; then
            sed -i 1d "$FAKE_LOG/leftover"
            cat <<'END'
  * Task{53d587a #16 type=standard A=10216:org.iloni.fetch.dev}
    * Hist  #1: ActivityRecord{9b6e72f u0 com.android.intentresolver/.ChooserActivityLauncher t16 f}
END
        fi
        ;;
    "shell am force-stop com.example.launcher") touch "$FAKE_LOG/stopped" ;;
    *"-e log true"*)
        if [[ -n ${FAKE_TEST_GATE:-} ]]; then
            touch "$FAKE_TEST_GATE.reached"
            until [[ -e $FAKE_TEST_GATE ]]; do sleep 0.02; done
        fi
        for test in one two; do
            printf 'INSTRUMENTATION_STATUS: class=org.iloni.fetch.e2e.PageTest\nINSTRUMENTATION_STATUS: test=%s\n' "$test"
            echo "INSTRUMENTATION_STATUS_CODE: 1"
        done
        ;;
    *"am instrument"*)
        [[ -z ${FAKE_TEST_HANGS:-} ]] || { touch "$FAKE_LOG/testing"; sleep 60; }
        [[ $* == *"#two'"* && -n ${FAKE_TWO:-} ]] && { cat "$FAKE_TWO"; exit; }
        for code in 1 0; do
            printf 'INSTRUMENTATION_STATUS: test=x\nINSTRUMENTATION_STATUS_CODE: %s\n' "$code"
        done
        echo "INSTRUMENTATION_CODE: -1"
        ;;
esac
"""

FAKE_GRADLEW = r"""#!/usr/bin/env bash
shift 2
echo "${ANDROID_SERIAL:-none} $*" >>"$FAKE_LOG/gradle.log"
if [[ -n ${FAKE_BUILD_GATE:-} ]]; then
    touch "$FAKE_BUILD_GATE.reached"
    until [[ -e $FAKE_BUILD_GATE ]]; do sleep 0.02; done
fi
[[ -z ${FAKE_BUILD_FAILS:-} ]] || exit 1
root=$(cd "$(dirname "$0")" && pwd)
for kind in dev/debug androidTest/dev/debug; do
    out=$root/app/build/outputs/apk/$kind
    mkdir -p "$out"
    id=${FAKE_APPLICATION_ID:-org.iloni.fetch.dev}
    echo "{\"applicationId\": \"$id\", \"elements\": [{\"outputFile\": \"app.apk\"}]}" >"$out/output-metadata.json"
    echo "$kind ${FAKE_BUILD:-}" >"$out/app.apk"
done
"""

FAILED_TEST = """INSTRUMENTATION_STATUS: test=two
INSTRUMENTATION_STATUS_CODE: 1
INSTRUMENTATION_STATUS: stack=java.lang.AssertionError: the page is black
	at org.iloni.fetch.e2e.PageTest.two(PageTest.kt:22)
INSTRUMENTATION_STATUS: test=two
INSTRUMENTATION_STATUS_CODE: -2
INSTRUMENTATION_CODE: -1
"""

CRASHED_TEST = """INSTRUMENTATION_STATUS: test=two
INSTRUMENTATION_STATUS_CODE: 1
INSTRUMENTATION_RESULT: shortMsg=Process crashed.
INSTRUMENTATION_CODE: 0
"""


@unittest.skipUnless(HAS_JAVA and HAS_FLOCK, "dev.sh e2e needs a JDK and flock")
class EndToEndTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.repo = self.tmp / "repo"
        (self.repo / "scripts").mkdir(parents=True)
        for name in ("dev.sh", "e2e.py", "build-memory.py"):
            shutil.copy2(SCRIPTS / name, self.repo / "scripts" / name)
        self.executable(self.repo / "gradlew", FAKE_GRADLEW)
        subprocess.run(["git", "init", "-q", str(self.repo)], check=True)
        sdk = self.tmp / "sdk"
        self.executable(sdk / "emulator/emulator", FAKE_EMULATOR)
        self.executable(sdk / "platform-tools/adb", FAKE_ADB)
        (sdk / "system-images/android-36/google_apis/x86_64").mkdir(parents=True)
        # An adb found on PATH instead of the SDK's would be a way around every check below.
        self.executable(self.tmp / "bin/adb", '#!/usr/bin/env bash\necho "PATH $*" >>"$FAKE_LOG/adb.log"\n')
        self.proc = self.tmp / "proc"
        self.proc.mkdir()
        (self.proc / "meminfo").write_text("MemAvailable:   20000000 kB\n")
        (self.tmp / "kvm").touch()
        self.cache = self.tmp / "cache"
        self.turn = self.tmp / "turn"
        self.env = {
            **os.environ,
            "PATH": f"{self.tmp / 'bin'}{os.pathsep}{os.environ['PATH']}",
            "ANDROID_HOME": str(sdk),
            # What a shell set up for `dev.sh android` may have exported.
            "ANDROID_SERIAL": PHONE,
            "XDG_CACHE_HOME": str(self.cache),
            "DEV_TURN_DIR": str(self.turn),
            "FETCH_TEST_SLOTS": "1",
            "FETCH_PROC": str(self.proc),
            "FETCH_E2E_KVM": str(self.tmp / "kvm"),
            "FETCH_LOOK": "0.1",
            "FAKE_LOG": str(self.tmp),
            "FAKE_PHONE": PHONE,
        }
        for name in ("FETCH_E2E_IMAGE", "FETCH_E2E_GPU", "FETCH_BUILD_MEMORY_MB", "GITHUB_ACTIONS"):
            self.env.pop(name, None)
        self.addCleanup(self.end_emulators)

    @staticmethod
    def executable(path: Path, text: str):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        path.chmod(0o755)

    def end_emulators(self):
        for pid in self.processes():
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass

    def processes(self) -> list[int]:
        """The emulators running, and their helpers."""
        return [int(path.name) for path in self.proc.iterdir() if path.name.isdigit()]

    def e2e(self, *args: str, **env: str) -> subprocess.CompletedProcess:
        command = [str(self.repo / "scripts/dev.sh"), "e2e", *args]
        return subprocess.run(command, env={**self.env, **env}, capture_output=True, text=True, timeout=30)

    def log(self, name: str) -> list[str]:
        path = self.tmp / name
        return path.read_text().splitlines() if path.exists() else []

    def assert_only_the_emulator_was_touched(self):
        serials = {line.split(" ")[1] for line in self.log("adb.log") if line.startswith("-s ")}
        for line in self.log("adb.log"):
            if line not in ("devices", "start-server"):
                self.assertRegex(line, r"^-s emulator-55\d\d ")
        self.assertLessEqual(len(serials), 1)
        for line in self.log("gradle.log"):
            serial, *arguments = line.split(" ")
            self.assertEqual(serial, "emulator-none")
            tasks = [argument for argument in arguments if not argument.startswith("-")]
            self.assertTrue(tasks and all(task.startswith(":app:assembleDevDebug") for task in tasks), tasks)
        # The next run may well get another port.
        for name in ("adb.log", "gradle.log"):
            (self.tmp / name).unlink(missing_ok=True)

    def assert_nothing_is_left(self):
        self.assertEqual(self.processes(), [])
        self.assertFalse((self.cache / "fetch-e2e").exists())
        for lock in [*self.turn.glob("*.lock"), *(self.repo / ".git").glob("fetch-*.lock")]:
            self.assertEqual(subprocess.run(["flock", "-n", str(lock), "true"]).returncode, 0, f"{lock.name} is held")

    def test_a_run_touches_only_its_own_emulator_and_leaves_nothing(self):
        result = self.e2e()

        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("2 of 2 passed.", result.stdout)
        self.assertEqual(sum(" install " in line for line in self.log("adb.log")), 2)
        self.assertEqual(sum("pm clear org.iloni.fetch.dev" in line for line in self.log("adb.log")), 2)
        self.assert_only_the_emulator_was_touched()
        self.assert_nothing_is_left()

    def test_a_test_starts_once_nothing_of_the_one_before_is_left(self):
        (self.tmp / "leftover").write_text("look\n" * 3)
        result = self.e2e("one")

        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertRegex(result.stdout, r"Waited \d+\.\d s for what the test before had open to close\.")
        sent = self.log("adb.log")
        cleared, started = (next(i for i, line in enumerate(sent) if part in line) for part in ("pm clear", "-e class"))
        self.assertEqual(sum("dumpsys activity activities" in line for line in sent[cleared:started]), 4)

        self.assertNotIn("Waited", self.e2e("one").stdout)

    def test_a_test_whose_predecessor_stays_open_is_not_started_and_says_why(self):
        script = self.repo / "scripts/e2e.py"
        text = script.read_text()
        self.assertIn("\nCLEANUP_TIMEOUT = 60\n", text)
        script.write_text(text.replace("\nCLEANUP_TIMEOUT = 60\n", "\nCLEANUP_TIMEOUT = 1\n"))
        (self.tmp / "leftover").write_text("look\n" * 1000)
        result = self.e2e("one")

        self.assertEqual(result.returncode, 1)
        self.assertIn("0 of 1 passed.", result.stdout)
        self.assertIn("Not started: after 1 s Android still had this of the test before:", result.stdout)
        self.assertIn("com.android.intentresolver/.ChooserActivityLauncher", result.stdout)
        self.assertNotIn("com.example.launcher", result.stdout)
        self.assertFalse(any("-e class" in line for line in self.log("adb.log")))
        self.assertTrue((self.repo / "app/build/reports/e2e/PageTest.one/logcat.txt").exists())
        self.assert_nothing_is_left()

    def test_a_filter_picks_tests_and_must_match_one(self):
        self.assertIn("1 of 1 passed.", self.e2e("pagetest#TWO").stdout)
        result = self.e2e("nothing")
        self.assertEqual(result.returncode, 1)
        self.assertIn("No test matches 'nothing'", result.stderr)
        self.assertIn("org.iloni.fetch.e2e.PageTest#one", result.stderr)
        self.assert_nothing_is_left()

    def test_a_failure_and_a_crash_fail_the_run_and_leave_evidence(self):
        for output, told in ((FAILED_TEST, "the page is black"), (CRASHED_TEST, "Process crashed."), ("", "did not finish")):
            with self.subTest(told):
                (self.tmp / "two").write_text(output)
                result = self.e2e(FAKE_TWO=str(self.tmp / "two"))
                self.assertEqual(result.returncode, 1)
                self.assertIn(told, result.stdout)
                self.assertIn("1 of 2 passed.", result.stdout)
                reports = self.repo / "app/build/reports/e2e"
                self.assertTrue((reports / "PageTest.two/logcat.txt").exists())
                self.assertIn('failures="1"', (reports / "results.xml").read_text())
                self.assert_only_the_emulator_was_touched()
                self.assert_nothing_is_left()

    def test_a_serial_that_turns_out_to_be_another_emulator_is_left_alone(self):
        result = self.e2e(FAKE_AVD_NAME="somebody-elses")

        self.assertEqual(result.returncode, 1)
        self.assertIn("is another emulator (somebody-elses); not touching it.", result.stderr)
        sent = {line.split(" ", 2)[2] for line in self.log("adb.log") if line.startswith("-s ")}
        self.assertEqual(sent, {"emu avd name"})
        self.assert_nothing_is_left()

    def test_a_build_of_another_channel_is_never_installed(self):
        result = self.e2e(FAKE_APPLICATION_ID="org.iloni.fetch")

        self.assertEqual(result.returncode, 1)
        self.assertIn("Refusing to install org.iloni.fetch:", result.stderr)
        self.assertFalse(any(" install " in line for line in self.log("adb.log")))

    def test_a_run_whose_app_is_replaced_says_so(self):
        result = self.e2e(FAKE_REPLACED="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("Something else installed org.iloni.fetch.dev on emulator-55", result.stderr)
        self.assert_nothing_is_left()

    def test_a_failed_build_or_emulator_ends_the_run(self):
        for env, told in (("FAKE_BUILD_FAILS", "The build failed."), ("FAKE_EMULATOR_DIES", "Broken AVD system path")):
            with self.subTest(env):
                result = self.e2e(**{env: "1"})
                self.assertEqual(result.returncode, 1)
                self.assertIn(told, result.stderr)
                self.assert_nothing_is_left()

    def test_a_host_without_kvm_is_told_so_before_any_waiting(self):
        (self.tmp / "kvm").unlink()
        result = self.e2e()
        self.assertEqual(result.returncode, 1)
        self.assertIn("The emulator needs KVM:", result.stderr)
        self.assertFalse(self.turn.exists())
        self.assertEqual(self.log("adb.log"), [])

    def test_too_little_memory_starts_nothing_until_there_is_more(self):
        (self.proc / "meminfo").write_text("MemAvailable:   9000000 kB\n")
        process = self.start()
        output = self.tmp / "output.log"
        self.wait_until(lambda: "This e2e would have 8.6 of 14.0 GB:" in output.read_text(), "it waits")
        self.assertEqual((self.log("emulator.log"), self.log("gradle.log")), ([], []))
        self.assertFalse((self.turn / "slot-1.lock").exists())

        (self.proc / "meminfo").write_text("MemAvailable:   20000000 kB\n")
        self.assertEqual(process.wait(timeout=30), 0, output.read_text())
        self.assert_nothing_is_left()

    def held(self) -> set[str]:
        locks = [*self.turn.glob("*.lock"), *(self.repo / ".git").glob("fetch-*.lock")]
        return {lock.name for lock in locks if subprocess.run(["flock", "-n", str(lock), "true"]).returncode}

    def test_builds_have_everything_they_need_while_a_test_runs(self):
        process = self.start(FAKE_TEST_HANGS="1")
        self.wait_until(lambda: (self.tmp / "testing").exists(), "a test runs")
        self.assertEqual(self.held(), {"fetch-emulator.lock", "slot-emulator.lock", "fetch-e2e.lock"})
        self.assertRegex((self.turn / "slot-emulator.lock").read_text(), rf"^e2e \(built\) in {self.repo} since \d\d:\d\d$")
        os.killpg(process.pid, signal.SIGTERM)
        process.wait(timeout=30)

    def test_on_github_the_emulator_boots_while_the_app_builds(self):
        gate = self.tmp / "gate"
        process = self.start(GITHUB_ACTIONS="true", FAKE_BUILD_GATE=str(gate))
        self.wait_until(lambda: "The emulator is up" in (self.tmp / "output.log").read_text(), "it boots")
        self.assertTrue(self.tmp.joinpath("gate.reached").exists())
        self.assertEqual(self.log("installed.log"), [])
        gate.touch()
        self.assertEqual(process.wait(timeout=30), 0, (self.tmp / "output.log").read_text())
        self.assert_only_the_emulator_was_touched()
        self.assert_nothing_is_left()

    def test_elsewhere_no_emulator_starts_before_the_app_is_built(self):
        gate = self.tmp / "gate"
        process = self.start(FAKE_BUILD_GATE=str(gate))
        self.wait_until(lambda: self.tmp.joinpath("gate.reached").exists(), "it builds")
        self.assertEqual(self.held() & {"fetch-emulator.lock", "slot-emulator.lock"}, set())
        gate.touch()
        self.assertEqual(process.wait(timeout=30), 0)
        output = (self.tmp / "output.log").read_text()
        self.assertLess(output.index("Built after "), output.index("Starting an emulator"))

    def test_a_failed_build_leaves_a_kept_emulator_alone(self):
        self.assertEqual(self.e2e("--keep").returncode, 0)
        kept = sorted(self.processes())
        self.assertIn("The build failed.", self.e2e("--keep", FAKE_BUILD_FAILS="1").stderr)
        self.assertEqual(sorted(self.processes()), kept)
        self.assertIn("Using the emulator kept by an earlier run", self.e2e().stdout)
        self.assert_nothing_is_left()

    def test_an_interrupted_run_cleans_up(self):
        for sent in (signal.SIGINT, signal.SIGTERM):
            with self.subTest(sent.name):
                (self.tmp / "testing").unlink(missing_ok=True)
                process = self.start(FAKE_TEST_HANGS="1")
                self.wait_until(lambda: (self.tmp / "testing").exists(), "a test runs")
                os.killpg(process.pid, sent)
                self.assertNotEqual(process.wait(timeout=30), 0)
                self.assert_nothing_is_left()

    def test_a_kept_emulator_is_used_again_and_stopped_on_request(self):
        self.assertEqual(self.e2e("--keep").returncode, 0)
        kept = sorted(self.processes())
        self.assertEqual(len(kept), 2)

        result = self.e2e("--keep", "one")
        self.assertIn("Using the emulator kept by an earlier run", result.stdout)
        self.assertEqual(sorted(self.processes()), kept)
        self.assertEqual(len(self.log("emulator.log")), 1)

        self.assertIn("Stopped the emulator.", self.e2e("--stop").stdout)
        self.assertIn("No emulator of this checkout is running.", self.e2e("--stop").stdout)
        self.assert_only_the_emulator_was_touched()
        self.assert_nothing_is_left()

    def test_an_emulator_that_has_grown_too_large_is_replaced(self):
        self.assertEqual(self.e2e("--keep", "--repeat", "2").returncode, 0)
        self.assertEqual(len(self.log("emulator.log")), 1)
        self.e2e("--stop")

        result = self.e2e("--keep", "--repeat", "2", FAKE_RSS_MB="6000")
        self.assertIn("4 of 4 passed.", result.stdout)
        self.assertEqual(len(self.log("emulator.log")), 3)

        self.assertIn("kept by an earlier run has grown too large", self.e2e().stdout)
        self.assertEqual(len(self.log("emulator.log")), 4)
        self.assert_nothing_is_left()

    def test_a_run_that_waits_for_another_emulator_holds_up_no_build(self):
        other = self.proc / "4000000"
        other.mkdir()
        (other / "stat").write_text("4000000 (qemu) S " + " ".join(str(n) for n in range(4, 30)))
        (other / "cmdline").write_text("/sdk/emulator/qemu/qemu-system-x86_64-headless\0-avd\0by-hand\0")

        process = self.start()
        output = self.tmp / "output.log"
        self.wait_until(lambda: "Waiting for another emulator to stop (by-hand" in output.read_text(), "it waits")
        # The turn itself it has only for the moments when it looks.
        self.assertEqual(self.held() - {"fetch-emulator.lock"}, {"fetch-emulator-queue.lock", "fetch-e2e.lock"})
        self.assertEqual(self.log("emulator.log"), [])

        shutil.rmtree(other)
        self.assertEqual(process.wait(timeout=30), 0, output.read_text())
        self.assert_nothing_is_left()

    def test_bad_arguments_and_help_start_nothing(self):
        self.assertEqual(self.e2e("--repeat", "0").returncode, 2)
        self.assertEqual(self.e2e("--nonsense").returncode, 2)
        self.assertIn("--keep", self.e2e("--help").stdout)
        self.assertIn("e2e [--keep] [--repeat <n>] [filter]", subprocess.run(
            [str(self.repo / "scripts/dev.sh"), "help"], env=self.env, capture_output=True, text=True).stdout)
        self.assertEqual(self.log("adb.log"), [])

    def start(self, **env: str) -> subprocess.Popen:
        with (self.tmp / "output.log").open("w") as output:
            process = subprocess.Popen(
                [str(self.repo / "scripts/dev.sh"), "e2e"],
                env={**self.env, **env},
                stdin=subprocess.DEVNULL,
                stdout=output,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )
        self.addCleanup(self.kill, process)
        return process

    @staticmethod
    def kill(process: subprocess.Popen):
        if process.poll() is None:
            os.killpg(process.pid, signal.SIGKILL)
            process.wait()

    def wait_until(self, condition, what: str):
        deadline = time.monotonic() + 20
        while not condition():
            if time.monotonic() > deadline:
                self.fail(f"timed out: {what}\n{(self.tmp / 'output.log').read_text()}")
            time.sleep(0.02)


if __name__ == "__main__":
    unittest.main()
