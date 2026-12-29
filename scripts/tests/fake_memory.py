"""A made-up machine for the tests of scripts/build-memory.py: its memory, processes and Gradle's logs."""

import os
import shutil
from pathlib import Path

JAVA = "/jdk/bin/java"
OPTIONS = ("-XX:+UseParallelGC", "-Xmx6g", "-Dfile.encoding=UTF-8")
FETCH_SETTINGS = 'rootProject.name = "fetch"\n'
SWELL_SETTINGS = '// Known by this name.\nrootProject.name = "swell"\n'
OPENS = "--add-opens=java.base/java.lang=ALL-UNNAMED"


class FakeMachine:
    def __init__(self, root: Path, available_gb: float, total_gb: float = 32):
        self.proc = root / "proc"
        self.gradle_home = root / "gradle"
        self.total_gb = total_gb
        (self.proc / "net").mkdir(parents=True)
        for table in ("tcp", "tcp6"):
            (self.proc / "net" / table).write_text("  sl  local_address rem_address   st\n")
        # The locks are real, those of the private directory the tests queue in.
        if Path("/proc/locks").exists():
            (self.proc / "locks").symlink_to("/proc/locks")
            (self.proc / "self").mkdir()
            (self.proc / "self/mountinfo").symlink_to("/proc/self/mountinfo")
        self.set_available(available_gb)
        self.env = {"FETCH_PROC": str(self.proc), "GRADLE_USER_HOME": str(self.gradle_home)}

    def set_available(self, gb: float):
        # At once, as the kernel's file is never half written.
        new = self.proc / "meminfo.new"
        new.write_text(f"MemTotal: {int(self.total_gb * 2**20)} kB\nMemAvailable: {int(gb * 2**20)} kB\n")
        new.replace(self.proc / "meminfo")

    def process(self, pid: int, args: list[str], gb: float, parent: int = 1, ticks: int = 100):
        directory = self.proc / str(pid)
        (directory / "fd").mkdir(parents=True, exist_ok=True)
        (directory / "cmdline").write_text("\0".join(args) + "\0")
        fields = ["S", str(parent), *["0"] * 9, str(ticks), "0", *["0"] * 6, "777", "0"]
        (directory / "stat").write_text(f"{pid} (java) {' '.join(fields)}")
        (directory / "status").write_text(f"Name:\tjava\nVmRSS:\t99999999 kB\nRssAnon:\t{int(gb * 2**20)} kB\n")

    def gradle(self, pid: int, gb: float, *builds: Path, state: str = "idle", options=OPTIONS, version="9.9.4", **more):
        """Gradle's daemon, which built in [builds] one after the other and is now in [state]."""
        args = [JAVA, OPENS, *options, "-Duser.country=US", "-Duser.variant", "-cp", "/gradle/lib/daemon.jar"]
        self.process(pid, [*args, "org.gradle.launcher.daemon.bootstrap.GradleDaemon", version], gb, **more)
        for number, build in enumerate(builds):
            self.log(pid, "busy", build, version)
            if number < len(builds) - 1 or state == "idle":
                self.log(pid, "idle", version=version)

    def log(self, pid: int, state: str, build: Path | None = None, version="9.9.4"):
        log = self.gradle_home / "daemon" / version / f"daemon-{pid}.out.log"
        log.parent.mkdir(parents=True, exist_ok=True)
        server = "2026-12-24T00:56:26.633-0500 [INFO] [org.gradle.launcher.daemon.server"
        with log.open("a") as file:
            if build:
                file.write(f"{server}.DefaultIncomingConnectionHandler] Received command: Build{{id=1-2, currentDir={build}}}.\n")
            file.write(f"{server}.DaemonRegistryUpdater] Marking the daemon as {state}, address: [1 port:1]\n")

    def kotlin(self, pid: int, gb: float, options=OPTIONS, version="2.4.21", **more):
        args = [JAVA, "-cp", f"/m2/kotlin-compiler-embeddable-{version}.jar:/m2/other.jar", "-ea", *options]
        self.process(pid, [*args, "org.jetbrains.kotlin.daemon.KotlinCompileDaemon", "--daemon-logsPath", "/tmp"], gb, **more)

    def connect(self, pid: int, table: str = "tcp6"):
        """Somebody's connection to [pid]."""
        (self.proc / str(pid) / "fd" / "7").symlink_to(f"socket:[{pid}00]")
        with (self.proc / "net" / table).open("a") as file:
            file.write(f"   0: 0100007F:B4F5 0100007F:9254 01 00000000:00000000 00:00000000 00000000 {os.getuid()} 0 {pid}00 1\n")

    def end(self, pid: int):
        shutil.rmtree(self.proc / str(pid))
