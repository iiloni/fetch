#!/usr/bin/env python3
"""Prints the path of each changed build input, one per line, until stopped.

`./scripts/dev.sh android --watch` uses this when inotifywait is not installed, so the
live-reload loop works on any Linux or macOS host with Python alone. It polls modification
times and sizes: cheap for a few hundred source files, and needs no extra packages.
"""

from __future__ import annotations

import argparse
import os
import sys
import time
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


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, help="repository root")
    parser.add_argument("--interval", type=float, default=0.5, help="seconds between scans")
    args = parser.parse_args(argv)

    previous = snapshot(args.root)
    try:
        while True:
            time.sleep(args.interval)
            current = snapshot(args.root)
            for path in changes(previous, current):
                print(path, flush=True)
            previous = current
    except (KeyboardInterrupt, BrokenPipeError):
        # The reader is gone or the user stopped the loop; neither is an error here. Point
        # stdout at /dev/null so the interpreter's final flush cannot fail again.
        os.dup2(os.open(os.devnull, os.O_WRONLY), sys.stdout.fileno())
        return 0


if __name__ == "__main__":
    sys.exit(main())
