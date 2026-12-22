#!/usr/bin/env python3
"""Prints the path of each changed build input, one per line, until stopped.

`./scripts/dev.sh android --watch` uses this when inotifywait is not installed, so the
live-reload loop works on any Linux or macOS host with Python alone. It polls modification
times and sizes: cheap for a few hundred source files, and needs no extra packages.

An empty line says that the first scan is done, so any later change will be seen. The paths of
one burst of saves are then printed together, once the files have stopped changing.
"""

from __future__ import annotations

import argparse
import os
import sys
import time
from collections.abc import Iterable, Iterator
from pathlib import Path

# Directories never worth descending into, wherever they appear.
SKIPPED_DIRS = frozenset({"build", ".gradle", ".git", ".kotlin", ".idea", ".cxx"})
# Build files whose edits change the APK, relative to the repository root.
BUILD_FILES = (
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "gradle/libs.versions.toml",
    "app/build.gradle.kts",
)

# Scans in a row without a change that end a burst. Counting scans rather than seconds keeps a
# burst whole when a busy machine delays the scans themselves.
SETTLED_SCANS = 2

Snapshot = dict[str, tuple[int, int]]


def watched_roots(root: Path) -> tuple[list[Path], list[Path]]:
    """Returns the source directories to walk and the single files to check."""
    modules = [root / "app"] + sorted(p for p in (root / "core").glob("*") if p.is_dir())
    directories = [m / "src" for m in modules]
    files = [root / f for f in BUILD_FILES]
    files += [m / "build.gradle.kts" for m in modules if m.name != "app"]
    return directories, files


def snapshot(root: Path) -> Snapshot:
    """Maps every watched file to its modification time and size."""
    result: Snapshot = {}
    directories, files = watched_roots(root)

    def record(path: str) -> None:
        try:
            info = os.stat(path)
        except OSError:
            return
        result[path] = (info.st_mtime_ns, info.st_size)

    for directory in directories:
        for current, dirs, names in os.walk(directory):
            dirs[:] = [d for d in dirs if d not in SKIPPED_DIRS]
            for name in names:
                record(os.path.join(current, name))
    for file in files:
        record(str(file))
    return result


def changes(before: Snapshot, after: Snapshot) -> list[str]:
    """Paths added, removed or modified between two snapshots, sorted."""
    return sorted(path for path in before.keys() | after.keys() if before.get(path) != after.get(path))


def scans(root: Path, interval: float) -> Iterator[Snapshot]:
    """Takes a snapshot every interval, forever."""
    while True:
        time.sleep(interval)
        yield snapshot(root)


def bursts(previous: Snapshot, snapshots: Iterable[Snapshot]) -> Iterator[list[str]]:
    """Groups the changes since previous into bursts, each ended by SETTLED_SCANS quiet scans."""
    pending: set[str] = set()
    quiet = 0
    for current in snapshots:
        changed = changes(previous, current)
        previous = current
        if changed:
            pending.update(changed)
            quiet = 0
        elif pending:
            quiet += 1
            if quiet == SETTLED_SCANS:
                yield sorted(pending)
                pending.clear()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, help="repository root")
    parser.add_argument("--interval", type=float, default=0.5, help="seconds between scans")
    args = parser.parse_args(argv)

    try:
        first = snapshot(args.root)
        print(flush=True)
        for burst in bursts(first, scans(args.root, args.interval)):
            print("\n".join(burst), flush=True)
        return 0
    except (KeyboardInterrupt, BrokenPipeError):
        # The reader is gone or the user stopped the loop; neither is an error here. Point
        # stdout at /dev/null so the interpreter's final flush cannot fail again.
        os.dup2(os.open(os.devnull, os.O_WRONLY), sys.stdout.fileno())
        return 0


if __name__ == "__main__":
    sys.exit(main())
