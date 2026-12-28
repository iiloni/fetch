"""Tests for `./scripts/dev.sh e2e` against a fake SDK, Gradle wrapper and process list.

What matters most is what it must never do: a phone with the owner's own Fetch Dev is often
connected, so no command may reach anything but the emulator the run started. The fakes log
every call, with a phone listed beside the emulator. Nothing here starts a real emulator, talks
to the real adb or takes a turn in the real queue.
"""

import importlib.util
import json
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
name = sys.argv[sys.argv.index("-avd") + 1]
shutil.copy(Path(os.environ["ANDROID_AVD_HOME"], f"{name}.avd", "config.ini"), os.environ["FAKE_LOG"])
for left in ("restarted", "silent", "ended", "root"):
    Path(os.environ["FAKE_LOG"], left).unlink(missing_ok=True)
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
    if helper and Path(os.environ["FAKE_LOG"], "ended").exists():
        end()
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
    # The kernel that runs, which is another one once Android has restarted.
    "shell cat /proc/sys/kernel/random/boot_id")
        [[ ! -e $FAKE_LOG/silent && ! -e $FAKE_LOG/ended ]] || { echo "error: device offline"; exit 1; }
        if [[ -e $FAKE_LOG/restarted ]]; then echo 22222222-2222-2222-2222-222222222222
        else echo 11111111-1111-1111-1111-111111111111; fi
        ;;
    root) touch "$FAKE_LOG/root" ;;
    "shell id -u") [[ -e $FAKE_LOG/root ]] && echo 0 || echo 2000 ;;
    "shell ls /sys/fs/pstore") [[ ! -e $FAKE_LOG/root || -n ${FAKE_NO_WORDS:-} ]] || echo console-ramoops-0 ;;
    "exec-out cat /sys/fs/pstore/console-ramoops-0")
        [[ -z ${FAKE_NO_PANIC:-} ]] || { echo '[  154.378134] sysrq: Resetting'; exit; }
        [[ -z ${FAKE_OOPS:-} ]] || echo '<1>[   98.660000] BUG: kernel NULL pointer dereference, address: 0000000000000008'
        printf '%s\n' '[   98.662702] sysrq: Trigger a crash' '[   98.663359] Kernel panic - not syncing: sysrq triggered crash' '[   98.677724] Call Trace:'
        ;;
    "shell for name in sys.boot.reason "*) printf 'ro.boot.bootreason: kernel_panic\nsys.boot.reason: kernel_panic\n' ;;
    # What was installed, by what the build wrote.
    "install "*)
        if [[ -n ${FAKE_LOST_INSTALLING:-} ]]; then touch "$FAKE_LOG/restarted"; echo "error: closed"; exit 1; fi
        cat "${!#}" >>"$FAKE_LOG/installed.log" ;;
    "shell cmd package compile "*) echo "${FAKE_COMPILED:-Success}" ;;
    # Before the second test begins.
    "logcat -c") [[ -z ${FAKE_LOST_BETWEEN:-} ]] || echo >>"$FAKE_LOG/cleared"
        if [[ -n ${FAKE_LOST_BETWEEN:-} && $(wc -l <"$FAKE_LOG/cleared") == 2 ]]; then touch "$FAKE_LOG/restarted" "$FAKE_LOG/fails-once"; fi
        ;;
    "shell wm size reset") [[ ! -e $FAKE_LOG/fails-once ]] || { rm "$FAKE_LOG/fails-once"; echo "error: closed"; exit 1; } ;;
    # Once a test is over.
    "shell am force-stop org.iloni.fetch.dev")
        [[ -z ${FAKE_LOST_AFTER:-} || -e $FAKE_LOG/lost-after ]] || { touch "$FAKE_LOG/lost-after" "$FAKE_LOG/restarted"; echo "error: closed"; exit 1; }
        ;;
    "shell pm path "*) echo "package:/data/app/${FAKE_REPLACED:+$RANDOM$RANDOM}/base.apk" ;;
    "shell cmd connectivity airplane-mode "*) mode=${!#}; echo "${mode##* }" >"$FAKE_LOG/airplane-mode" ;;
    "shell dumpsys connectivity")
        [[ $(<"$FAKE_LOG/airplane-mode") == enable ]] && echo "Active default network: none" || echo "Active default network: 100"
        ;;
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
        for test in ${FAKE_TESTS:-one two}; do
            printf 'INSTRUMENTATION_STATUS: class=org.iloni.fetch.e2e.PageTest\nINSTRUMENTATION_STATUS: test=%s\n' "$test"
            echo "INSTRUMENTATION_STATUS_CODE: 1"
        done
        for step in ${FAKE_STEPS:-}; do
            printf 'INSTRUMENTATION_STATUS: class=org.iloni.fetch.e2e.UBlockUpgradeTest\nINSTRUMENTATION_STATUS: test=%s\n' "$step"
            echo "INSTRUMENTATION_STATUS_CODE: 1"
        done
        ;;
    *"am instrument"*)
        # Android restarts during these tests, each as often as it is named.
        if [[ -s $FAKE_LOG/crashes ]]; then
            for name in $(<"$FAKE_LOG/crashes"); do
                [[ $* == *"#$name'"* ]] || continue
                sed -i "0,/^$name\$/{/^$name\$/d}" "$FAKE_LOG/crashes"
                touch "$FAKE_LOG/${FAKE_LOSS:-restarted}"
                printf 'INSTRUMENTATION_STATUS: test=%s\nINSTRUMENTATION_STATUS_CODE: 1\n' "$name"
                printf 'INSTRUMENTATION_STATUS: step=[0,1200,"open"]\nINSTRUMENTATION_STATUS_CODE: 90\n'
                exit 255
            done
        fi
        [[ -z ${FAKE_TEST_HANGS:-} ]] || { touch "$FAKE_LOG/testing"; sleep 60; }
        if [[ $* == *"#two'"* && -n ${FAKE_TWO:-} && ! -e $FAKE_LOG/failed-once ]]; then
            [[ -z ${FAKE_TWO_FAILS_ONCE:-} ]] || touch "$FAKE_LOG/failed-once"
            cat "$FAKE_TWO"
            exit
        fi
        [[ -n ${FAKE_FAILING:-} && $* == *"#$FAKE_FAILING'"* ]] && { cat "$FAKE_LOG/two"; exit; }
        printf 'INSTRUMENTATION_STATUS: test=x\nINSTRUMENTATION_STATUS_CODE: 1\n'
        for step in '[0,1200,"open"]' '[1210,30,"touch"]' '[1300,2'; do
            printf 'INSTRUMENTATION_STATUS: step=%s\nINSTRUMENTATION_STATUS_CODE: 90\n' "$step"
        done
        printf 'INSTRUMENTATION_STATUS: test=x\nINSTRUMENTATION_STATUS_CODE: 0\n'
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
for kind in app/dev app/androidTest/dev linkapps/owner linkapps/browser; do
    out=$root/${kind%%/*}/build/outputs/apk/${kind#*/}/debug
    mkdir -p "$out"
    id=${FAKE_APPLICATION_ID:-org.iloni.fetch.dev}
    echo "{\"applicationId\": \"$id\", \"elements\": [{\"outputFile\": \"app.apk\"}]}" >"$out/output-metadata.json"
    echo "$kind ${FAKE_BUILD:-}" >"$out/app.apk"
done
"""

FAKE_SDKMANAGER = r"""#!/usr/bin/env bash
echo "$*" >>"$FAKE_LOG/sdkmanager.log"
until [[ -e $FAKE_INSTALL_GATE ]]; do sleep 0.02; done
[[ -z ${FAKE_INSTALL_FAILS:-} ]] || { printf '[==  ] 10%%\rWarning: no such package\n'; exit "$FAKE_INSTALL_FAILS"; }
mv "$FAKE_LOG/new-emulator" "$ANDROID_HOME/emulator"
mkdir -p "$ANDROID_HOME/system-images/android-36/google_apis/x86_64"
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


def load_script():
    spec = importlib.util.spec_from_file_location("e2e", SCRIPTS / "e2e.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


@unittest.skipUnless(HAS_JAVA and HAS_FLOCK, "dev.sh e2e needs a JDK and flock")
class EndToEndTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.repo = self.tmp / "repo"
        (self.repo / "scripts").mkdir(parents=True)
        for name in ("dev.sh", "e2e.py", "build-memory.py", "memory-limit.py"):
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
            # Only test_memory_limit.py asks systemd for anything.
            "FETCH_MEMORY_LIMIT_MB": "0",
            "FETCH_TEST_SLOTS": "1",
            "FETCH_PROC": str(self.proc),
            "FETCH_E2E_KVM": str(self.tmp / "kvm"),
            "FETCH_LOOK": "0.1",
            "FAKE_LOG": str(self.tmp),
            "FAKE_PHONE": PHONE,
        }
        for name in ("FETCH_E2E_IMAGE", "FETCH_E2E_GPU", "FETCH_E2E_REPEATS", "FETCH_BUILD_MEMORY_MB", "GITHUB_ACTIONS"):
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
            assembles = (":app:assembleDevDebug", ":linkapps:assembleDebug")
            self.assertTrue(tasks and all(task.startswith(assembles) for task in tasks), tasks)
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
        self.assertEqual(sum(" install " in line for line in self.log("adb.log")), 4)
        self.assertEqual(sum("pm clear org.iloni.fetch.dev" in line for line in self.log("adb.log")), 2)
        self.assertEqual(sum("waitForActivitiesToComplete false" in line for line in self.log("adb.log")), 2)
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

    def limited(self):
        """Has every emulator hold 4 GB of its 9 once it is up, and 1 GB more with each look before a test."""
        with (self.repo / "scripts/memory-limit.py").open("a") as script:
            script.write(
                "\nstate = {}\n"
                "def left_mb(self):\n"
                "    state[id(self)] = state.get(id(self), 6 * 1024) - 1024\n"
                "    state['keep'] = state.get('keep', []) + [self]\n"
                "    return state[id(self)]\n"
                "Limit.left_mb = left_mb\n"
            )

    REPLACED = "The emulator has grown to within 2.0 GB of its memory limit"

    def test_an_emulator_near_its_limit_is_replaced_between_two_tests(self):
        self.limited()
        tests = [f"t{number}" for number in range(9)]
        result = self.e2e(FAKE_TESTS=" ".join(tests))

        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("9 of 9 passed.", result.stdout)
        # Every test once and in order, with a new emulator before the fifth and the ninth.
        told = [line for line in result.stdout.splitlines() if line.startswith(("  passed", "The emulator has grown"))]
        self.assertEqual([number for number, line in enumerate(told) if line.startswith(self.REPLACED)], [4, 9])
        ran = [line.split("#")[1].split()[0] for line in told if "#" in line]
        self.assertEqual(ran, tests)
        self.assertEqual(len(self.log("emulator.log")), 3)
        # Each with the same APKs, set up in the same way.
        installed = self.log("installed.log")
        self.assertEqual((len(installed), installed[4:8], installed[8:]), (12, installed[:4], installed[:4]))
        self.assertEqual(sum("airplane-mode enable" in line for line in self.log("adb.log")), 3)
        self.assert_nothing_is_left()

    def test_replacing_goes_with_rounds_repeats_and_keep(self):
        self.limited()
        self.addCleanup(self.e2e, "--stop")
        result = self.e2e("--repeat", "3", "--keep")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("6 of 6 passed.", result.stdout)
        self.assertEqual(result.stdout.count(self.REPLACED), 1)
        self.assertIn("is kept for the next run", result.stdout)
        self.assertIn("Using the emulator kept by an earlier run", self.e2e("one").stdout)
        self.assertEqual(len(self.log("emulator.log")), 2)

        (self.tmp / "two").write_text(FAILED_TEST)
        result = self.e2e("two", "--repeat-failed", "5", FAKE_TWO=str(self.tmp / "two"), FAKE_TWO_FAILS_ONCE="1")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(result.stdout.count(self.REPLACED), 1)
        self.assertIn("passed every time, so it is flaky", result.stdout)
        self.assert_nothing_is_left()

    def test_without_a_limit_no_emulator_is_replaced_between_two_tests(self):
        for env in ({}, {"GITHUB_ACTIONS": "true", "FETCH_MEMORY_LIMIT_MB": "8192"}):
            with self.subTest(env):
                (self.tmp / "emulator.log").unlink(missing_ok=True)
                result = self.e2e(FAKE_TESTS="a b c d e f g", FAKE_RSS_MB="9000", **env)
                self.assertIn("7 of 7 passed.", result.stdout, result.stderr)
                self.assertEqual(len(self.log("emulator.log")), 1)

    def test_a_filter_picks_tests_and_must_match_one(self):
        self.assertIn("1 of 1 passed.", self.e2e("pagetest#TWO").stdout)
        result = self.e2e("nothing")
        self.assertEqual(result.returncode, 1)
        self.assertIn("No test matches 'nothing'", result.stderr)
        self.assertIn("org.iloni.fetch.e2e.PageTest#one", result.stderr)
        self.assert_nothing_is_left()

    def test_several_names_run_once_per_repeat_and_nothing_else(self):
        result = self.e2e("--repeat", "2", "#one, three,PageTest#o", FAKE_TESTS="one two three")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        ran = [line.split()[1] for line in result.stdout.splitlines() if line.startswith("  passed  ")]
        self.assertEqual(ran, ["PageTest#one", "PageTest#three"] * 2)

    def test_a_name_that_matches_nothing_fails_before_any_waiting(self):
        self.sources("one", "two")
        for arguments in (["one,tow"], ["--shard", "4/4", "one,tow"]):
            with self.subTest(arguments):
                result = self.e2e(*arguments)
                self.assertEqual(result.returncode, 1)
                self.assertIn("No test matches 'tow'. The sources have:", result.stderr)
                self.assertFalse(self.turn.exists())
                self.assertEqual((self.log("gradle.log"), self.log("emulator.log")), ([], []))

    def test_a_filter_that_looks_like_an_option_is_no_quiet_pass(self):
        self.sources("one", "two")
        for name in ("--help", "-h", "--stop"):
            with self.subTest(name):
                result = self.e2e("--shard", "1/4", "--", name)
                self.assertEqual(result.returncode, 1)
                self.assertIn(f"No test matches '{name}'", result.stderr)
        self.assertIn("1 of 1 passed.", self.e2e("--", "one").stdout)
        self.assertIn("2 of 2 passed.", self.e2e("--").stdout)

    def sources(self, *tests: str):
        """Has the checkout's sources name these tests of PageTest."""
        source = self.repo / "app/src/androidTest/kotlin/PageTest.kt"
        source.parent.mkdir(parents=True, exist_ok=True)
        functions = "".join(f"    @Test\n    fun {test}() {{\n    }}\n" for test in tests)
        source.write_text(f"package org.iloni.fetch.e2e\n\nclass PageTest {{\n{functions}}}\n")

    def test_shards_share_the_tests_that_the_filter_picks(self):
        names = ["one", "two", "three", "four", "five"]
        self.sources(*names)
        ran = []
        for index in (1, 2):
            result = self.e2e("--shard", f"{index}/2", "#t", FAKE_TESTS=" ".join(names))
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            ran += [line.split()[1] for line in result.stdout.splitlines() if line.startswith("  passed  ")]
        self.assertEqual(sorted(ran), ["PageTest#three", "PageTest#two"])

    def test_a_shard_that_several_names_leave_nothing_for_passes(self):
        self.sources("one", "two", "three")
        ran = []
        for index in (1, 2, 3):
            result = self.e2e("--shard", f"{index}/3", "one,two", FAKE_TESTS="one two three")
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            ran += [line.split()[1] for line in result.stdout.splitlines() if line.startswith("  passed  ")]
        self.assertIn("Nothing to do for shard 3 of 3", result.stdout)
        self.assertEqual(ran, ["PageTest#one", "PageTest#two"])

    def test_shards_share_the_repeats(self):
        self.sources("one", "two")
        result = self.e2e("--shard", "2/4", "--repeat", "10", "one")
        self.assertIn("3 of 3 passed.", result.stdout)
        self.assertEqual([line for line in result.stdout.splitlines() if line.startswith("Round")],
                         ["Round 2 of 10", "Round 6 of 10", "Round 10 of 10"])

    def test_a_shard_with_nothing_to_do_passes_without_a_build_or_an_emulator(self):
        self.sources("one", "two")
        result = self.e2e("--shard", "3/4")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("Nothing to do for shard 3 of 4", result.stdout)
        self.assertEqual((self.log("gradle.log"), self.log("emulator.log")), ([], []))
        self.assertIn("1 of 1 passed.", self.e2e("--shard", "2/4").stdout)
        self.assert_nothing_is_left()

    def test_shards_that_wrongly_had_nothing_to_do_fail_the_others(self):
        self.sources("one")
        self.assertIn("Nothing to do", self.e2e("--shard", "2/4").stdout)
        result = self.e2e("--shard", "1/4")
        self.assertEqual(result.returncode, 1)
        self.assertIn("There are 2 tests to run, but only 1 by the sources", result.stderr)

    def test_a_class_with_a_modifier_counts_too(self):
        self.sources("one", "two")
        source = self.repo / "app/src/androidTest/kotlin/PageTest.kt"
        source.write_text(source.read_text().replace("class PageTest", "internal class PageTest"))
        self.assertIn("Nothing to do", self.e2e("--shard", "3/4", "PageTest").stdout)

    def test_sources_that_change_after_the_build_do_not_matter(self):
        self.sources("one", "two")
        gate = self.tmp / "gate"
        process = self.start("--shard", "1/4", FAKE_BUILD_GATE=str(gate))
        self.wait_until(lambda: self.tmp.joinpath("gate.reached").exists(), "it builds")
        self.sources("one")
        gate.touch()
        self.assertEqual(process.wait(timeout=30), 0, (self.tmp / "output.log").read_text())

    def test_a_shard_that_finds_out_late_that_it_has_nothing_to_do_passes(self):
        self.sources("one", "two", "three")
        result = self.e2e("--shard", "3/4")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("Shard 3 of 4 runs 0 of 2.", result.stdout)

    def test_no_match_fails_every_shard(self):
        self.sources("one", "two")
        for index in range(1, 5):
            result = self.e2e("--shard", f"{index}/4", "nothing")
            self.assertEqual(result.returncode, 1)
            self.assertIn("No test matches 'nothing'", result.stderr)

    STEPS = list(load_script().UPGRADE_STEPS)

    def git(self, *args: str):
        identity = ("-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false")
        subprocess.run(["git", "-C", str(self.repo), *identity, *args], check=True, capture_output=True)

    def pin(self, version: str):
        """Commits a pin of uBlock Origin [version]."""
        shutil.copy2(SCRIPTS / "ublock-bump.py", self.repo / "scripts")
        path = self.repo / load_script().PIN
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(
            f'(\n    version = "{version}",\n    fileUrl = "https://addons.mozilla.org/firefox/downloads/file/1/'
            f'ublock_origin-{version}.xpi",\n    sha256 = "{version[-1] * 64}",\n)\n'
        )
        self.git("add", str(path))
        self.git("commit", "-qm", version)

    def upgrade(self, *args: str, **env: str) -> subprocess.CompletedProcess:
        return self.e2e("--ublock-upgrade", *args, **{"FAKE_STEPS": " ".join(self.STEPS), **env})

    def test_the_upgrade_runs_its_steps_in_order_online_from_the_release_before(self):
        self.pin("1.77.4")
        self.pin("1.78.2")
        result = self.upgrade("--shard", "1/1", "--repeat", "2")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("uBlock Origin 1.77.4 to 1.78.2, round 2 of 2", result.stdout)
        self.assertIn("12 of 12 passed.", result.stdout)
        sent = self.log("adb.log")
        started = [line for line in sent if "-e class" in line]
        self.assertEqual([line.split("#")[1].split("'")[0] for line in started], self.STEPS * 2)
        for line in started:
            self.assertIn("-e previousVersion '1.77.4' ", line)
            self.assertIn(f"-e previousSha256 '{'4' * 64}' ", line)
            self.assertNotIn("waitForActivitiesToComplete", line)
        # Cleared before all but the three that go on from the step before.
        events = ["clear" if "pm clear" in line else "run" for line in sent if "pm clear" in line or "-e class" in line]
        self.assertEqual(events, ["clear", "run", "clear", "run", "run", "run", "run", "clear", "run"] * 2)
        self.assertTrue(any("airplane-mode disable" in line for line in sent))
        self.assertFalse(any("airplane-mode enable" in line for line in sent))
        self.assertIn("-dns-server", self.log("emulator.log")[0])
        self.assert_only_the_emulator_was_touched()
        self.assert_nothing_is_left()

    def test_all_other_runs_stay_offline_and_leave_the_upgrade_out(self):
        result = self.e2e(FAKE_STEPS=" ".join(self.STEPS))
        self.assertIn("2 of 2 passed.", result.stdout)
        self.assertTrue(any("airplane-mode enable" in line for line in self.log("adb.log")))
        self.assertFalse(any("airplane-mode disable" in line for line in self.log("adb.log")))
        self.assertNotIn("-dns-server", self.log("emulator.log")[0])

    def test_steps_after_a_failed_one_are_not_run_but_the_fresh_install_is(self):
        self.pin("1.77.4")
        self.pin("1.78.2")
        (self.tmp / "two").write_text(FAILED_TEST)
        result = self.upgrade(FAKE_FAILING="thePreviousReleaseBlocks")
        self.assertEqual(result.returncode, 1)
        self.assertIn("2 of 6 passed.", result.stdout)
        self.assertEqual(result.stdout.count("Not run: it goes on from thePreviousReleaseBlocks, which failed."), 3)
        self.assertIn("passed  aFreshInstallBlocks", result.stdout)
        self.assertTrue((self.repo / "app/build/reports/e2e/UBlockUpgradeTest.thePreviousReleaseBlocks/logcat.txt").exists())
        self.assert_nothing_is_left()

    def test_the_upgrade_starts_from_what_main_has_on_a_branch_that_moves_the_pin(self):
        self.pin("1.76.0")
        self.pin("1.77.4")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        # A bump that was moved on before it was merged: main never had 1.78.0.
        self.pin("1.78.0")
        self.pin("1.78.2")
        self.assertIn("uBlock Origin 1.77.4 to 1.78.2", self.upgrade().stdout)
        # Once merged, it is in the history alone.
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.assertIn("uBlock Origin 1.78.0 to 1.78.2", self.upgrade().stdout)

    def test_an_upgrade_from_nowhere_fails_before_any_waiting(self):
        self.pin("1.78.2")
        result = self.upgrade()
        self.assertEqual(result.returncode, 1)
        self.assertIn("No uBlock Origin older than 1.78.2", result.stderr)
        self.assertFalse(self.turn.exists())
        self.assertEqual((self.log("gradle.log"), self.log("emulator.log")), ([], []))

    def test_a_pin_that_cannot_be_read_is_told_without_a_traceback(self):
        self.pin("1.78.2")
        path = self.repo / load_script().PIN
        path.write_text(path.read_text().replace("ublock_origin-1.78.2", "ublock_origin-1.77.4"))
        result = self.upgrade()
        self.assertEqual(result.returncode, 1)
        self.assertIn("pins 1.78.2 with the file of another version", result.stderr)
        self.assertNotIn("Traceback", result.stderr)

    def test_the_upgrade_does_not_take_up_a_kept_emulator(self):
        self.pin("1.77.4")
        self.pin("1.78.2")
        self.assertEqual(self.e2e("--keep").returncode, 0)
        result = self.upgrade()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("Stopping the emulator kept by an earlier run, which is offline.", result.stdout)
        self.assertEqual(len(self.log("emulator.log")), 2)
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

    def outcome(self) -> dict:
        return json.loads((self.repo / "app/build/reports/e2e/outcome.json").read_text())

    def test_a_test_that_fails_again_is_repeated_and_fails_the_run(self):
        (self.tmp / "two").write_text(FAILED_TEST)
        result = self.e2e("--repeat-failed", "3", FAKE_TWO=str(self.tmp / "two"))
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("PageTest#two: failed again, 3 of 3 times", result.stdout)
        # On an emulator of its own, and only the test that failed.
        self.assertEqual(len(self.log("emulator.log")), 2)
        self.assertEqual(sum("PageTest#one'" in line for line in self.log("adb.log")), 1)
        outcome = self.outcome()
        self.assertEqual((outcome["planned"], outcome["ran"], outcome["finished"]), (2, 2, True))
        (failed,) = outcome["failed"]
        self.assertEqual(failed["test"], "org.iloni.fetch.e2e.PageTest#two")
        self.assertIn("the page is black", failed["error"])
        self.assertEqual(len(failed["repeats"]), 3)
        self.assertTrue(all("the page is black" in error for error in failed["repeats"]))
        self.assertTrue((self.repo / "app/build/reports/e2e/PageTest.two.again.3/logcat.txt").exists())
        self.assert_nothing_is_left()

    def test_a_run_keeps_the_times_of_its_tests_and_their_steps(self):
        self.assertEqual(self.e2e("--repeat", "2").returncode, 0)
        times = self.outcome()["times"]
        self.assertEqual(sorted(times), ["PageTest#one", "PageTest#two"])
        self.assertTrue(all(isinstance(seconds, float) for seconds in times.values()))
        kept = [json.loads(line) for line in (self.repo / "app/build/reports/e2e/steps.jsonl").read_text().splitlines()]
        self.assertEqual([each["test"] for each in kept], ["PageTest#one", "PageTest#two"] * 2)
        self.assertEqual(kept[0]["steps"], [[0, 1200, "open"], [1210, 30, "touch"]])

    def test_a_shard_takes_its_tests_by_the_times_it_is_told(self):
        times = {"PageTest#one": 1, "PageTest#two": 9, "PageTest#three": 1, "PageTest#four": 1}
        environment = {"FAKE_TESTS": "one two three four", "FETCH_E2E_TIMES": json.dumps(times)}
        self.assertIn("runs 1 of 4, shared by the time that 4 of them took before.", self.e2e("--shard", "1/2", **environment).stdout)
        self.assertIn("runs 3 of 4", self.e2e("--shard", "2/2", **environment).stdout)

    def test_a_test_that_passes_every_repeat_is_flaky_and_passes_the_run(self):
        (self.tmp / "two").write_text(FAILED_TEST)
        result = self.e2e("--repeat-failed", "3", FAKE_TWO=str(self.tmp / "two"), FAKE_TWO_FAILS_ONCE="1")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("PageTest#two: passed every time, so it is flaky", result.stdout)
        self.assertEqual(self.outcome()["failed"][0]["repeats"], [None] * 3)
        # What it failed with stays, to find out why.
        self.assertTrue((self.repo / "app/build/reports/e2e/PageTest.two/logcat.txt").exists())

    def test_repeats_that_run_out_of_time_do_not_pass(self):
        (self.tmp / "two").write_text(FAILED_TEST)
        result = self.e2e(
            "--repeat-failed", "3", FAKE_TWO=str(self.tmp / "two"), FAKE_TWO_FAILS_ONCE="1", FETCH_E2E_REPEATS="0"
        )
        self.assertEqual(result.returncode, 1)
        self.assertIn("no time is left", result.stdout)
        self.assertEqual(self.outcome()["failed"][0]["repeats"], [])
        self.assertEqual(self.outcome()["repeatFailed"], 3)

    def test_a_run_that_breaks_off_says_so(self):
        self.assertEqual(self.e2e("--repeat-failed", "3", FAKE_REPLACED="1").returncode, 1)
        self.assertEqual((self.outcome()["ran"], self.outcome()["finished"]), (0, False))

    def crash(self, *tests: str):
        (self.tmp / "crashes").write_text("".join(f"{test}\n" for test in tests))

    def starts(self) -> int:
        return len(self.log("emulator.log"))

    PANIC = "Kernel panic - not syncing: sysrq triggered crash"

    def test_a_test_whose_emulator_restarts_runs_again_on_a_new_one(self):
        self.crash("two")
        result = self.e2e(FAKE_TESTS="one two three", GITHUB_ACTIONS="true")

        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("3 of 3 passed.", result.stdout)
        self.assertEqual(self.starts(), 2)
        # Neither the test before it nor the one after ran twice.
        ran = [line.partition("PageTest#")[2].partition("'")[0] for line in self.log("adb.log") if "-e class" in line]
        self.assertEqual(ran, ["one", "two", "two", "three"])
        # It says so where it happens, and at the end.
        self.assertIn("LOST the emulator during PageTest#two. Android restarted by itself.", result.stdout)
        self.assertIn(f"Lost 1 emulator in this run:\n  during PageTest#two: Android restarted by itself. {self.PANIC}", result.stdout)
        self.assertIn(f"::warning title=Lost 1 emulator::during PageTest#two: {self.PANIC}", result.stdout)
        lost = {"when": "during PageTest#two", "test": "PageTest#two", "what": "Android restarted by itself.", "cause": self.PANIC}
        outcome = self.outcome()
        self.assertEqual((outcome["lost"], outcome["failed"], outcome["ran"], outcome["finished"]), ([lost], [], 3, True))
        # Its time is that of the run that passed, and it has one line of steps.
        self.assertEqual(set(outcome["times"]), {"PageTest#one", "PageTest#two", "PageTest#three"})
        kept = [json.loads(line) for line in (self.repo / "app/build/reports/e2e/steps.jsonl").read_text().splitlines()]
        self.assertEqual([(line["test"], line["passed"]) for line in kept], [(f"PageTest#{name}", True) for name in ("one", "two", "three")])
        folder = self.repo / "app/build/reports/e2e/lost-emulator.1"
        self.assertIn(self.PANIC, (folder / "console-ramoops-0.txt").read_text())
        self.assertIn("kernel_panic", (folder / "boot-reason.txt").read_text())
        self.assertIn('step=[0,1200,"open"]', (folder / "instrumentation.txt").read_text())
        self.assertTrue((folder / "emulator.log").exists())
        self.assert_only_the_emulator_was_touched()
        self.assert_nothing_is_left()

    def test_a_test_that_loses_a_second_emulator_has_failed(self):
        self.crash("two", "two")
        result = self.e2e(FAKE_TESTS="one two three")

        self.assertEqual(result.returncode, 1)
        self.assertIn("2 of 3 passed.", result.stdout)
        self.assertIn(f"The emulator was lost during this test, 2 times in this run. {self.PANIC}", result.stdout)
        self.assertEqual(self.starts(), 3)
        outcome = self.outcome()
        self.assertEqual(([each["test"] for each in outcome["failed"]], outcome["ran"]), (["org.iloni.fetch.e2e.PageTest#two"], 3))
        self.assertEqual((len(outcome["lost"]), outcome["finished"]), (2, True))
        self.assertNotIn("PageTest#two", outcome["times"])
        self.assertTrue((self.repo / "app/build/reports/e2e/PageTest.two/console-ramoops-0.txt").exists())
        self.assert_nothing_is_left()

    def test_a_test_that_goes_on_losing_emulators_fails_its_repeats_too(self):
        self.crash("two", "two", "two")
        result = self.e2e("--repeat-failed", "3", FAKE_TESTS="one two three")

        self.assertEqual(result.returncode, 1)
        repeats = self.outcome()["failed"][0]["repeats"]
        self.assertEqual([bool(repeat) for repeat in repeats], [True, False, False])

    def test_a_run_that_goes_on_losing_emulators_ends(self):
        self.crash("one", "two", "three", "four")
        result = self.e2e(FAKE_TESTS="five one four three two")

        self.assertEqual(result.returncode, 1)
        self.assertIn("Lost 4 emulators in this run, the last during PageTest#two.", result.stderr)
        self.assertEqual(self.starts(), 4)
        outcome = self.outcome()
        self.assertEqual((outcome["planned"], outcome["ran"], outcome["finished"], len(outcome["lost"])), (5, 4, False, 4))
        self.assert_nothing_is_left()

    def test_the_second_emulator_that_freezes_ends_the_run(self):
        self.crash("one", "two")
        result = self.e2e(FAKE_TESTS="one two three", FAKE_LOSS="silent", FETCH_E2E_ANSWER="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("Lost 2 emulators in this run, the last during PageTest#two.", result.stderr)
        self.assertEqual((self.outcome()["ran"], len(self.outcome()["lost"])), (1, 2))

    def test_an_emulator_that_ends_or_does_not_answer_is_lost_too(self):
        for loss, told in (("silent", "The emulator has not answered for 1 s."), ("ended", "The emulator stopped by itself.")):
            with self.subTest(loss):
                self.crash("two")
                result = self.e2e(FAKE_LOSS=loss, FETCH_E2E_ANSWER="1")
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                self.assertIn("2 of 2 passed.", result.stdout)
                (lost,) = self.outcome()["lost"]
                self.assertEqual((lost["what"], lost["cause"]), (told, "The kernel left no messages."))

    def test_an_emulator_lost_between_two_tests_counts_for_neither(self):
        self.crash("two")
        result = self.e2e(FAKE_LOST_BETWEEN="1")

        # Lost before the second began, and again while it ran: that is the first time for it.
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual([lost["when"] for lost in self.outcome()["lost"]], ["between PageTest#one and PageTest#two", "during PageTest#two"])

    def test_a_test_that_is_over_when_the_emulator_is_lost_keeps_its_result(self):
        for tests, starts in (("one two", 2), ("one", 1)):
            with self.subTest(tests):
                result = self.e2e(FAKE_TESTS=tests, FAKE_LOST_AFTER="1")
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                ran = [line.partition("PageTest#")[2].partition("'")[0] for line in self.log("adb.log") if "-e class" in line]
                self.assertEqual(ran, tests.split())
                self.assertEqual([lost["when"] for lost in self.outcome()["lost"]], ["after PageTest#one"])
                # Without a test left, no other is started.
                self.assertEqual(self.starts(), starts)
                for name in ("emulator.log", "adb.log", "lost-after"):
                    (self.tmp / name).unlink()

    def test_emulators_lost_before_the_first_test_are_told_too(self):
        result = self.e2e("--shard", "1/1", FAKE_LOST_INSTALLING="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("Lost 4 emulators in this run, the last before the first test.", result.stderr)
        self.assertEqual((self.outcome()["planned"], len(self.outcome()["lost"])), (0, 4))
        self.assert_nothing_is_left()

    def test_the_test_that_loses_the_last_emulator_a_run_may_lose_has_failed(self):
        self.crash("one", "two", "three", "three")
        result = self.e2e(FAKE_TESTS="one two three four")
        self.assertIn("Lost 4 emulators in this run, the last during PageTest#three.", result.stderr)
        outcome = self.outcome()
        self.assertEqual([failed["test"] for failed in outcome["failed"]], ["org.iloni.fetch.e2e.PageTest#three"])
        self.assertEqual((outcome["ran"], outcome["finished"]), (3, False))

    def test_the_error_before_a_panic_is_named(self):
        self.crash("two")
        self.e2e(FAKE_OOPS="1")
        cause = f"BUG: kernel NULL pointer dereference, address: 0000000000000008; {self.PANIC}"
        self.assertEqual(self.outcome()["lost"][0]["cause"], cause)

    def test_a_restart_without_a_cause_says_what_is_known(self):
        self.crash("two")
        self.assertEqual(self.e2e(FAKE_NO_WORDS="1").returncode, 0)
        self.assertEqual(self.outcome()["lost"][0]["cause"], "The kernel left no messages. Boot reason: kernel_panic")
        self.crash("two")
        self.assertEqual(self.e2e(FAKE_NO_PANIC="1").returncode, 0)
        cause = "The kernel named no cause. Its last message: sysrq: Resetting. Boot reason: kernel_panic"
        self.assertEqual(self.outcome()["lost"][0]["cause"], cause)

    def test_without_failures_nothing_is_repeated(self):
        self.assertEqual(self.e2e("--repeat-failed", "3").returncode, 0)
        self.assertEqual(len(self.log("emulator.log")), 1)
        self.assertEqual((self.outcome()["failed"], self.outcome()["finished"]), ([], True))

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
        (self.proc / "meminfo").write_text("MemAvailable:   8000000 kB\n")
        process = self.start()
        output = self.tmp / "output.log"
        self.wait_until(lambda: "This e2e would have 7.6 of 10.0 GB:" in output.read_text(), "it waits")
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

    def on_a_new_runner(self) -> dict[str, str]:
        """As on GitHub, without the emulator, which a fake sdkmanager installs once told to."""
        sdk = self.tmp / "sdk"
        (sdk / "emulator").rename(self.tmp / "new-emulator")
        shutil.rmtree(sdk / "system-images")
        self.executable(sdk / "cmdline-tools/latest/bin/sdkmanager", FAKE_SDKMANAGER)
        return {"GITHUB_ACTIONS": "true", "FAKE_INSTALL_GATE": str(self.tmp / "install")}

    def test_on_github_the_emulator_is_installed_while_the_app_builds(self):
        process = self.start(**self.on_a_new_runner())
        self.wait_until(lambda: self.log("installed.log") == [] and self.log("gradle.log"), "it builds")
        self.wait_until(lambda: self.log("sdkmanager.log"), "it installs")
        self.assertEqual(self.log("emulator.log"), [])
        (self.tmp / "install").touch()
        self.assertEqual(process.wait(timeout=30), 0, (self.tmp / "output.log").read_text())
        # Also what was there, which may be out of date.
        self.assertEqual(
            self.log("sdkmanager.log"), ["emulator platform-tools system-images;android-36;google_apis;x86_64"]
        )
        self.assertIn("2 of 2 passed.", (self.tmp / "output.log").read_text())
        self.assert_only_the_emulator_was_touched()
        self.assert_nothing_is_left()

    def test_an_installation_that_fails_ends_the_run_and_says_why(self):
        env = self.on_a_new_runner()
        (self.tmp / "install").touch()
        # sdkmanager may leave a package out without failing.
        for status in ("1", "0"):
            with self.subTest(status):
                result = self.e2e(**env, FAKE_INSTALL_FAILS=status)
                self.assertEqual(result.returncode, 1)
                self.assertIn("Could not install the emulator.", result.stderr)
                self.assertIn("\nWarning: no such package", result.stderr)
                self.assertEqual(self.log("emulator.log"), [])
                self.assert_nothing_is_left()

    def test_a_build_that_fails_does_not_wait_for_the_installation(self):
        result = self.e2e(**self.on_a_new_runner(), FAKE_BUILD_FAILS="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("The build failed.", result.stderr)
        self.assert_nothing_is_left()

    def test_elsewhere_a_missing_emulator_is_only_told_of(self):
        self.on_a_new_runner()
        result = self.e2e()
        self.assertEqual(result.returncode, 1)
        self.assertIn("sdkmanager 'emulator' 'system-images;android-36;google_apis;x86_64'", result.stderr)
        self.assertEqual((self.log("sdkmanager.log"), self.log("gradle.log")), ([], []))

    def test_the_plan_says_which_shards_there_are(self):
        self.sources(*(f"t{number}" for number in range(10, 30)))

        def plan(*args: str) -> subprocess.CompletedProcess:
            command = ["python3", "-I", str(self.repo / "scripts/e2e.py"), "plan", *args]
            return subprocess.run(command, env=self.env, capture_output=True, text=True, timeout=30)

        for args, shards in (
            ((), "1, 2, 3, 4"),
            (("--", "t10"), "1"),
            (("--", "t1,t20,t21,t22"), "1, 2"),
            (("--repeat", "6", "--", "t10"), "1, 2"),
            (("--ublock-upgrade", "--repeat", "3", "--"), "1"),
        ):
            with self.subTest(args):
                self.assertEqual(plan(*args).stdout, f"shards=[{shards}]\n")
        for args, told in ((("--", "nope"), "No test matches 'nope'"), (("--repeat", "x", "--"), "not a positive number")):
            with self.subTest(args):
                result = plan(*args)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(result.stdout, "")
                self.assertIn(told, result.stderr)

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

    def display(self) -> list[str]:
        return [line.rpartition("=")[2] for line in self.log("config.ini") if line.startswith("hw.lcd.")]

    def test_tests_run_at_half_size_with_a_compiled_fetch(self):
        result = self.e2e()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.display(), ["210", "1200", "540"])
        self.assertIn("-Pfetch.notDebuggable", self.log("gradle.log")[-1])
        done = [line.partition(" shell ")[2] for line in self.log("adb.log")]
        compiled = [line for line in done if "package compile" in line]
        self.assertEqual(compiled, [f"cmd package compile -m speed -f org.iloni.fetch.dev{part}" for part in ("", ".test")])
        self.assertLess(done.index(compiled[-1]), next(i for i, line in enumerate(done) if "am instrument" in line))
        self.assertNotIn("did not compile", result.stdout)

    def test_a_fetch_that_is_not_compiled_is_tested_all_the_same(self):
        result = self.e2e(FAKE_COMPILED="Failure: package not found")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("Android did not compile org.iloni.fetch.dev: Failure: package not found", result.stdout)

    def test_at_full_size_the_debug_build_runs_as_it_is(self):
        result = self.e2e("--full-size", "two")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.display(), ["420", "2400", "1080"])
        self.assertNotIn("notDebuggable", self.log("gradle.log")[-1])
        self.assertFalse(any("package compile" in line for line in self.log("adb.log")))

    def test_a_kept_emulator_of_another_size_is_replaced(self):
        for options, emulators in ((["--keep"], 1), (["--keep", "--full-size"], 2), (["--keep", "--full-size"], 2), ([], 3)):
            result = self.e2e(*options)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertEqual(len(self.log("emulator.log")), emulators, options)
        self.assertIn("kept by an earlier run, which has a display of another size", result.stdout)
        self.assertEqual(self.display(), ["210", "1200", "540"])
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
        for other in ("PageTest", "--keep", "--shard=1/2"):
            self.assertIn("it takes no filter, --keep, --repeat-failed or --shard", self.e2e("--ublock-upgrade", other).stderr)
        self.assertIn("' , ' names no test", self.e2e(" , ").stderr)
        for shard in ("0/4", "5/4", "4", "1/0", "a/b", "-1/4", "1/4/4", ""):
            with self.subTest(shard):
                result = self.e2e(f"--shard={shard}")
                self.assertEqual(result.returncode, 2)
                self.assertIn("is not a shard such as 2/4", result.stderr)
        self.assertIn("--keep", self.e2e("--help").stdout)
        self.assertIn("e2e [--full-size] [--keep] [--repeat <n>] [--repeat-failed <n>] [--shard <i>/<n>] [filter]", subprocess.run(
            [str(self.repo / "scripts/dev.sh"), "help"], env=self.env, capture_output=True, text=True).stdout)
        self.assertEqual(self.log("adb.log"), [])

    def start(self, *args: str, **env: str) -> subprocess.Popen:
        with (self.tmp / "output.log").open("w") as output:
            process = subprocess.Popen(
                [str(self.repo / "scripts/dev.sh"), "e2e", *args],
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
