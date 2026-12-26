"""Tests for scripts/memory-limit.py: what a limit covers, what a run says when it is reached, and that
nothing fails where there is none.

Those that need systemd set small limits on small processes of their own. What stands in for Gradle and
for the emulator holds a few hundred megabytes at most, also should the limit not work.
"""

import importlib.util
import os
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

SCRIPTS = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("memory_limit", SCRIPTS / "memory-limit.py")
limits = importlib.util.module_from_spec(spec)
spec.loader.exec_module(limits)

PROBE = ["systemd-run", "--user", "--scope", "--quiet", "--slice-inherit", "-p", "Delegate=memory", "true"]


def has_scopes() -> bool:
    try:
        return subprocess.run(PROBE, stdin=subprocess.DEVNULL, capture_output=True, timeout=30).returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


HAS_SCOPES = has_scopes()
needs_scopes = unittest.skipUnless(HAS_SCOPES, "needs a systemd that this user may ask for scopes")

GROW = "held = bytearray(300 * 2**20); held[::4096] = bytes([1]) * len(held[::4096]); print('grew')"


class MemoryLimitTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        environment = {name: value for name, value in os.environ.items() if name not in ("GITHUB_ACTIONS", "FETCH_MEMORY_LIMIT_MB")}
        patch = mock.patch.dict(os.environ, environment, clear=True)
        patch.start()
        self.addCleanup(patch.stop)

    def run_limited(self, limit, command: list[str]) -> subprocess.CompletedProcess:
        return subprocess.run(limit.wrap(command), stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=30)

    def patch(self, name: str, value):
        patch = mock.patch.object(limits, name, value)
        patch.start()
        self.addCleanup(patch.stop)

    def stub(self, name: str, script: str):
        path = self.tmp / "bin" / name
        path.parent.mkdir(exist_ok=True)
        path.write_text(f"#!/bin/sh\n{script}\n")
        path.chmod(0o755)
        os.environ["PATH"] = f"{path.parent}{os.pathsep}{os.environ['PATH']}"


@needs_scopes
class ScopeTest(MemoryLimitTest):
    def setUp(self):
        super().setUp()
        self.patch("SWAP_MB", 0)

    def test_the_command_runs_under_the_limit_in_the_slice_it_was_started_from(self):
        limit = limits.Limit("this build", 64)
        show = 'group=$(sed -n "s/^0:://p" /proc/self/cgroup); echo "$group"; cat "/sys/fs/cgroup$group/memory.max"; echo "$1"; exit 7'
        result = self.run_limited(limit, ["sh", "-c", show, "sh", "two ${words} $$"])
        self.assertEqual((result.returncode, result.stderr), (7, ""))
        group, size, argument = result.stdout.splitlines()
        self.assertEqual((size, argument), (str(64 * 2**20), "two ${words} $$"))
        self.assertTrue(group.endswith(f"/{limit.unit}/run"), group)
        own = limits.group_of("self")
        if ".slice/" in own.partition("user@")[2]:
            self.assertEqual(group.rpartition(".slice/")[0], own.rpartition(".slice/")[0])
        self.assertIsNone(limit.explain())

    def test_a_running_command_can_be_asked_what_it_has_left(self):
        limit = limits.Limit("the emulator", 64)
        process = subprocess.Popen(limit.wrap(["sh", "-c", "echo up; exec sleep 30"]), stdout=subprocess.PIPE, text=True)
        self.addCleanup(process.stdout.close)
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        process.stdout.readline()
        limit.group = limits.limited_group_of(process.pid)
        self.assertTrue(48 <= limit.left_mb() <= 64, limit.left_mb())

    def test_a_run_that_grows_past_its_limit_is_ended_and_says_why(self):
        limit = limits.Limit("the emulator", 64)
        result = self.run_limited(limit, [sys.executable, "-I", "-c", GROW])
        self.assertEqual((result.returncode, result.stdout), (-signal.SIGKILL, ""))
        self.assertRegex(limit.explain(), r"^The emulator reached its memory limit \(0\.0625 GB\), so Linux ended one of its proc")

    def test_what_a_command_leaves_running_keeps_the_limit_and_its_count(self):
        """As a Gradle daemon does, which a later build then uses."""
        first = limits.Limit("this build", 64)
        daemon = f"import subprocess, sys; sys.stdin.readline(); subprocess.run([sys.executable, '-I', '-c', {GROW!r}]); print('done')"
        start = "import subprocess, sys; print(subprocess.Popen(sys.argv[1:]).pid, flush=True)"
        process = subprocess.Popen(
            first.wrap([sys.executable, "-I", "-c", start, sys.executable, "-I", "-c", daemon]),
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            text=True,
        )
        self.addCleanup(process.stdout.close)
        pid = int(process.stdout.readline())
        self.assertEqual(process.wait(timeout=30), 0)
        later = limits.Limit.of_process("this build", pid)
        self.assertTrue(later.group.endswith(f"/{first.unit}/run"), later.group)
        self.assertIsNone(later.explain())

        process.stdin.write("\n")
        process.stdin.close()
        # Which ends with the last process that has it open, so what keeps the scope does not.
        self.assertEqual(process.stdout.read(), "done\n")
        self.assertIn("reached its memory limit", later.explain())

    def test_the_command_is_the_process_that_was_started_and_can_be_stopped(self):
        limit = limits.Limit("the emulator", 64)
        process = subprocess.Popen(limit.wrap(["sh", "-c", "echo $$; exec sleep 30"]), stdout=subprocess.PIPE, text=True)
        self.addCleanup(process.stdout.close)
        self.assertEqual(int(process.stdout.readline()), process.pid)
        process.terminate()
        self.assertEqual(process.wait(timeout=10), -signal.SIGTERM)

    def test_it_stops_with_the_unit_it_was_started_from(self):
        unit = f"fetch-limit-test-{os.getpid()}.scope"
        script = "import importlib.util as u, subprocess, sys; s = u.spec_from_file_location('m', sys.argv[1]); m = u.module_from_spec(s); "
        script += "s.loader.exec_module(m); subprocess.run(m.Limit('this build', 64).wrap(['sh', '-c', 'echo up; exec sleep 30']))"
        scope = ["systemd-run", "--user", "--scope", "--quiet", "--collect", f"--unit={unit}"]
        process = subprocess.Popen(
            [*scope, sys.executable, "-I", "-c", script, str(SCRIPTS / "memory-limit.py")], stdout=subprocess.PIPE, text=True
        )
        self.addCleanup(process.stdout.close)
        self.assertEqual(process.stdout.readline(), "up\n")
        begun = time.monotonic()
        subprocess.run(["systemctl", "--user", "stop", unit], check=True, timeout=30)
        self.assertEqual(process.stdout.read(), "")
        process.wait(timeout=30)
        self.assertLess(time.monotonic() - begun, 20)


@needs_scopes
@unittest.skipUnless(shutil.which("java") or os.environ.get("JAVA_HOME"), "dev.sh needs a JDK")
class DevTest(MemoryLimitTest):
    def test_a_build_that_reaches_the_limit_fails_and_says_why(self):
        scripts = self.tmp / "scripts"
        scripts.mkdir()
        for name in ("dev.sh", "memory-limit.py"):
            shutil.copy2(SCRIPTS / name, scripts / name)
        # Without swap, to need less than the gigabyte there is of it.
        text = (scripts / "memory-limit.py").read_text()
        (scripts / "memory-limit.py").write_text(text.replace("\nSWAP_MB = 1024\n", "\nSWAP_MB = 0\n"))
        (self.tmp / "grow.py").write_text(GROW)
        (self.tmp / "gradlew").write_text(f'#!/bin/sh\n[ "$3" = ok ] || exec {sys.executable} -I "$2/grow.py"\n')
        (self.tmp / "gradlew").chmod(0o755)
        os.environ.update(FETCH_MEMORY_LIMIT_MB="64", ANDROID_HOME=str(self.tmp))

        def gradle(task: str) -> subprocess.CompletedProcess:
            return subprocess.run([str(scripts / "dev.sh"), "gradle", task], capture_output=True, text=True, timeout=30)

        ended, passed = gradle("grow"), gradle("ok")
        self.assertEqual(ended.returncode, 128 + signal.SIGKILL)
        self.assertIn("This build reached its memory limit (0.0625 GB)", ended.stderr)
        self.assertEqual((passed.returncode, passed.stderr), (0, ""))

        os.environ["FETCH_MEMORY_LIMIT_MB"] = "12GB"
        mistyped = gradle("ok")
        self.assertNotEqual(mistyped.returncode, 0)
        self.assertIn("FETCH_MEMORY_LIMIT_MB must be a number of megabytes", mistyped.stderr)

    def test_the_command_ignores_no_signals_that_it_did_not_before(self):
        for limit in ("0", "64"):
            os.environ["FETCH_MEMORY_LIMIT_MB"] = limit
            command = [sys.executable, "-I", str(SCRIPTS / "memory-limit.py"), "run", limits.BuildLimit().save()]
            shown = subprocess.run([*command, "grep", "SigIgn", "/proc/self/status"], capture_output=True, text=True, timeout=30)
            self.assertEqual(int(shown.stdout.split()[1], 16), 0, shown.stderr)


class NoLimitTest(MemoryLimitTest):
    COMMAND = ["sh", "-c", "exit 7"]

    def test_none_on_github_nor_when_turned_off(self):
        self.stub("systemd-run", "exit 0")
        for name, value in (("GITHUB_ACTIONS", "true"), ("FETCH_MEMORY_LIMIT_MB", "0")):
            with self.subTest(name), mock.patch.dict(os.environ, {name: value}):
                self.assertEqual(limits.Limit("this build", 64).wrap(self.COMMAND), self.COMMAND)

    def test_none_without_systemd_run(self):
        os.environ["PATH"] = str(self.tmp)
        limit = limits.Limit("this build", 64)
        self.assertEqual(limit.wrap(self.COMMAND), self.COMMAND)
        self.assertIsNone(limit.explain())

    def test_none_where_systemd_run_fails_and_the_command_runs(self):
        self.stub("systemd-run", "echo 'no bus' >&2; exit 1")
        self.stub("systemctl", "exit 1")
        with mock.patch("builtins.print") as said:
            limit = limits.Limit("this build", 64)
            self.assertEqual(limit.wrap(self.COMMAND), self.COMMAND)
        self.assertIsNone(limit.explain())
        if Path("/run/systemd/system").is_dir():
            self.assertIn("without a memory limit, as systemd-run failed: no bus", said.call_args[0][0])

    def test_the_command_runs_where_linux_refuses_the_limit(self):
        inside = limits.INSIDE.replace("/sys/fs/cgroup", str(self.tmp / "none"))
        command = [sys.executable, "-I", "-c", inside, "1", "0", limits.KEEPER, *self.COMMAND]
        result = subprocess.run(command, capture_output=True, text=True, timeout=30)
        self.assertEqual(result.returncode, 7)
        self.assertIn("without a memory limit, as Linux refused to set one", result.stderr)

    def test_systemd_from_before_scopes_had_an_oom_policy_sets_the_limit_too(self):
        self.stub("systemd-run", 'case "$*" in *OOMPolicy*) echo "Unknown assignment" >&2; exit 1 ;; esac')
        command = limits.Limit("this build", 64).wrap(self.COMMAND)
        self.assertEqual((command[0], command[-3:]), ("systemd-run", self.COMMAND))
        self.assertNotIn("OOMPolicy=continue", command)

    def test_the_options_an_old_systemd_run_lacks_are_left_out(self):
        for told, expected in (("--scope", False), ("--expand-environment=BOOL", True)):
            self.stub("systemd-run", f"echo '{told}'")
            self.assertEqual("--expand-environment=no" in limits.scope_command("x.scope", "this build"), expected)


class ExplanationTest(MemoryLimitTest):
    """With made-up groups, daemons and logs."""

    GROUP = "/user.slice/fetch-limit-0123456789ab.scope/run"

    def setUp(self):
        super().setUp()
        for name in ("CGROUPS", "PROC", "GRADLE_HOME"):
            directory = self.tmp / name
            directory.mkdir()
            self.patch(name, directory)
        self.stub("systemctl", "exit 0")

    def count(self, kills: int, reached: int):
        group = self.tmp / "CGROUPS" / self.GROUP.strip("/")
        group.mkdir(parents=True, exist_ok=True)
        (group / "memory.max").write_text(f"{12 * 2**30}\n")
        (group / "memory.events").write_text(f"low 0\noom 9\noom_kill {kills}\noom_group_kill 0\n")
        (group / "memory.events.local").write_text(f"low 0\noom {reached}\noom_kill 9\n")

    def daemon(self, group: str = GROUP) -> Path:
        directory = self.tmp / "PROC/4711"
        directory.mkdir()
        (directory / "cgroup").write_text(f"0::{group}\n")
        (directory / "cmdline").write_text("java\0-cp\0x\0org.gradle.launcher.daemon.bootstrap.GradleDaemon\0009.9\0")
        log = self.tmp / "GRADLE_HOME/daemon/9.9/daemon-4711.out.log"
        log.parent.mkdir(parents=True)
        log.write_text("")
        return log

    @staticmethod
    def asked(directory: Path) -> str:
        return f"12:00 [DEBUG] [x.DefaultIncomingConnectionHandler] Received command: Build{{id=1-2, currentDir={directory}}}.\n"

    def test_it_tells_its_own_limit_from_another_reason(self):
        self.count(1, 1)
        self.assertRegex(limits.explanation("this build", self.GROUP), r"^This build reached its memory limit \(12 GB\), .* one of its")
        self.count(3, 1)
        self.assertRegex(limits.explanation("this build", self.GROUP), r"ended 3 of its processes")
        self.assertRegex(
            limits.explanation("this build", self.GROUP, (1, 1)),
            r"^Linux ended 2 of its processes to free memory: this build's own limit \(12 GB\) was not why",
        )
        self.assertIsNone(limits.explanation("this build", self.GROUP, (3, 1)))

    def test_a_build_says_what_happened_to_the_daemon_of_an_earlier_one(self):
        self.count(1, 1)
        log = self.daemon()
        log.write_text(self.asked(SCRIPTS.parent))
        build = limits.BuildLimit.load(limits.BuildLimit().save())
        self.assertIsNone(build.explain())
        self.count(2, 2)
        # Another checkout's build, for all that is known.
        self.assertIsNone(build.explain())
        with log.open("a") as more:
            more.write(self.asked(self.tmp))
        self.assertIsNone(build.explain())
        with log.open("a") as more:
            more.write(self.asked(SCRIPTS.parent))
        self.assertIn("This build reached its memory limit (12 GB), so Linux ended one of its", build.explain())

    def test_a_build_raises_the_limit_of_a_daemon_it_may_be_given_and_never_lowers_it(self):
        self.count(0, 0)
        self.daemon()
        limit = self.tmp / "CGROUPS" / self.GROUP.strip("/") / "memory.max"
        for before, chosen, after in (
            (f"{2 * 2**30}", None, f"{12 * 2**30}"),
            (f"{12 * 2**30}", "16384", f"{16 * 2**30}"),
            (f"{12 * 2**30}", "2000", f"{12 * 2**30}"),
            (f"{12 * 2**30}", "0", f"{12 * 2**30}"),
            ("max", None, "max"),
        ):
            with self.subTest(before=before, chosen=chosen):
                limit.write_text(f"{before}\n")
                with mock.patch.dict(os.environ, {} if chosen is None else {"FETCH_MEMORY_LIMIT_MB": chosen}):
                    self.assertEqual(len(limits.BuildLimit().daemons), 1)
                self.assertEqual(limit.read_text().strip(), after)

    def test_what_is_left_counts_swap_and_not_what_only_caches_files(self):
        self.count(0, 0)
        group = self.tmp / "CGROUPS" / self.GROUP.strip("/")
        limit = limits.Limit("the emulator", 64)
        self.assertIsNone(limit.left_mb())
        limit.group = self.GROUP
        self.assertIsNone(limit.left_mb())

        (group / "memory.max").write_text(f"{8 * 2**30}\n")
        (group / "memory.current").write_text(f"{7 * 2**30}\n")
        (group / "memory.stat").write_text(f"anon 5\nfile 9\ninactive_file {2**29}\nactive_file {2**29}\n")
        self.assertEqual(limit.left_mb(), 2 * 1024)
        (group / "memory.swap.max").write_text(f"{2**30}\n")
        (group / "memory.swap.current").write_text(f"{2**28}\n")
        self.assertEqual(limit.left_mb(), 2 * 1024 + 768)
        (group / "memory.max").write_text("max\n")
        self.assertIsNone(limit.left_mb())

    def test_a_daemon_without_a_limit_is_left_out(self):
        self.daemon("/user.slice/some.scope")
        self.assertEqual(limits.daemons(), [])


class EmulatorTest(MemoryLimitTest):
    """What e2e.py makes of an emulator that is gone, whatever adb says then."""

    def setUp(self):
        super().setUp()
        spec = importlib.util.spec_from_file_location("e2e", SCRIPTS / "e2e.py")
        self.e2e = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.e2e)
        self.emulator = self.e2e.Emulator(self.tmp / "emulator")
        self.emulator.is_verified = True
        self.emulator.limit.group = "/some/run"
        self.emulator._adb = lambda *_, **__: b"error: device offline"

    def failure(self, is_running: bool, told: str | None) -> str | None:
        with (
            mock.patch.object(self.emulator, "is_running", return_value=is_running),
            mock.patch.object(self.emulator.limit, "explain", return_value=told),
        ):
            try:
                self.emulator.shell("pm path x", check=False)
            except self.e2e.Failure as failure:
                return str(failure)
        return None

    def test_an_emulator_has_room_for_another_round_or_is_replaced(self):
        self.assertLess(self.e2e.MAX_EMULATOR_MB + 3 * 1024, limits.EMULATOR_MB + limits.SWAP_MB)
        self.emulator.pid = 4711
        (self.tmp / "4711").mkdir()
        with mock.patch.object(self.e2e, "PROC", self.tmp):
            for swapped, expected in ((0, False), (2_000, True)):
                (self.tmp / "4711/status").write_text(f"VmRSS: 4000000 kB\nVmSwap: {swapped * 1000} kB\n")
                self.assertEqual(self.emulator.is_bloated(), expected)
            # As it was before there were limits.
            self.emulator.limit.group = None
            self.assertFalse(self.emulator.is_bloated())

    def test_a_run_ends_with_its_emulator_and_says_why(self):
        self.assertIsNone(self.failure(True, None))
        self.assertIn("The emulator stopped by itself.", self.failure(False, None))
        self.assertEqual(self.failure(False, "It reached its limit."), "It reached its limit.")
        # Its process is there until its memory is free.
        self.assertEqual(self.failure(True, "It reached its limit."), "It reached its limit.")


if __name__ == "__main__":
    unittest.main()
