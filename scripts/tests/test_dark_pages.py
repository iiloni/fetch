"""Tests for the built-in extension that darkens pages (core/engine's extensions/darkpages).

Its own scripts run in Node against a stand-in for Gecko; Dark Reader's files are third-party
and must stay as published (THIRD_PARTY_LICENSES/README.md says where each comes from).
"""

import hashlib
import json
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXTENSION = ROOT / "core/engine/src/main/assets/extensions/darkpages"
PINNED = {
    "LICENSE": "f0a5f835174494f8981b2cbb1a34054d4f887a5c865318650d6a17afe1c7850e",
    "dark-sites.config": "805e53968724cd6accf223ac91f171cd1cb01d8845006953e4e874e772a89f41",
    "darkreader.js": "6bc5cb7bc3dd4014902a73898cfad95e07474755d64abbfe9e7bac02c2f59937",
    "detector-hints.config": "b097f482d9669c1e0404f5997b9479a74d0df0211f7da1bbe05512e985d6655f",
    "dynamic-theme-fixes.config": "f5a8576f59f30477673b6ec5f9f0635fba3da70ca0c5838097d5426645500b00",
}


class DarkReaderTest(unittest.TestCase):
    def test_dark_readers_files_are_as_published(self):
        files = {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in (EXTENSION / "darkreader").iterdir()}
        self.assertEqual(files, PINNED)

    def test_the_license_ships_with_the_app_and_is_listed(self):
        shipped = (EXTENSION / "darkreader/LICENSE").read_text()
        self.assertEqual(shipped, (ROOT / "THIRD_PARTY_LICENSES/DarkReader-MIT.txt").read_text())
        self.assertIn("DarkReader-MIT.txt", (ROOT / "THIRD_PARTY_LICENSES/README.md").read_text())


class ExtensionTest(unittest.TestCase):
    def test_the_manifest_names_scripts_that_exist(self):
        manifest = json.loads((EXTENSION / "manifest.json").read_text())
        for script in manifest["background"]["scripts"]:
            self.assertTrue((EXTENSION / script).is_file(), script)

    @unittest.skipUnless(shutil.which("node"), "needs Node")
    def test_its_scripts(self):
        result = subprocess.run(
            ["node", "--test", ROOT / "scripts/tests/dark_pages.test.mjs"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
