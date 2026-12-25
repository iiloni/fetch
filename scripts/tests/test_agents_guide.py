"""AGENTS.md stays short and leads to the rest: every agent session loads it whole."""

import glob
import os
import re
import tempfile
import unittest
from pathlib import Path

MAX_LINES = 200
MAX_BYTES = 16 * 1024

ROOT = Path(__file__).resolve().parents[2]
GUIDE = ROOT / "AGENTS.md"
RULES = ROOT / "docs" / "rules"
MAPS = ROOT / "docs" / "code"


def names_in(directory):
    return sorted(path.name for path in directory.iterdir())


class AgentsGuideTest(unittest.TestCase):
    def assert_short(self, path):
        content = path.read_bytes()
        lines = len(content.decode().removesuffix("\n").split("\n"))
        self.assertTrue(
            lines <= MAX_LINES and len(content) <= MAX_BYTES,
            f"AGENTS.md has {lines} lines and {len(content)} bytes; the limit is {MAX_LINES} lines and "
            f"{MAX_BYTES} bytes. It holds only rules for every task. Move a rule for one area to "
            "docs/rules/<area>.md, a feature's description to docs/code/, and a procedure to its "
            "page in docs/ (docs/ci.md, docs/ai-reviews.md).",
        )

    def test_the_guide_stays_short(self):
        self.assert_short(GUIDE)

    def test_a_guide_over_either_limit_fails_and_says_where_the_text_goes(self):
        help_text = r"docs/rules/<area>\.md.*docs/code/"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "AGENTS.md"
            path.write_text("x\n" * MAX_LINES)
            self.assert_short(path)
            path.write_text("x\n" * (MAX_LINES + 1))
            with self.assertRaisesRegex(AssertionError, help_text):
                self.assert_short(path)
            path.write_text("é" * (MAX_BYTES // 2 + 1), encoding="utf-8")
            with self.assertRaisesRegex(AssertionError, help_text):
                self.assert_short(path)

    # Every agent finds the rules through the guide's table, whose third column names rules and
    # fourth code maps.
    def test_the_guide_lists_every_rules_file_and_each_file_it_lists_exists(self):
        section = GUIDE.read_text(encoding="utf-8").split("## Rules for one area")[1].split("\n## ")[0]
        rows = [
            line
            for line in section.splitlines()
            if line.startswith("| ") and not re.match(r"\| (Area|---)", line)
        ]

        def names(column):
            return [name for row in rows for name in re.findall(r"`(.+?)`", row.split("|")[column])]

        self.assertEqual(sorted(names(3)), names_in(RULES))
        for name in names(4):
            self.assertIn(name, names_in(MAPS), f"docs/code/{name} does not exist.")

    # Claude loads the rules by itself through this link. A copy in its place would drift.
    def test_claude_rules_is_a_link_to_the_rules(self):
        self.assertTrue((ROOT / ".claude" / "rules").is_symlink(), ".claude/rules must link to ../docs/rules.")
        self.assertEqual(os.readlink(ROOT / ".claude" / "rules"), "../docs/rules")

    # A path that matches nothing never loads its file, and nothing else would say so.
    def test_every_rules_file_has_paths_that_match(self):
        for file in RULES.iterdir():
            front_matter = re.match(r'---\npaths:\n((?: {2}- "[^"\n]+"\n)+)---\n', file.read_text(encoding="utf-8"))
            self.assertIsNotNone(front_matter, f'docs/rules/{file.name} must open with paths, each as `  - "glob"`.')
            for pattern in re.findall(r'"(.+)"', front_matter[1]):
                with self.subTest(file=file.name, pattern=pattern):
                    matches = glob.iglob(pattern, root_dir=ROOT, recursive=True)
                    self.assertTrue(
                        any((ROOT / match).is_file() for match in matches),
                        f"{pattern} in docs/rules/{file.name} matches no file.",
                    )


if __name__ == "__main__":
    unittest.main()
