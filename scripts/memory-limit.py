"""Gives each Gradle build and emulator a memory limit of its own, so that one which grows without end
is ended before it takes the memory of everything else on the machine.

    memory-limit.py prepare                    prints what the next two need, before a build starts
    memory-limit.py run <that> <command>...    becomes the command, a build, under its limit
    memory-limit.py explain <that>             says so if Linux ended a process of that build

`./scripts/dev.sh` calls these around Gradle, and e2e.py uses this for its build and its emulator.

The limit is on a systemd scope, a group of processes that anyone may ask their own systemd for. What
a command starts is in its scope too, and stays there when the command is over. So a Gradle daemon keeps
the limit of the build that started it, together with its Kotlin daemon and its test workers, and a
later build of any checkout that is given this daemon builds under it. A daemon does one build at a
time, so no build shares that limit with another, but every kind of build has to fit in it.

Without systemd-run or a systemd of the user's own, and on GitHub, everything runs without a limit.
"""

import errno
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import uuid
from pathlib import Path

PROC = Path("/proc")
CGROUPS = Path("/sys/fs/cgroup")
GRADLE_HOME = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")

# In MB, well above what good runs come to (WORKTREES.md): raise one that ends a good run.
BUILD_MB = 12 * 1024
EMULATOR_MB = 8 * 1024
# On top of that. Swap may itself be held in memory (zram): enough for what a run no longer uses, too
# little for a runaway one to fill it for everyone.
SWAP_MB = 1024

PREFIX = "fetch-limit-"

# Runs in the scope and becomes the command, so that whoever started it has the command's own process
# to wait for and to stop. Given as text, as the checkout may have other scripts by the time an
# end-to-end run may start its emulator.
#
# The limit is on a group for the command alone. Beside it stays a process that keeps the scope, and
# with it the kernel's count of what it ended, until a while after the last process of the command.
INSIDE = r"""
import errno, os, signal, sys, time

limit, swap, keeper, *command = sys.argv[1:]

def put(text, file):
    with open(file, "w") as target:
        target.write(text)

def start_keeper(scope):
    child = os.fork()
    if child:
        os.waitpid(child, 0)
        return
    try:
        # Not a child of the command, which may not expect one, and with nothing of it open: not
        # its output, which someone reads to the end, nor the locks of its run.
        if os.fork() == 0:
            os.setsid()
            os.chdir("/")
            nothing = os.open("/dev/null", os.O_RDWR)
            for number in range(3):
                os.dup2(nothing, number)
            os.closerange(3, os.sysconf("SC_OPEN_MAX"))
            os.execve(sys.executable, [sys.executable, "-I", "-c", keeper, scope], {})
    finally:
        os._exit(0)

try:
    with open("/proc/self/cgroup") as groups:
        scope = "/sys/fs/cgroup" + next(line[3:].strip() for line in groups if line.startswith("0::"))
    for group in ("keeper", "run"):
        os.mkdir(f"{scope}/{group}")
    put(str(os.getpid()), f"{scope}/run/cgroup.procs")
    start_keeper(scope)
    # Linux refuses this while a process is in the scope itself, and may count one that has just left.
    for attempt in range(100):
        try:
            put("+memory", f"{scope}/cgroup.subtree_control")
            break
        except OSError as error:
            if error.errno != errno.EBUSY or attempt == 99:
                raise
            time.sleep(0.02)
    put(limit, f"{scope}/run/memory.max")
    try:
        put(swap, f"{scope}/run/memory.swap.max")
    except OSError:
        pass  # Linux does not count swap here.
except (OSError, StopIteration) as error:
    print(f"This runs without a memory limit, as Linux refused to set one: {error}", file=sys.stderr, flush=True)
# Python ignores these two, and what it becomes would too.
for ignored in (signal.SIGPIPE, signal.SIGXFSZ):
    signal.signal(ignored, signal.SIG_DFL)
try:
    os.execvp(command[0], command)
except OSError as error:
    sys.exit(f"{command[0]}: {error.strerror}")
"""

KEEPER = r"""
import os, select, sys, time

scope = sys.argv[1]
with open(f"{scope}/keeper/cgroup.procs", "w") as own:
    own.write(str(os.getpid()))
with open(f"{scope}/run/cgroup.events") as events:
    changes = select.poll()
    changes.register(events, select.POLLPRI)
    while "populated 1" in events.read():
        changes.poll(60_000)
        events.seek(0)
time.sleep(30)
"""


def limit_mb(usual: int) -> int:
    """[usual], or what FETCH_MEMORY_LIMIT_MB says. 0 is no limit."""
    chosen = os.environ.get("FETCH_MEMORY_LIMIT_MB")
    if chosen is None:
        return usual
    if not re.fullmatch(r"[0-9]+", chosen):
        raise SystemExit("FETCH_MEMORY_LIMIT_MB must be a number of megabytes; 0 is no limit.")
    return int(chosen)


def group_of(pid: int | str) -> str | None:
    """The control group of [pid], as a path from the root of them all."""
    try:
        lines = (PROC / str(pid) / "cgroup").read_text().splitlines()
    except OSError:
        return None
    return next((line[3:] for line in lines if line.startswith("0::")), None)


def limited_group_of(pid: int) -> str | None:
    """The group with the limit that a script like this one gave [pid]."""
    match = re.match(rf".*/{PREFIX}[^/]+\.scope/run(?=/|$)", group_of(pid) or "")
    return match[0] if match else None


def scope_command(unit: str, what: str, has_oom_policy: bool = True) -> list[str]:
    """What starts a command in the scope [unit], which systemd lists as [what]."""
    # In the slice that this was started from, which may have a limit for all agents together.
    command = ["systemd-run", "--user", "--scope", "--quiet", "--collect", "--slice-inherit"]
    command += [f"--unit={unit}", f"--description=Fetch: {what}", "-p", "Delegate=memory"]
    if has_oom_policy:
        # The usual one would end everything in the scope, with a daemon that may still be of use.
        command += ["-p", "OOMPolicy=continue"]
    # Since version 254 it would also replace ${these} in the command.
    told = subprocess.run(["systemd-run", "--help"], stdin=subprocess.DEVNULL, capture_output=True, text=True).stdout
    if "--expand-environment" in told:
        command.append("--expand-environment=no")
    # Whatever stops all that an agent started stops this too, as it would without a scope.
    units = [part for part in (group_of("self") or "").split("/") if part.endswith((".scope", ".service"))]
    if units:
        # It unescapes the name.
        command += ["-p", "PartOf=" + units[-1].replace("\\", "\\\\")]
    return command


def count(group: str) -> tuple[int, int]:
    """How many processes Linux has ended in [group] to free memory, and how often its own limit was why."""

    def read(file: str, name: str) -> int:
        try:
            match = re.search(rf"^{name} (\d+)$", (CGROUPS / group.strip("/") / file).read_text(), re.MULTILINE)
        except OSError:
            return 0
        return int(match[1]) if match else 0

    return read("memory.events", "oom_kill"), read("memory.events.local", "oom")


def explanation(what: str, group: str, before: tuple[int, int] = (0, 0)) -> str | None:
    """Why [what] lost processes in [group] since [before], if it did."""
    kills, reached = (now - then for now, then in zip(count(group), before))
    if kills <= 0:
        return None
    try:
        limit = f"{int((CGROUPS / group.strip('/') / 'memory.max').read_text()) / 2**30:.3g} GB"
    except (OSError, ValueError):
        limit = "its own"
    ended = f"{kills} of its processes" if kills > 1 else "one of its processes"
    if reached <= 0:
        return (
            f"Linux ended {ended} to free memory: {what}'s own limit ({limit}) was not why. The machine ran out, or "
            "a limit around it was reached. Try again when more memory is free."
        )
    return (
        f"{what[0].upper()}{what[1:]} reached its memory limit ({limit}), so Linux ended {ended}. Look for what grew. "
        "If a good run really needs more, raise the limit in scripts/memory-limit.py."
    )


class Limit:
    """The limit of one command, [what] by name, that is about to start or was started."""

    def __init__(self, what: str, megabytes: int):
        self.what = what
        self.megabytes = limit_mb(megabytes)
        self.unit = f"{PREFIX}{uuid.uuid4().hex[:12]}.scope"
        self.group: str | None = None

    @classmethod
    def of_process(cls, what: str, pid: int) -> "Limit":
        """That of a process which an earlier run started, if it has one."""
        limit = cls(what, 0)
        limit.group = limited_group_of(pid)
        return limit

    def wrap(self, command: list[str]) -> list[str]:
        """[command] under this limit, or as it is where none can be set."""
        if self.megabytes == 0 or os.environ.get("GITHUB_ACTIONS") or not shutil.which("systemd-run"):
            return command
        # Before version 253, scopes had no OOMPolicy, and went on after such an end.
        for has_oom_policy in (True, False):
            problem = self.try_scope(has_oom_policy)
            if not problem:
                break
        if problem:
            # No surprise without systemd, as in a container.
            if Path("/run/systemd/system").is_dir():
                print(f"This runs without a memory limit, as systemd-run failed: {problem}", file=sys.stderr, flush=True)
            return command
        sizes = [str(megabytes * 2**20) for megabytes in (self.megabytes, SWAP_MB)]
        return [*scope_command(self.unit, self.what, has_oom_policy), sys.executable, "-I", "-c", INSIDE, *sizes, KEEPER, *command]

    def try_scope(self, has_oom_policy: bool) -> str:
        """Why no command can be started in a scope, or nothing if one can."""
        try:
            # Under another name, which systemd may take a moment to forget.
            command = scope_command(self.unit.replace(PREFIX, f"{PREFIX}trial-"), self.what, has_oom_policy)
            tried = subprocess.run([*command, "true"], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=30)
        except (OSError, subprocess.TimeoutExpired) as error:
            return str(error)
        return "" if tried.returncode == 0 else " ".join(tried.stderr.split()) or "it gave no reason"

    def left_mb(self) -> int | None:
        """How much more the command may come to hold, swap included, or None where it has no limit."""
        if not self.group:
            return None
        group = CGROUPS / self.group.strip("/")
        try:
            left = int((group / "memory.max").read_text()) - int((group / "memory.current").read_text())
            # What only caches files is counted too, but Linux takes that back first.
            cached = re.findall(r"^(?:in)?active_file (\d+)$", (group / "memory.stat").read_text(), re.MULTILINE)
        except (OSError, ValueError):
            return None
        left += sum(map(int, cached))
        try:
            left += int((group / "memory.swap.max").read_text()) - int((group / "memory.swap.current").read_text())
        except (OSError, ValueError):
            pass  # Linux does not count swap here.
        return left // 2**20

    def explain(self) -> str | None:
        """Says so if Linux ended something of the command, up to half a minute after it is over."""
        if not self.group and self.megabytes and shutil.which("systemctl"):
            asked = ["systemctl", "--user", "show", "--property=ControlGroup", "--value", self.unit]
            try:
                found = subprocess.run(asked, stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=30)
            except (OSError, subprocess.TimeoutExpired):
                return None
            if scope := found.stdout.strip():
                self.group = f"{scope}/run"
        return explanation(self.what, self.group) if self.group else None


# --- Builds --------------------------------------------------------------------------------


class BuildLimit(Limit):
    """That of a build, which may be given a daemon that an earlier one started, under that one's limit."""

    def __init__(self):
        super().__init__("this build", BUILD_MB)
        # Also for a build without a limit of its own.
        self.daemons = daemons()
        for daemon in self.daemons:
            raise_limit(daemon["group"], self.megabytes)

    def save(self) -> str:
        return json.dumps({"unit": self.unit, "daemons": self.daemons})

    @classmethod
    def load(cls, text: str) -> "BuildLimit":
        limit, saved = cls.__new__(cls), json.loads(text)
        Limit.__init__(limit, "this build", BUILD_MB)
        limit.unit, limit.daemons = saved["unit"], saved["daemons"]
        return limit

    def explain(self) -> str | None:
        if own := super().explain():
            return own
        for daemon in self.daemons:
            found = explanation(self.what, daemon["group"], daemon["count"])
            if found and has_built(daemon):
                return found
        return None


def daemons() -> list[dict]:
    """Gradle's daemons under a limit: its group, what was counted there so far, and their log and its size."""
    found = []
    for directory in PROC.iterdir():
        if not directory.name.isdigit():
            continue
        try:
            if directory.stat().st_uid != os.getuid():
                continue
            arguments = (directory / "cmdline").read_bytes().decode(errors="replace").rstrip("\0").split("\0")
        except OSError:
            continue
        if len(arguments) < 3 or arguments[-2] != "org.gradle.launcher.daemon.bootstrap.GradleDaemon":
            continue
        log = GRADLE_HOME / "daemon" / arguments[-1] / f"daemon-{directory.name}.out.log"
        if group := limited_group_of(int(directory.name)):
            size = log.stat().st_size if log.exists() else 0
            found.append({"group": group, "count": count(group), "log": str(log), "size": size})
    return found


def raise_limit(group: str, megabytes: int):
    """Gives the daemon of an earlier build, which this one may be given, at least this one's limit."""
    file = CGROUPS / group.strip("/") / "memory.max"
    try:
        now = file.read_text().strip()
        if now != "max" and int(now) < megabytes * 2**20:
            file.write_text(str(megabytes * 2**20))
    except (OSError, ValueError):
        pass  # It has just ended.


def has_built(daemon: dict) -> bool:
    """Whether [daemon] was asked for a build of this checkout since it was looked up."""
    try:
        with open(daemon["log"], "rb") as log:
            log.seek(daemon["size"])
            asked = re.findall(rb"Received command: Build\{id=[^,]*, currentDir=(.*)\}\.", log.read())
    except OSError:
        return False
    root = os.path.realpath(Path(__file__).resolve().parents[1])
    return any(os.path.realpath(os.fsdecode(directory)) == root for directory in asked)


def main(arguments: list[str]) -> int:
    step, *rest = arguments
    if step == "prepare":
        print(BuildLimit().save())
    elif step == "run":
        command = BuildLimit.load(rest[0]).wrap(rest[1:])
        # Python ignores these two, and what it becomes would too.
        for ignored in (signal.SIGPIPE, signal.SIGXFSZ):
            signal.signal(ignored, signal.SIG_DFL)
        try:
            os.execvp(command[0], command)
        except OSError as error:
            print(f"{command[0]}: {error.strerror}", file=sys.stderr)
            return 127 if error.errno == errno.ENOENT else 126
    elif step == "explain":
        if told := BuildLimit.load(rest[0]).explain():
            print(told, file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
