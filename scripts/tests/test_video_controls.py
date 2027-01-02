"""Tests for the built-in extension behind Fetch's video controls (extensions/videocontrols)."""

import json
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXTENSION = ROOT / "core/engine/src/main/assets/extensions/videocontrols"


class VideoControlsExtensionTest(unittest.TestCase):
    def test_the_manifest_names_scripts_that_exist(self):
        manifest = json.loads((EXTENSION / "manifest.json").read_text())
        scripts = manifest["background"]["scripts"] + manifest["content_scripts"][0]["js"]
        for script in scripts:
            self.assertTrue((EXTENSION / script).is_file(), script)

    @unittest.skipUnless(shutil.which("node"), "needs Node")
    def test_its_scripts(self):
        result = subprocess.run(
            ["node", "--test", ROOT / "scripts/tests/video_controls.test.mjs"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
