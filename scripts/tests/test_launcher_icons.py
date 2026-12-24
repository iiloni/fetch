"""Tests for the generated launcher icons, and for the manifest entries that show them.

The generator runs in a throwaway repository holding a copy of branding/, so nothing here
writes to the checkout. The manifests are read as sources: the unit tests build only the dev
channel, and these cover what differs on the others.
"""

import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCES = ROOT / "app/src"
ANDROID = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
SUFFIXES = {"stable": "", "preview": "_preview", "dev": "_dev"}


class GeneratorTest(unittest.TestCase):
    def setUp(self):
        self.repo = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.repo, ignore_errors=True)
        (self.repo / "scripts").mkdir()
        shutil.copy2(ROOT / "scripts/generate-launcher-icons.py", self.repo / "scripts")
        shutil.copytree(ROOT / "branding", self.repo / "branding")
        self.res = self.repo / "app/src/main/res"

    def run_generator(self, *args):
        return subprocess.run(
            [sys.executable, "-I", self.repo / "scripts/generate-launcher-icons.py", *args],
            capture_output=True,
            text=True,
        )

    def generate(self):
        result = self.run_generator()
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_every_channels_icons_sit_side_by_side_in_main(self):
        self.generate()
        for suffix in SUFFIXES.values():
            for name in ("ic_launcher_background", "ic_launcher_foreground", "ic_brand"):
                self.assertTrue((self.res / f"drawable/{name}{suffix}.xml").is_file(), name + suffix)
            layers = [
                layer.get(f"{ANDROID}drawable")
                for layer in ET.parse(self.res / f"mipmap-anydpi/ic_launcher{suffix}.xml").getroot()
            ]
            self.assertEqual(
                layers,
                [
                    f"@drawable/ic_launcher_background{suffix}",
                    f"@drawable/ic_launcher_foreground{suffix}",
                    "@drawable/ic_launcher_monochrome",
                ],
            )
        self.assertEqual([path.name for path in (self.repo / "app/src").iterdir()], ["main"])

    def test_each_channel_draws_its_own_icon(self):
        self.generate()
        for name in ("ic_launcher_background", "ic_brand"):
            drawn = {(self.res / f"drawable/{name}{suffix}.xml").read_text() for suffix in SUFFIXES.values()}
            self.assertEqual(len(drawn), 3, name)

    def test_check_passes_once_generated(self):
        self.assertEqual(self.run_generator("--check").returncode, 1)
        self.generate()
        result = self.run_generator("--check")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_check_refuses_a_hand_edit_and_a_missing_icon(self):
        self.generate()
        edited = self.res / "drawable/ic_launcher_background_preview.xml"
        edited.write_text(edited.read_text().replace("#", "#0", 1))
        (self.res / "mipmap-anydpi/ic_launcher_dev.xml").unlink()

        result = self.run_generator("--check")

        self.assertEqual(result.returncode, 1)
        self.assertIn("drawable/ic_launcher_background_preview.xml", result.stderr)
        self.assertIn("mipmap-anydpi/ic_launcher_dev.xml", result.stderr)
        self.generate()
        self.assertEqual(self.run_generator("--check").returncode, 0)

    def test_a_channels_own_copy_is_refused_then_removed(self):
        self.generate()
        # It would replace the shared icon of the same name in that channel's builds.
        copy = self.repo / "app/src/preview/res/drawable/ic_brand.xml"
        copy.parent.mkdir(parents=True)
        copy.write_text("<vector />")

        result = self.run_generator("--check")
        self.assertEqual(result.returncode, 1)
        self.assertIn("app/src/preview/res/drawable/ic_brand.xml", result.stderr)
        self.assertTrue(copy.exists(), "--check writes nothing")

        self.generate()
        self.assertFalse(copy.exists())
        self.assertEqual(self.run_generator("--check").returncode, 0)


class ManifestTest(unittest.TestCase):
    def setUp(self):
        self.application = ET.parse(SOURCES / "main/AndroidManifest.xml").getroot().find("application")

    @staticmethod
    def filters(component):
        return [
            (
                {action.get(f"{ANDROID}name") for action in intents.findall("action")},
                {category.get(f"{ANDROID}name") for category in intents.findall("category")},
            )
            for intents in component.findall("intent-filter")
        ]

    def test_stable_and_preview_give_android_the_stable_icon(self):
        self.assertEqual(self.application.get(f"{ANDROID}icon"), "@mipmap/ic_launcher")
        self.assertEqual(self.application.get(f"{ANDROID}roundIcon"), "@mipmap/ic_launcher")
        for channel in ("stable", "preview"):
            self.assertFalse((SOURCES / channel / "AndroidManifest.xml").exists(), channel)

    def test_dev_replaces_only_the_application_icon(self):
        manifest = ET.parse(SOURCES / "dev/AndroidManifest.xml").getroot()
        self.assertEqual([child.tag for child in manifest], ["application"])
        self.assertEqual(
            manifest[0].attrib,
            {
                f"{ANDROID}icon": "@mipmap/ic_launcher_dev",
                f"{ANDROID}roundIcon": "@mipmap/ic_launcher_dev",
                f"{TOOLS}replace": "android:icon,android:roundIcon",
            },
        )
        # Nor anything in it, but for keeping ML Kit from starting with the app (FET-98).
        self.assertEqual(
            [(child.tag, child.attrib, len(child)) for child in manifest[0]],
            [
                (
                    "provider",
                    {
                        f"{ANDROID}name": "com.google.mlkit.common.internal.MlKitInitProvider",
                        f"{ANDROID}authorities": "${applicationId}.mlkitinitprovider",
                        f"{TOOLS}node": "remove",
                    },
                    0,
                )
            ],
        )

    def test_the_launcher_entries_are_the_aliases_alone(self):
        launcher = ({"android.intent.action.MAIN"}, {"android.intent.category.LAUNCHER"})
        activity = self.application.find("activity")
        self.assertEqual(activity.get(f"{ANDROID}name"), ".MainActivity")
        self.assertNotIn(launcher, self.filters(activity))
        # `dev.sh android`, links and the browser role reach it whichever alias is enabled.
        self.assertEqual(activity.get(f"{ANDROID}exported"), "true")
        self.assertIsNone(activity.get(f"{ANDROID}enabled"))
        self.assertIn("android.intent.action.VIEW", self.filters(activity)[0][0])

        aliases = {alias.get(f"{ANDROID}name"): alias for alias in self.application.findall("activity-alias")}
        self.assertEqual(list(aliases), [".StableIcon", ".PreviewIcon", ".DevIcon"])
        for channel, suffix in SUFFIXES.items():
            alias = aliases[f".{channel.capitalize()}Icon"]
            self.assertEqual(self.filters(alias), [launcher])
            self.assertEqual(alias.get(f"{ANDROID}targetActivity"), ".MainActivity")
            self.assertEqual(alias.get(f"{ANDROID}exported"), "true")
            self.assertEqual(alias.get(f"{ANDROID}enabled"), f"@bool/default_{channel}_icon")
            self.assertEqual(alias.get(f"{ANDROID}icon"), f"@mipmap/ic_launcher{suffix}")
            self.assertEqual(alias.get(f"{ANDROID}roundIcon"), f"@mipmap/ic_launcher{suffix}")

    def test_each_channel_starts_with_its_own_entry_alone(self):
        for channel in SUFFIXES:
            resources = ET.parse(SOURCES / channel / "res/values/app_icons.xml").getroot()
            self.assertEqual(
                {value.get("name"): value.text for value in resources},
                {f"default_{icon}_icon": str(icon == channel).lower() for icon in SUFFIXES},
            )


if __name__ == "__main__":
    unittest.main()
