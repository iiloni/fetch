"""Tests for the built-in extension that says which sites have cookies (extensions/sitedata)."""

import json
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXTENSION = ROOT / "core/engine/src/main/assets/extensions/sitedata"


class SiteDataExtensionTest(unittest.TestCase):
    def test_the_manifest_names_scripts_that_exist(self):
        manifest = json.loads((EXTENSION / "manifest.json").read_text())
        for script in manifest["background"]["scripts"]:
            self.assertTrue((EXTENSION / script).is_file(), script)

    @unittest.skipUnless(shutil.which("node"), "needs Node")
    def test_its_script(self):
        result = subprocess.run(
            ["node", "--test", ROOT / "scripts/tests/site_data.test.mjs"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
