"""Whether this machine has the memory for one more Fetch build or emulator, for `./scripts/dev.sh`.

    build-memory.py wait <seconds waited before> <command> [its arguments]
    build-memory.py check <command> [its arguments]

FETCH_TURN_DIR is the shared queue's directory, and FETCH_SLOT_LOCK the slot this run holds, if any.
FETCH_RUN_SIZE is `light` for a run that dev.sh knows to need less.
`wait` returns once there is enough, and gives up with status 1 after LIMIT. `check` looks once, and
answers with status 75 if there is not. WORKTREES.md says when dev.sh calls which.

A build needs what it grows to, and a margin (LIGHT, HEAVY). Counted towards that is what is
available, and what an idle Gradle daemon and Kotlin daemon hold that the run will take over, since
its build grows into that memory instead of asking for more. Runs that are already building have
what they grow to set aside, less what their daemons hold by now, so nobody counts on memory that a
build that has just begun is about to take, nor on a daemon that it will be given. That goes for the
builds of Swell too, the owner's other native app: its runs take the same slots, and while its Gradle
and Kotlin settings are the same, both apps' builds are given each other's daemons.

An end-to-end run builds like any other, and later asks for the EMULATOR_NEED_MB of its emulator
(wait_for_emulator, for e2e.py), which can take over nothing. The emulators of all checkouts have
EMULATOR_MB each set aside, less what they hold by now: those that are up, and that of the run whose
turn it is from when it begins to ask.

What Gradle's daemons are doing is read from the logs they keep, what they hold from /proc, which
runs are building from the slots of the shared queue, and whose turn it is with the emulator from a
lock beside those. Whatever cannot be read or is not recognized counts as taken. Without
/proc/meminfo there is no check at all.
"""

import os
import re
import shlex
import shutil
import signal
import sys
import time
from dataclasses import dataclass, field
from itertools import zip_longest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "scripts"))
import e2e  # noqa: E402

PROC = e2e.PROC
GRADLE_HOME = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")


@dataclass(frozen=True)
class Size:
    """What a build needs with nothing to take over, and how much of that it may come to hold, in MB.

    The rest is a margin for everything else on the machine.
    """

    need: int
    run: int


# A debug APK or a few test classes: measured at up to 5.5 GB.
LIGHT = Size(9 * 1024, 6 * 1024)
# Release builds, lint and whole modules' tests: up to 8.8 GB, one after the other in the same daemons.
HEAVY = Size(10 * 1024, 9 * 1024)
# What dev.sh puts after the command in the note of a light run's slot. Any other counts as heavy.
LIGHT_MARK = "(light)"
# The same for an emulator, which grows for as long as its run tests.
EMULATOR_NEED_MB = 9 * 1024
EMULATOR_MB = 7 * 1024
# A smaller machine never has that much. Its builds and emulators make do with half of it.
MAX_SHARE = 0.5

# Seconds.
POLL = 2 * e2e.LOOK
REMIND = 5 * 60
LIMIT = 60 * 60
# How long builds leave a waiting emulator its memory. Without that, builds that take over each
# other's daemons could keep it waiting forever; without an end, a build could wait for an emulator
# that waits for what only that build would use.
PRIORITY = 30 * 60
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


def native_app(root: Path) -> str | None:
    """Which of the apps whose builds share daemons [root] is a checkout of: `fetch` or `swell`.

    Swell was called Audio, and its older checkouts still have that name.
    """
    try:
        settings = (root / "settings.gradle.kts").read_text()
    except OSError:
        return None
    match = re.search(r'^rootProject\.name = "(fetch|swell|audio)"', settings, re.MULTILINE)
    if not match:
        return None
    return "swell" if match[1] == "audio" else match[1]


def native_root(directory: str) -> Path | None:
    """The checkout of Fetch or Swell that [directory] is in."""
    path = Path(directory)
    return next((candidate.resolve() for candidate in (path, *path.parents) if native_app(candidate)), None)


def gradle_property(name: str, root: Path) -> str | None:
    """[name] as Gradle reads it in [root]: the user's own gradle.properties go before the project's."""
    for file in (GRADLE_HOME / "gradle.properties", root / "gradle.properties"):
        try:
            found = re.findall(rf"^\s*{re.escape(name)}\s*[=:]\s*(.*?)\s*$", file.read_text(), re.MULTILINE)
        except OSError:
            continue
        if found:
            return found[-1]
    return None


def text_in(file: Path, pattern: str) -> str | None:
    try:
        match = re.search(pattern, file.read_text(), re.MULTILINE)
    except OSError:
        return None
    return match[1] if match else None


class Settings:
    """What a daemon must have been started with for this run, or one in [root], to be given it."""

    def __init__(self, arguments: list[str], root: Path | None = None):
        root = root or ROOT
        self.gradle = text_in(root / "gradle/wrapper/gradle-wrapper.properties", r"^distributionUrl=.*/gradle-([\d.]+)-")
        self.kotlin = text_in(root / "gradle/libs.versions.toml", r'^kotlin = "(.+)"')
        self.options = set(shlex.split(gradle_property("org.gradle.jvmargs", root) or ""))
        # Kotlin's daemon is started with Gradle's options if it has none of its own.
        kotlin = gradle_property("kotlin.daemon.jvmargs", root)
        self.kotlin_options = {
            option for option in (self.options if kotlin is None else shlex.split(kotlin)) if option.startswith("-X")
        }
        home = gradle_property("org.gradle.java.home", root) or os.environ.get("JAVA_HOME")
        self.java = os.path.realpath(f"{home}/bin/java" if home else shutil.which("java") or "")
        # Anything that picks a daemon some other way. Then none is counted on.
        given = arguments + shlex.split(os.environ.get("GRADLE_OPTS", ""))
        special = r"--(no-)?daemon$|-D(org\.gradle\.(jvmargs|java\.home|daemon))\b|-[DP]kotlin\.daemon\b"
        self.is_usual = not any(re.match(special, argument) for argument in given)

    def share_daemons(self, other: "Settings") -> bool:
        names = ("gradle", "kotlin", "options", "kotlin_options", "java")
        return all(getattr(self, name) == getattr(other, name) for name in names)

    def fit_gradle(self, process: Process) -> bool:
        if not self.is_usual or process.args[-1] != self.gradle or os.path.realpath(process.args[0]) != self.java:
            return False
        options = process.args[1 : process.args.index("-cp")] if "-cp" in process.args else []
        # Gradle's own, and the locale's.
        added = ("--add-opens", "--add-exports", "-Duser.")
        return {option for option in options if not option.startswith(added)} == self.options

    def fit_kotlin(self, process: Process) -> bool:
        """Kotlin's daemon may stay for the next build after the Gradle daemon that started it."""
        return (
            self.is_usual
            and os.path.realpath(process.args[0]) == self.java
            and self.kotlin_options <= set(process.args)
            and any(f"kotlin-compiler-embeddable-{self.kotlin}.jar" in argument for argument in process.args)
        )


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
        """The checkout of Fetch or Swell it builds, or built last."""
        return native_root(self.log.directories[-1]) if self.log.directories else None

    def users(self) -> list[Path | None]:
        """The checkouts of Fetch and Swell that built with it, and None for another project's directory.

        Without those that are gone, as a worktree is after its merge: they have no use for it now.
        """
        roots = [(name, native_root(name)) for name in self.log.directories]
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


def held_slots() -> list[tuple[Path, str, str, str]]:
    """The slots held by others: the lock, its note, and the command and checkout in that.

    Only looks at the kernel's list of locks. Trying the locks themselves would take a free slot
    from another repo's run for a moment.
    """
    directory, own = Path(os.environ["FETCH_TURN_DIR"]), os.environ.get("FETCH_SLOT_LOCK")
    try:
        locks = (PROC / "locks").read_text()
    except OSError:
        return []
    device = filesystem(directory)
    listed = re.findall(r"^\d+: FLOCK .*? (\w+:\w+):(\d+) ", locks, re.MULTILINE)
    held = {int(inode) for on, inode in listed if device in (None, on)}
    found = []
    for lock in sorted(directory.glob("slot-*.lock")):
        try:
            if str(lock) == own or lock.stat().st_ino not in held:
                continue
            note = lock.read_text().strip()
        except OSError:
            continue
        match = re.fullmatch(r"(.+?) in (/.*) since \d\d:\d\d", note)
        found.append((lock, note, *(match.groups() if match else ("", ""))))
    return found


def building() -> dict[Path, tuple[str, Size]]:
    """The runs of Fetch and Swell that hold a slot of the shared queue and will build, or do.

    By checkout: note and size. Swell marks its light runs as dev.sh does here.
    """
    found = {}
    for lock, note, command, directory in held_slots():
        root = native_root(directory) if directory else None
        # Older versions of e2e.py keep their slot for the emulator, and say when their build is done.
        if root and lock.name != e2e.EMULATOR_SLOT and not command.endswith(e2e.BUILT):
            found[root] = (note, LIGHT if command.endswith(LIGHT_MARK) else HEAVY)
    return found


def emulators() -> dict[str, int]:
    """What the emulators of end-to-end runs may yet take, in MB, each by what to call it."""
    growing = {}
    for pid, avd in e2e.running_emulators().items():
        if avd.startswith(e2e.AVD_PREFIX):
            held = e2e.memory_mb(f"{pid}/status", "RssAnon") or 0
            growing[avd] = max(0, EMULATOR_MB - held)
    named = {f"the emulator {avd}": still for avd, still in growing.items()}
    for lock, _, _, root in held_slots():
        # Its emulator may only be about to start.
        if lock.name == e2e.EMULATOR_SLOT and e2e.avd_name(root) not in growing:
            named[f"the emulator of e2e in {root or 'another checkout'}"] = EMULATOR_MB
    return named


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


def at_most_a_share(need: int) -> int:
    total = e2e.memory_mb("meminfo", "MemTotal")
    return need if total is None else min(need, int(total * MAX_SHARE))


def grows_to(size: Size) -> int:
    """What a build may come to hold: on a smaller machine, less by as much as it waits for less."""
    return at_most_a_share(size.need) * size.run // size.need


def own_size() -> Size:
    return LIGHT if os.environ.get("FETCH_RUN_SIZE") == "light" else HEAVY


def needed() -> int:
    """What this run's build needs."""
    chosen = os.environ.get("FETCH_BUILD_MEMORY_MB")
    if chosen is not None:
        if not re.fullmatch(r"\d+", chosen):
            raise e2e.Failure("FETCH_BUILD_MEMORY_MB must be a number of megabytes; 0 turns the check off.")
        return int(chosen)
    return at_most_a_share(own_size().need)


def count(machine: Machine, settings: Settings, need: int, for_emulator: bool = False) -> Count:
    """What there is for this run's build, which needs [need], or for an emulator."""
    have = machine.available
    lines = [f"  {gb(have)} GB is available"]
    # One Kotlin daemon to a build, those that build first.
    kotlin = sorted((process for process in machine.kotlin if settings.fit_kotlin(process)), key=lambda p: p.memory)
    # Between two compilations nothing tells whose a Kotlin daemon is, so none counts while another
    # project builds: Kotlin gives a build any daemon with at least the memory it asks for.
    if any(not d.is_idle and d.root is None for d in machine.daemons):
        kotlin = []

    def held(run: int, daemon: Daemon | None, compiler: Process | None) -> int:
        """What a build's daemons hold of what it may come to: no more than that is ever given back."""
        return min(run, (daemon.memory if daemon else 0) + (compiler.memory if compiler else 0))

    ahead = building()
    for daemon in machine.daemons:
        root = daemon.root
        if root and not daemon.is_idle:
            # One without a slot is not known to be light.
            note, size = ahead.pop(root, None) or (f"a build in {root}", HEAVY)
            still = grows_to(size) - held(grows_to(size), daemon, kotlin.pop() if kotlin else None)
            have -= still
            lines.append(f"  - {gb(still)} GB may yet go to {note}")
    # Neither Gradle nor Kotlin says which daemon it will give out. The least is left if they are the
    # smallest ones, and the larger of those go to the run that grows the least.
    idle = sorted(
        (d for d in machine.daemons if d.is_idle and settings.fit_gradle(d.process) and all(d.users())),
        key=lambda daemon: daemon.memory,
    )
    own = grows_to(own_size())
    # Swell moves to a new Gradle or Kotlin on its own. Its runs are then given none of these.
    apart = {r for r in ahead if native_app(r) == "swell" and not settings.share_daemons(Settings([], r))}
    runs = [(grows_to(size), root) for root, (_, size) in ahead.items() if root not in apart]
    if not for_emulator:
        runs.append((own, None))
    runs.sort(key=lambda run: run[0])
    daemons, compilers = (list(reversed(found[: len(runs)])) for found in (idle, kotlin))
    given = {root: pair for (_, root), *pair in zip_longest(runs, daemons, compilers)}
    for root, (note, size) in ahead.items():
        still = grows_to(size) - held(grows_to(size), *given.get(root, (None, None)))
        have -= still
        lines.append(f"  - {gb(still)} GB will go to {note}")
    for emulator, still in emulators().items():
        have -= still
        lines.append(f"  - {gb(still)} GB may yet go to {emulator}")
    if for_emulator:
        return Count(at_most_a_share(EMULATOR_NEED_MB), have, lines)
    daemon, compiler = given[None]
    # Nor does one that something is connected to now.
    if compiler and is_connected(compiler.pid):
        compiler = None
    if taken := held(own, daemon, compiler):
        have += taken
        who = f"Gradle's idle daemon ({daemon.process.pid})" if daemon else "Kotlin's idle daemon"
        lines.append(f"  + {gb(taken)} GB is held by {who}, which this run will take over")
    return Count(need, have, lines)


# --- Making room ---------------------------------------------------------------------------


class Watch:
    """Finds idle daemons of Fetch that this run cannot take over, and stops them.

    Gradle keeps a daemon that no longer fits, as after a change of org.gradle.jvmargs or of the
    wrapper, until its idle limit, 20 minutes (gradle.properties) or 3 hours. (It ends what is left
    over of several that do fit by itself.) One is stopped only after WATCH seconds in which it was
    idle by its own log, with no process of its own but Kotlin's daemon, nothing connected to either
    and next to no CPU time used by either, and only if Fetch alone has ever used it, none of whose
    runs that hold a slot may be about to build with it. All of it is looked at once more right
    before. A build that would still connect in the instant between is given another daemon by
    Gradle's client.

    Swell's script never stops a daemon and counts on those of Fetch, so one that a checkout of Swell
    has used is left to its idle limit, and none is stopped while a run of Swell in a slot has yet to
    be given one.

    An emulator can take over no daemon, so [for_emulator] one that fits is stopped too, once every
    run in a slot has the daemon it builds with. To a build that waits, what it held counts as much
    once it is free.
    """

    def __init__(self, settings: Settings, for_emulator: bool = False):
        self.settings = settings
        self.for_emulator = for_emulator
        self.since: dict[tuple[int, str], tuple[float, int]] = {}

    def is_spare(self, daemon: Daemon, machine: Machine) -> bool:
        """Whether neither this run nor one that holds a slot may be given [daemon]."""
        waiting = set(building()) - {other.root for other in machine.daemons if not other.is_idle}
        if self.for_emulator:
            return not waiting
        # One that does not fit here may fit there.
        if any(native_app(root) == "swell" for root in waiting):
            return False
        return not set(daemon.users()) & set(building()) and not self.settings.fit_gradle(daemon.process)

    def is_quiet(self, daemon: Daemon, machine: Machine) -> bool:
        return (
            daemon.is_idle
            and daemon.users()
            and all(root and native_app(root) == "fetch" for root in daemon.users())
            and self.is_spare(daemon, machine)
            and all(child in machine.kotlin for child in daemon.children)
            and not any(is_connected(process.pid) for process in (daemon.process, *daemon.children))
        )

    def stop_unusable(self, machine: Machine) -> str | None:
        """Stops at most one, and says so."""
        # On a command line that picks its daemon itself, nothing fits and nothing can be told.
        if not self.settings.is_usual:
            return None
        now, seen = time.monotonic(), {}
        for daemon in sorted(machine.daemons, key=lambda daemon: -daemon.memory):
            if not self.is_quiet(daemon, machine):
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
            if daemon is None or not self.is_quiet(daemon, machine):
                return None
            # Its Kotlin daemon may be compiling for another one, or be of use to this run.
            spare = [] if any(not other.is_idle for other in machine.daemons) else daemon.children
            useless = [child for child in spare if self.for_emulator or not self.settings.fit_kotlin(child)]
            ending = [daemon.process, *useless]
            freed = sum(process.memory for process in ending)
            for process in ending:
                if process.is_running():
                    try:
                        os.kill(process.pid, signal.SIGTERM)
                    except ProcessLookupError:
                        pass
            del self.since[key]
            why = (
                "an emulator needs the memory"
                if self.for_emulator
                else "it was started with other settings than this checkout's"
            )
            return (
                f"Stopped Gradle's idle daemon {daemon.process.pid}, which held {gb(freed)} GB: only Fetch used it, "
                f"and {why}."
            )
        return None


class Emulators:
    """Ends emulators left up by `--keep` for a build that waits, as runs in line for one do."""

    def __init__(self, need: int, command: str):
        self.need = need
        self.command = command
        self.unused = e2e.Unused()

    def stop_kept(self, have: int) -> str | None:
        """Stops at most one, and says so."""
        own = e2e.Emulator()
        # The run that builds here would use it, but starts another sooner than it waits for the memory.
        # No other run of this checkout does: dev.sh has them one after the other.
        if self.command == "e2e" and own.find():
            held = e2e.memory_mb(f"{own.pid}/status", "RssAnon") or 0
            if have + max(EMULATOR_MB, held) >= self.need:
                own.stop()
                return "Stopped the emulator kept by an earlier run: this build needs its memory."
        return self.unused.end_forgotten(Path(os.environ["FETCH_TURN_DIR"]))


# --- Waiting -------------------------------------------------------------------------------


def wait(who: str, look, make_room, waited: float = 0, is_over=lambda: False) -> bool:
    """Waits until [look] counts enough, and has [make_room] see to that meanwhile."""
    begun = told = time.monotonic()
    is_waiting = False
    while not (now := look()).is_enough:
        minutes = (waited + time.monotonic() - begun) / 60
        if minutes * 60 >= LIMIT:
            print(f"Gave up after {minutes:.0f} minutes without enough memory for {who} ({now}):", file=sys.stderr)
            print("\n".join(now.lines), file=sys.stderr)
            print("FETCH_BUILD_MEMORY_MB sets how much a build waits for; 0 turns this off.", file=sys.stderr)
            return False
        if not is_waiting:
            e2e.say(f"Waiting for memory, for at most {LIMIT // 60} minutes. This {who} would have {now}:")
            e2e.say("\n".join(now.lines))
            is_waiting = True
        elif time.monotonic() - told >= REMIND:
            e2e.say(f"Still waiting for memory after {minutes:.0f} minutes, with {now}:")
            e2e.say("\n".join(now.lines))
            told = time.monotonic()
        if stopped := make_room(now):
            e2e.say(stopped)
        time.sleep(POLL)
        if is_over():
            return False
    if is_waiting:
        e2e.say(f"There is enough memory now ({now}).")
    return True


def wait_for_build(settings: Settings, need: int, command: str, waited: float) -> bool:
    machine, watch, kept = Machine(), Watch(settings), Emulators(need, command)
    parent = os.getppid()

    def look() -> Count:
        machine.look()
        return count(machine, settings, need)

    def make_room(now: Count) -> str | None:
        return watch.stop_unusable(machine) or kept.stop_kept(now.have)

    # Its parent is dev.sh, which may be killed.
    return wait(command, look, make_room, waited, is_over=lambda: os.getppid() != parent)


def wait_for_emulator(slot: "e2e.EmulatorSlot") -> bool:
    """Waits for the memory of an emulator, for the run whose turn it is, and marks it as taken in [slot].

    The run holds [slot] already, so builds leave it that memory from now on. It looks, and says that
    its emulator starts, under the lock that builds take for their last look (dev.sh): those of older
    scripts go by what it says.
    """
    need = needed()
    if need == 0 or e2e.memory_mb("meminfo", "MemAvailable") is None:
        slot.note(is_starting=True)
        return True
    settings = Settings([])
    machine, watch = Machine(), Watch(settings, for_emulator=True)
    begun = time.monotonic()

    def look() -> Count:
        with slot.looking():
            machine.look()
            now = count(machine, settings, need, for_emulator=True)
            if now.is_enough:
                slot.take()
                slot.note(is_starting=True)
            elif time.monotonic() - begun >= PRIORITY:
                slot.give_up()
            return now

    return wait("emulator", look, lambda _: watch.stop_unusable(machine))


# --- What dev.sh calls ---------------------------------------------------------------------


def main(arguments: list[str]) -> int:
    step, *rest = arguments
    waited = int(rest.pop(0)) if step == "wait" else 0
    command = rest[0]
    try:
        need = needed()
        if need == 0 or e2e.memory_mb("meminfo", "MemAvailable") is None:
            return 0
        settings = Settings(rest[1:])
        if step == "wait":
            return 0 if wait_for_build(settings, need, command, waited) else 1
        now = count(Machine(), settings, need)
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
