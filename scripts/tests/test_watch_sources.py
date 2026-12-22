"""Tests for scripts/watch-sources.py, the live-reload loop's polling watcher."""

import importlib.util
import queue
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "watch-sources.py"
spec = importlib.util.spec_from_file_location("watch_sources", SCRIPT)
watch_sources = importlib.util.module_from_spec(spec)
spec.loader.exec_module(watch_sources)


def write(path: Path, text: str = "x") -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    return path


class SnapshotTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(lambda: subprocess.run(["rm", "-rf", str(self.root)], check=True))

    def test_covers_sources_and_gradle_files_only(self):
        watched = [
            write(self.root / "app/src/main/kotlin/A.kt"),
            write(self.root / "core/data/src/main/kotlin/B.kt"),
            write(self.root / "app/build.gradle.kts"),
            write(self.root / "core/engine/build.gradle.kts"),
            write(self.root / "gradle/libs.versions.toml"),
            write(self.root / "settings.gradle.kts"),
        ]
        write(self.root / "app/build/outputs/apk/app.apk")
        write(self.root / "app/src/main/build/generated.kt")
        write(self.root / "docs/spec.md")
        write(self.root / "core/data/schemas/1.json")

        self.assertEqual(set(watch_sources.snapshot(self.root)), {str(p) for p in watched})

    def test_reports_added_modified_and_removed_files(self):
        kept = write(self.root / "app/src/main/Kept.kt")
        edited = write(self.root / "app/src/main/Edited.kt", "a")
        removed = write(self.root / "app/src/main/Removed.kt")
        before = watch_sources.snapshot(self.root)

        edited.write_text("longer")
        removed.unlink()
        added = write(self.root / "core/design/src/main/Added.kt")
        after = watch_sources.snapshot(self.root)

        self.assertEqual(watch_sources.changes(before, after), sorted(map(str, [added, edited, removed])))
        self.assertNotIn(str(kept), watch_sources.changes(before, after))

    def test_prints_each_change_as_a_line(self):
        source = write(self.root / "app/src/main/A.kt")
        process = subprocess.Popen(
            [sys.executable, "-I", str(SCRIPT), str(self.root), "--interval", "0.05"],
            stdout=subprocess.PIPE,
            text=True,
        )
        self.addCleanup(process.stdout.close)
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        lines = queue.Queue()
        threading.Thread(target=lambda: [lines.put(line) for line in process.stdout], daemon=True).start()

        # The empty line promises that edits from here on are seen.
        self.assertEqual(lines.get(timeout=10), "\n")
        source.write_text("changed")
        self.assertEqual(lines.get(timeout=10), f"{source}\n")


class BurstsTest(unittest.TestCase):
    """Snapshots are given as {path: version}; only their differences matter."""

    def bursts(self, *snapshots):
        return list(watch_sources.bursts({}, snapshots))

    def test_changes_in_neighbouring_scans_are_one_burst(self):
        a, ab = {"A": 1}, {"A": 1, "B": 1}
        self.assertEqual(self.bursts(a, ab, ab, ab), [["A", "B"]])

    def test_a_quiet_scan_within_a_burst_does_not_split_it(self):
        a, ab = {"A": 1}, {"A": 1, "B": 1}
        self.assertEqual(self.bursts(a, a, ab, ab, ab), [["A", "B"]])

    def test_a_file_caught_half_written_is_reported_once(self):
        truncated, written = {"A": 0}, {"A": 1}
        self.assertEqual(self.bursts(truncated, written, written, written), [["A"]])

    def test_changes_after_the_files_settled_are_a_new_burst(self):
        a, ab = {"A": 1}, {"A": 1, "B": 1}
        self.assertEqual(self.bursts(a, a, a, ab, ab, ab, ab, ab), [["A"], ["B"]])

    def test_nothing_is_reported_before_the_files_settle(self):
        self.assertEqual(self.bursts({}, {}, {}, {"A": 1}, {"A": 1}), [])


if __name__ == "__main__":
    unittest.main()
