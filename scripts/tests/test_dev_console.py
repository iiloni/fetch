"""Tests for the built-in extension behind the dev console (extensions/devconsole)."""

import json
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXTENSION = ROOT / "core/engine/src/main/assets/extensions/devconsole"


class DevConsoleExtensionTest(unittest.TestCase):
    def setUp(self):
        self.manifest = json.loads((EXTENSION / "manifest.json").read_text())

    def test_the_manifest_names_scripts_that_exist(self):
        for script in self.manifest["background"]["scripts"]:
            self.assertTrue((EXTENSION / script).is_file(), script)

    def test_nothing_runs_in_pages_by_itself_or_talks_to_others(self):
        for key in ("content_scripts", "externally_connectable", "web_accessible_resources"):
            self.assertNotIn(key, self.manifest)
        self.assertNotIn("nativeMessagingFromContent", self.manifest["permissions"])
        scripts = "".join(path.read_text() for path in EXTENSION.glob("*.js"))
        for way_in in ("onMessageExternal", "onConnectExternal", "onUserScript", "storage.local"):
            self.assertNotIn(way_in, scripts)

    @unittest.skipUnless(shutil.which("node"), "needs Node")
    def test_its_scripts(self):
        result = subprocess.run(
            ["node", "--test", ROOT / "scripts/tests/dev_console.test.mjs"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
