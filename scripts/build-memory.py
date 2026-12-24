"""Whether this machine has the memory for one more Fetch run, for `./scripts/dev.sh`.

    build-memory.py wait <minutes waited before> <command> [its arguments]
    build-memory.py check <command> [its arguments]

FETCH_TURN_DIR is the shared queue's directory, and FETCH_SLOT_LOCK the slot this run holds, if any.
`wait` returns once there is enough, and gives up with status 1 after LIMIT. `check` looks once, and
answers with status 75 if there is not. WORKTREES.md says when dev.sh calls which.

A run needs NEED_MB: what its build grows to (RUN_MB), and a margin. Counted towards that is what is
available, and what an idle Gradle daemon and Kotlin daemon hold that the run will take over, since
its build grows into that memory instead of asking for more. Runs that are already building have
RUN_MB each set aside, less what their daemons hold by now, so nobody counts on memory that a build
that has just begun is about to take, nor on a daemon that it will be given.

What Gradle's daemons are doing is read from the logs they keep, what they hold from /proc, and which
runs are building from the slots of the shared queue. Whatever cannot be read or is not recognized
counts as taken. Without /proc/meminfo there is no check at all.
"""

import os
import re
import shlex
import shutil
import signal
import sys
import time
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "scripts"))
import e2e  # noqa: E402

PROC = e2e.PROC
GRADLE_HOME = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")

# What a run needs with nothing to take over, and how much of that its build may come to hold. The
# rest is a margin for everything else on the machine. An emulator fits in this too: an end-to-end
# run builds much less than `check` does.
NEED_MB = 14 * 1024
RUN_MB = 10 * 1024
# A smaller machine never has that much. Its builds make do with half of it, as they did before.
MAX_SHARE = 0.5
EMULATOR_MB = 5 * 1024
# With an emulator to start, even a small machine needs this much.
MIN_WITH_EMULATOR_MB = 8_000

# Seconds.
POLL = 2
REMIND = 5 * 60
LIMIT = 60 * 60
# How long a daemon must be seen to do nothing before it is stopped, and how much of a CPU nothing is.
WATCH = 15
IDLE_CPU = 0.02

NOT_ENOUGH = 75


# --- Processes -----------------------------------------------------------------------------


@dataclass
class Process:
    pid: int
    parent: int
    started: str
    ticks: int
    args: list[str]

    @property
    def memory(self) -> int:
        """What ending it would free, in MB: its files in memory count as available already."""
        return e2e.memory_mb(f"{self.pid}/status", "RssAnon") or 0

    def is_running(self) -> bool:
        return e2e.started_at(self.pid) == self.started


def read_process(pid: int) -> Process | None:
    directory = PROC / str(pid)
    try:
        if directory.stat().st_uid != os.getuid():
            return None
        stat = (directory / "stat").read_text().rpartition(")")[2].split()
        args = (directory / "cmdline").read_bytes().decode(errors="replace").rstrip("\0").split("\0")
        return Process(pid, int(stat[1]), stat[19], int(stat[11]) + int(stat[12]), args)
    except (OSError, IndexError, ValueError):
        return None


def own_processes() -> dict[int, Process]:
    found = (read_process(int(entry.name)) for entry in PROC.iterdir() if entry.name.isdigit())
    return {process.pid: process for process in found if process}


def descendants(process: Process, processes: dict[int, Process]) -> list[Process]:
    children = [other for other in processes.values() if other.parent == process.pid]
    return children + [below for child in children for below in descendants(child, processes)]


def is_connected(pid: int) -> bool:
    """Whether anything is connected to [pid], or that cannot be told."""
    try:
        sockets = {os.readlink(entry) for entry in (PROC / str(pid) / "fd").iterdir()}
        for table in ("tcp", "tcp6"):
            for line in (PROC / "net" / table).read_text().splitlines()[1:]:
                fields = line.split()
                if fields[3] == "01" and f"socket:[{fields[9]}]" in sockets:
                    return True
    except (OSError, IndexError):
        return True
    return False


# --- What this checkout's build runs with --------------------------------------------------


def fetch_root(directory: str) -> Path | None:
    """The Fetch checkout that [directory] is in."""
    path = Path(directory)
    for candidate in (path, *path.parents):
        try:
            if 'rootProject.name = "fetch"' in (candidate / "settings.gradle.kts").read_text():
                return candidate.resolve()
        except OSError:
            continue
    return None


def gradle_property(name: str) -> str | None:
    """[name] as Gradle reads it: the user's own gradle.properties go before the project's."""
    for file in (GRADLE_HOME / "gradle.properties", ROOT / "gradle.properties"):
        try:
            found = re.findall(rf"^\s*{re.escape(name)}\s*[=:]\s*(.*?)\s*$", file.read_text(), re.MULTILINE)
        except OSError:
            continue
        if found:
            return found[-1]
    return None


def text_in(file: str, pattern: str) -> str | None:
    try:
        match = re.search(pattern, (ROOT / file).read_text(), re.MULTILINE)
    except OSError:
        return None
    return match[1] if match else None


class Settings:
    """What a daemon must have been started with for this run to be given it."""

    def __init__(self, arguments: list[str]):
        self.gradle = text_in("gradle/wrapper/gradle-wrapper.properties", r"^distributionUrl=.*/gradle-([\d.]+)-")
        self.kotlin = text_in("gradle/libs.versions.toml", r'^kotlin = "(.+)"')
        self.options = set(shlex.split(gradle_property("org.gradle.jvmargs") or ""))
        home = gradle_property("org.gradle.java.home") or os.environ.get("JAVA_HOME")
        self.java = os.path.realpath(f"{home}/bin/java" if home else shutil.which("java") or "")
        # Anything that picks a daemon some other way. Then none is counted on.
        given = arguments + shlex.split(os.environ.get("GRADLE_OPTS", ""))
        special = r"--(no-)?daemon$|-D(org\.gradle\.(jvmargs|java\.home|daemon)|kotlin\.daemon)\b"
        self.is_usual = not any(re.match(special, argument) for argument in given)

    def fit_gradle(self, process: Process) -> bool:
        if not self.is_usual or process.args[-1] != self.gradle or os.path.realpath(process.args[0]) != self.java:
            return False
        options = process.args[1 : process.args.index("-cp")] if "-cp" in process.args else []
        # Gradle's own, and the locale's.
        added = ("--add-opens", "--add-exports", "-Duser.")
        return {option for option in options if not option.startswith(added)} == self.options

    def fit_kotlin(self, process: Process) -> bool:
        """Kotlin's daemon is started with the options of Gradle's, and stays for the next one."""
        return (
            self.is_usual
            and os.path.realpath(process.args[0]) == self.java
            and self.share_options(process)
            and any(f"kotlin-compiler-embeddable-{self.kotlin}.jar" in argument for argument in process.args)
        )

    def share_options(self, process: Process) -> bool:
        return {option for option in self.options if option.startswith("-X")} <= set(process.args)


# --- Gradle's daemons ----------------------------------------------------------------------

MARK = re.compile(
    rb"DaemonRegistryUpdater\] Marking the daemon as (busy|idle)"
    rb"|DefaultIncomingConnectionHandler\] Received command: Build\{id=[^,]*, currentDir=(.*)\}\."
)


@dataclass
class Log:
    """What a daemon's log said up to [offset]: these grow to many megabytes."""

    offset: int = 0
    is_idle: bool = False
    # Where the builds it was asked for were started, the last one at the end.
    directories: list[str] = field(default_factory=list)

    def read_on(self, file: Path):
        try:
            with file.open("rb") as log:
                log.seek(self.offset)
                text = log.read()
        except OSError:
            self.is_idle = False
            return
        text = text[: text.rfind(b"\n") + 1]
        self.offset += len(text)
        for state, directory in MARK.findall(text):
            if state:
                self.is_idle = state == b"idle"
            else:
                name = directory.decode(errors="replace")
                self.directories = [other for other in self.directories if other != name] + [name]


@dataclass
class Daemon:
    process: Process
    log: Log
    # It and all it started, but for Kotlin's daemons.
    memory: int
    children: list[Process]

    @property
    def is_idle(self) -> bool:
        return self.log.is_idle

    @property
    def root(self) -> Path | None:
        """The Fetch checkout it builds, or built last."""
        return fetch_root(self.log.directories[-1]) if self.log.directories else None

    def users(self) -> list[Path | None]:
        """The Fetch checkouts that built with it, and None for another project's directory.

        Without those that are gone, as a worktree is after its merge: they have no use for it now.
        """
        roots = [(name, fetch_root(name)) for name in self.log.directories]
        return [root for name, root in roots if root or Path(name).exists()]


class Machine:
    """A look at everything that matters here. Logs are read on from where the last look ended."""

    def __init__(self):
        self.logs: dict[tuple[int, str], Log] = {}
        self.look()

    def look(self):
        self.available = e2e.memory_mb("meminfo", "MemAvailable")
        processes = own_processes()
        self.kotlin = [
            process
            for process in processes.values()
            if any(argument.endswith(".daemon.KotlinCompileDaemon") for argument in process.args)
        ]
        self.daemons = []
        for process in processes.values():
            if len(process.args) > 2 and process.args[-2] == "org.gradle.launcher.daemon.bootstrap.GradleDaemon":
                log = self.logs.setdefault((process.pid, process.started), Log())
                log.read_on(GRADLE_HOME / "daemon" / process.args[-1] / f"daemon-{process.pid}.out.log")
                children = descendants(process, processes)
                holders = [process, *(child for child in children if child not in self.kotlin)]
                self.daemons.append(Daemon(process, log, sum(holder.memory for holder in holders), children))


# --- Counting ------------------------------------------------------------------------------


def filesystem(directory: Path) -> str | None:
    """The device [directory] is on as /proc/locks names it, which on Btrfs is not what stat says."""
    try:
        mounts = [line.split() for line in (PROC / "self/mountinfo").read_text().splitlines()]
    except OSError:
        return None
    holding = [mount for mount in mounts if directory.resolve().is_relative_to(mount[4])]
    if not holding:
        return None
    # Of several mounted on the same place, the last one is seen.
    major, minor = max(enumerate(holding), key=lambda found: (len(found[1][4]), found[0]))[1][2].split(":")
    return f"{int(major):02x}:{int(minor):02x}"


def building() -> dict[Path, str]:
    """The Fetch runs that hold a slot of the shared queue and will build, or do: their notes by checkout.

    Only looks at the kernel's list of locks. Trying the locks themselves would take a free slot
    from another repo's run for a moment.
    """
    directory, own = Path(os.environ["FETCH_TURN_DIR"]), os.environ.get("FETCH_SLOT_LOCK")
    try:
        locks = (PROC / "locks").read_text()
    except OSError:
        return {}
    device = filesystem(directory)
    listed = re.findall(r"^\d+: FLOCK .*? (\w+:\w+):(\d+) ", locks, re.MULTILINE)
    held = {int(inode) for on, inode in listed if device in (None, on)}
    found = {}
    for lock in sorted(directory.glob("slot-*.lock")):
        try:
            if str(lock) == own or lock.stat().st_ino not in held:
                continue
            note = lock.read_text().strip()
        except OSError:
            continue
        match = re.fullmatch(r"(.+?) in (/.*) since \d\d:\d\d", note)
        root = fetch_root(match[2]) if match else None
        # An end-to-end run says when its build is done (e2e.py). Its emulator is up by then.
        if root and not match[1].endswith(e2e.BUILT):
            found[root] = note
    return found


@dataclass
class Count:
    """How much of [need] a run would have, and why, in MB."""

    need: int
    have: int
    lines: list[str]

    @property
    def is_enough(self) -> bool:
        return self.have >= self.need

    def __str__(self) -> str:
        return f"{gb(max(self.have, 0))} of {gb(self.need)} GB"


def gb(megabytes: float) -> str:
    return f"{megabytes / 1024:.1f}"


def needed(command: str) -> int:
    chosen = os.environ.get("FETCH_BUILD_MEMORY_MB")
    if chosen is not None:
        if not re.fullmatch(r"\d+", chosen):
            raise e2e.Failure("FETCH_BUILD_MEMORY_MB must be a number of megabytes; 0 turns the check off.")
        return int(chosen)
    total = e2e.memory_mb("meminfo", "MemTotal")
    need = NEED_MB if total is None else min(NEED_MB, int(total * MAX_SHARE))
    return max(need, MIN_WITH_EMULATOR_MB) if command == "e2e" else need


def count(machine: Machine, settings: Settings, need: int, command: str) -> Count:
    run = need * RUN_MB // NEED_MB
    have = machine.available
    lines = [f"  {gb(have)} GB is available"]
    # One Kotlin daemon to a build, those that build first.
    kotlin = sorted((process for process in machine.kotlin if settings.fit_kotlin(process)), key=lambda p: p.memory)
    # Between two compilations nothing tells whose a Kotlin daemon is, so none counts while another
    # project builds that could be using them.
    if any(not d.is_idle and d.root is None and settings.share_options(d.process) for d in machine.daemons):
        kotlin = []

    def held(daemon: Daemon | None) -> int:
        """What a build's daemons hold of what it may come to: no more than that is ever given back."""
        return min(run, (daemon.memory if daemon else 0) + (kotlin.pop().memory if kotlin else 0))

    ahead = building()
    for daemon in machine.daemons:
        root = daemon.root
        if root and not daemon.is_idle:
            note = ahead.pop(root, None) or f"a build in {root}"
            still = run - held(daemon)
            have -= still
            lines.append(f"  - {gb(still)} GB may yet go to {note}")
    # The smallest first: Gradle does not say which one it will give out.
    idle = sorted(
        (d for d in machine.daemons if d.is_idle and settings.fit_gradle(d.process) and all(d.users())),
        key=lambda daemon: daemon.memory,
    )
    for note in ahead.values():
        still = run - held(idle.pop(0) if idle else None)
        have -= still
        lines.append(f"  - {gb(still)} GB will go to {note}")
    own = idle.pop(0) if idle else None
    # Nor does one that something is connected to now.
    kotlin = [process for process in kotlin if not is_connected(process.pid)]
    if taken := held(own):
        have += taken
        who = f"Gradle's idle daemon ({own.process.pid})" if own else "Kotlin's idle daemon"
        lines.append(f"  + {gb(taken)} GB is held by {who}, which this run will take over")
    if command == "e2e":
        emulator = e2e.Emulator()
        if emulator.find():
            taken = min(EMULATOR_MB, e2e.memory_mb(f"{emulator.pid}/status", "RssAnon") or 0)
            have += taken
            lines.append(f"  + {gb(taken)} GB is held by the emulator kept for this run")
    return Count(need, have, lines)


# --- Stopping daemons nobody is waiting for ------------------------------------------------


class Watch:
    """Finds idle daemons of Fetch that this run cannot take over, and stops them.

    Gradle keeps a daemon that no longer fits, as after a change of org.gradle.jvmargs or of the
    wrapper, for three hours. (It ends what is left over of several that do fit by itself.) One is
    stopped only after WATCH seconds in which it was idle by its own log, with no process of its
    own but Kotlin's daemon, nothing connected to either and next to no CPU time used by either, and
    only if Fetch alone has ever used it, none of whose runs that hold a slot may be about to build
    with it. All of it is looked at once more right before. A build
    that would still connect in the instant between is given another daemon by Gradle's client.
    """

    def __init__(self, settings: Settings):
        self.settings = settings
        self.since: dict[tuple[int, str], tuple[float, int]] = {}

    def is_quiet(self, daemon: Daemon, kotlin: list[Process]) -> bool:
        return (
            daemon.is_idle
            and daemon.users()
            and all(daemon.users())
            and not set(daemon.users()) & set(building())
            and not self.settings.fit_gradle(daemon.process)
            and all(child in kotlin for child in daemon.children)
            and not any(is_connected(process.pid) for process in (daemon.process, *daemon.children))
        )

    def stop_unusable(self, machine: Machine) -> str | None:
        """Stops at most one, and says so."""
        # On a command line that picks its daemon itself, nothing fits and nothing can be told.
        if not self.settings.is_usual:
            return None
        now, seen = time.monotonic(), {}
        for daemon in machine.daemons:
            if not self.is_quiet(daemon, machine.kotlin):
                continue
            key = (daemon.process.pid, daemon.process.started)
            ticks = sum(process.ticks for process in (daemon.process, *daemon.children))
            begun, before = self.since.get(key, (now, ticks))
            if (ticks - before) / os.sysconf("SC_CLK_TCK") > max(now - begun, 1) * IDLE_CPU:
                begun, before = now, ticks
            seen[key] = (begun, before)
        self.since = seen
        for key, (begun, _) in seen.items():
            if now - begun < WATCH:
                continue
            machine.look()
            again = {(daemon.process.pid, daemon.process.started): daemon for daemon in machine.daemons}
            daemon = again.get(key)
            if daemon is None or not self.is_quiet(daemon, machine.kotlin):
                return None
            # Its Kotlin daemon may be compiling for another one, or be of use to this run.
            spare = [] if any(not other.is_idle for other in machine.daemons) else daemon.children
            ending = [daemon.process, *(child for child in spare if not self.settings.fit_kotlin(child))]
            freed = sum(process.memory for process in ending)
            for process in ending:
                if process.is_running():
                    try:
                        os.kill(process.pid, signal.SIGTERM)
                    except ProcessLookupError:
                        pass
            del self.since[key]
            return (
                f"Stopped Gradle's idle daemon {daemon.process.pid}, which held {gb(freed)} GB: only Fetch used it, "
                "and it was started with other settings than this checkout's."
            )
        return None


# --- What dev.sh calls ---------------------------------------------------------------------


def wait(settings: Settings, need: int, command: str, waited: float) -> int:
    machine, watch = Machine(), Watch(settings)
    begun = told = time.monotonic()
    parent = os.getppid()
    is_waiting = False
    while not (now := count(machine, settings, need, command)).is_enough:
        minutes = (waited + time.monotonic() - begun) / 60
        if minutes * 60 >= LIMIT:
            print(f"Gave up after {minutes:.0f} minutes without enough memory for {command} ({now}):", file=sys.stderr)
            print("\n".join(now.lines), file=sys.stderr)
            print("Nothing was built. FETCH_BUILD_MEMORY_MB sets how much a run waits for; 0 turns this off.", file=sys.stderr)
            return 1
        if not is_waiting:
            e2e.say(f"Waiting for memory, for at most {LIMIT // 60} minutes. This {command} would have {now}:")
            e2e.say("\n".join(now.lines))
            is_waiting = True
        elif time.monotonic() - told >= REMIND:
            e2e.say(f"Still waiting for memory after {minutes:.0f} minutes, with {now}:")
            e2e.say("\n".join(now.lines))
            told = time.monotonic()
        if stopped := watch.stop_unusable(machine):
            e2e.say(stopped)
        time.sleep(POLL)
        if os.getppid() != parent:
            return 1  # dev.sh was killed.
        machine.look()
    if is_waiting:
        e2e.say(f"There is enough memory now ({now}).")
    return 0


def main(arguments: list[str]) -> int:
    step, *rest = arguments
    waited = int(rest.pop(0)) if step == "wait" else 0
    command = rest[0]
    try:
        need = needed(command)
        if need == 0 or e2e.memory_mb("meminfo", "MemAvailable") is None:
            return 0
        settings = Settings(rest[1:])
        if step == "wait":
            return wait(settings, need, command, waited)
        now = count(Machine(), settings, need, command)
        if now.is_enough:
            return 0
        e2e.say(f"The memory went to something else meanwhile; giving the slot back. This {command} would have {now}.")
        return NOT_ENOUGH
    except e2e.Failure as failure:
        print(failure, file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
