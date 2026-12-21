"""Tests for scripts/geckoview-bump.py, the weekly GeckoView bump's helper. No network."""

import importlib.util
import io
import os
import shutil
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "geckoview-bump.py"
spec = importlib.util.spec_from_file_location("geckoview_bump", SCRIPT)
bump = importlib.util.module_from_spec(spec)
# Dataclasses look their module up in sys.modules while it executes (Python 3.14 needs it).
sys.modules[spec.name] = bump
spec.loader.exec_module(bump)

CATALOG = (ROOT / "gradle" / "libs.versions.toml").read_text(encoding="utf-8")

METADATA = """<?xml version='1.0' encoding='utf-8'?>
<metadata><groupId>org.mozilla.geckoview</groupId><artifactId>geckoview</artifactId>
<versioning><latest>163.0.20270112000000</latest><release>163.0.20270112000000</release><versions>
<version>99.0.20220411174855</version>
<version>162.0.20261204170453</version>
<version>162.0.20261214154921</version>
<version>163.0.20270112000000</version>
<version>163.0.20270105000000</version>
<version>164.0a1</version>
<version>163.0.2027</version>
</versions></versioning></metadata>
"""


def pom(kotlin="2.4.21"):
    dependency = (
        f"<dependency><groupId>org.jetbrains.kotlin</groupId><artifactId>kotlin-stdlib</artifactId>"
        f"<version>{kotlin}</version><scope>compile</scope></dependency>"
        if kotlin
        else ""
    )
    return (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<project xmlns="http://maven.apache.org/POM/4.0.0"><dependencies>'
        "<dependency><groupId>androidx.core</groupId><artifactId>core</artifactId><version>1.19.1</version></dependency>"
        f"{dependency}</dependencies></project>"
    )


def properties(sdk="37", minor="2"):
    return f"aarFormatVersion=1.0\naarMetadataVersion=1.0\nminCompileSdk={sdk}\nminCompileMinorSdk={minor}\n"


class VersionsTest(unittest.TestCase):
    def test_lists_only_release_versions(self):
        versions = bump.parse_metadata(METADATA)
        self.assertNotIn("164.0a1", versions)
        self.assertNotIn("163.0.2027", versions)
        self.assertEqual(len(versions), 5)

    def test_picks_the_newest_after_the_pin_numerically(self):
        versions = bump.parse_metadata(METADATA)
        self.assertEqual(bump.newest_after(versions, "162.0.20261214154921"), "163.0.20270112000000")
        self.assertEqual(bump.newest_after(["100.0.20220101000000"], "99.0.20220411174855"), "100.0.20220101000000")
        self.assertIsNone(bump.newest_after(versions, "163.0.20270112000000"))
        self.assertIsNone(bump.newest_after(["162.0.20261204170453"], "162.0.20261214154921"))
        with self.assertRaises(bump.BumpError):
            bump.newest_after(versions, "162.0")


class CatalogTest(unittest.TestCase):
    def test_reads_the_real_catalog(self):
        versions = bump.catalog_versions(CATALOG)
        bump.version_key(versions["geckoview"])
        self.assertIn("kotlin", versions)
        self.assertIn("compileSdkMinor", versions)

    def test_changes_only_the_version_line(self):
        updated = bump.set_catalog_version(CATALOG, "geckoview", "163.0.20270112000000")
        changed = [(a, b) for a, b in zip(CATALOG.splitlines(), updated.splitlines()) if a != b]
        self.assertEqual(len(changed), 1)
        self.assertEqual(changed[0][1], 'geckoview = "163.0.20270112000000"')
        self.assertIn('version.ref = "geckoview"', updated)

    def test_refuses_an_ambiguous_catalog(self):
        with self.assertRaises(bump.BumpError):
            bump.set_catalog_version('[versions]\na = "1"\n', "geckoview", "1")
        with self.assertRaises(bump.BumpError):
            bump.set_catalog_version('geckoview = "1"\ngeckoview = "2"\n', "geckoview", "3")
        with self.assertRaises(bump.BumpError):
            bump.catalog_versions("[libraries]\n")


class RequirementsTest(unittest.TestCase):
    catalog = {"kotlin": "2.4.21", "compileSdk": "37", "compileSdkMinor": "2"}

    def test_reads_the_pom_and_aar_metadata(self):
        self.assertEqual(bump.pom_kotlin(pom()), "2.4.21")
        self.assertIsNone(bump.pom_kotlin(pom(kotlin=None)))
        self.assertEqual(bump.min_compile_sdk(bump.parse_properties(properties())), (37, 2))
        self.assertEqual(bump.min_compile_sdk(bump.parse_properties("minCompileSdk=36\n")), (36, 0))
        self.assertIsNone(bump.min_compile_sdk({}))

    def test_compares_kotlin_releases(self):
        self.assertGreater(bump.numeric_version("2.5.0"), bump.numeric_version("2.4.21"))
        self.assertEqual(bump.numeric_version("2.5"), (2, 5, 0))
        self.assertEqual(bump.numeric_version("2.5.0-RC2"), (2, 5, 0))

    def test_nothing_to_do_when_fetch_already_meets_both(self):
        actions, passed = bump.compatibility(self.catalog, bump.Requirements("2.4.20", (37, 1), []))
        self.assertEqual(actions, [])
        self.assertEqual(len(passed), 2)

    def test_names_what_a_newer_kotlin_or_compile_sdk_needs(self):
        actions, _ = bump.compatibility(self.catalog, bump.Requirements("2.5.0", (37, 3), []))
        self.assertEqual(len(actions), 2)
        self.assertIn("Raise `kotlin`", actions[0])
        self.assertIn("2.5.0", actions[0])
        self.assertIn("`platforms;android-37.3`", actions[1])
        actions, _ = bump.compatibility(self.catalog, bump.Requirements("2.4.21", (38, 0), []))
        self.assertIn("minCompileSdk` 38.0", actions[0])

    def test_unknown_requirements_are_flagged_not_assumed(self):
        actions, _ = bump.compatibility(self.catalog, bump.Requirements(None, None, []))
        self.assertEqual(len(actions), 2)
        actions, _ = bump.compatibility(self.catalog, bump.Requirements("2.4.21", None, ["Could not read it"]))
        self.assertEqual(actions, ["Could not read it"])

    def test_body_mentions_a_new_major(self):
        body = bump.render_body("162.0.20261214154921", "163.0.20270112000000", ["Raise it"], ["fine"])
        self.assertIn("`162.0.20261214154921` to `163.0.20270112000000`", body)
        self.assertIn("new major (163)", body)
        self.assertIn("**Needs attention before merging:**\n\n- Raise it", body)
        minor = bump.render_body("162.0.20261204170453", "162.0.20261214154921", [], [])
        self.assertNotIn("new major", minor)
        self.assertIn("No other change is needed.", minor)


class FakeResponse(io.BytesIO):
    def __init__(self, data=b"", status=200, headers=None):
        super().__init__(data)
        self.status, self.headers = status, headers or {}

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()


class RangeReaderTest(unittest.TestCase):
    def setUp(self):
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w") as aar:
            aar.writestr("classes.jar", os.urandom(200_000))
            aar.writestr(bump.AAR_METADATA, properties("38", "0"))
        self.data = buffer.getvalue()
        self.ranges = []

    def open_url(self, request, timeout):
        if request.get_method() == "HEAD":
            return FakeResponse(headers={"Content-Length": str(len(self.data))})
        start, end = map(int, request.headers["Range"].removeprefix("bytes=").split("-"))
        self.ranges.append((start, end))
        return FakeResponse(self.data[start : end + 1], status=206)

    def test_reads_the_metadata_entry_through_ranges(self):
        url = f"{bump.MAVEN}/1/geckoview-1.aar"
        with zipfile.ZipFile(io.BufferedReader(bump.RangeReader(url, self.open_url), 1 << 12)) as aar:
            text = aar.read(bump.AAR_METADATA).decode()
        self.assertEqual(bump.min_compile_sdk(bump.parse_properties(text)), (38, 0))
        fetched = sum(end - start + 1 for start, end in self.ranges)
        self.assertLess(fetched, len(self.data) / 4)

    def test_a_server_without_ranges_fails(self):
        def whole(request, timeout):
            if request.get_method() == "HEAD":
                return FakeResponse(headers={"Content-Length": str(len(self.data))})
            return FakeResponse(self.data, status=200)

        with self.assertRaises(bump.BumpError):
            bump.RangeReader(f"{bump.MAVEN}/x.aar", whole).read(10)

    def test_fetches_only_from_geckoviews_maven_directory(self):
        with self.assertRaises(bump.BumpError):
            bump.request("https://example.com/geckoview.aar")
        with self.assertRaises(bump.BumpError):
            bump.request(bump.MAVEN + ".evil.example/x")


class MainTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        self.toml = self.root / "libs.versions.toml"
        self.toml.write_text(CATALOG.replace(bump.catalog_versions(CATALOG)["geckoview"], "162.0.20261214154921"))
        self.output = self.root / "output"
        patcher = mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(self.output)})
        patcher.start()
        self.addCleanup(patcher.stop)

    def text(self, url):
        if url.endswith("maven-metadata.xml"):
            return METADATA
        self.assertEqual(url, f"{bump.MAVEN}/163.0.20270112000000/geckoview-163.0.20270112000000.pom")
        return pom("2.5.0")

    def aar(self, url):
        self.assertTrue(url.endswith("/geckoview-163.0.20270112000000.aar"))
        return properties()

    def main(self, *args):
        with mock.patch("sys.stdout", io.StringIO()):
            return bump.main(["--toml", str(self.toml), *args], text=self.text, aar=self.aar)

    def test_writes_the_bump_body_and_outputs(self):
        body = self.root / "body.md"
        self.main("--write", "--body", str(body))
        self.assertIn('geckoview = "163.0.20270112000000"', self.toml.read_text())
        self.assertIn("kotlin-stdlib` 2.5.0", body.read_text())
        self.assertEqual(
            self.output.read_text(),
            "current=162.0.20261214154921\nversion=163.0.20270112000000\ncompatible=false\n",
        )

    def test_leaves_the_catalog_alone_without_write(self):
        before = self.toml.read_text()
        self.main()
        self.assertEqual(self.toml.read_text(), before)

    def test_up_to_date(self):
        self.toml.write_text(self.toml.read_text().replace("162.0.20261214154921", "163.0.20270112000000"))
        self.main("--write")
        self.assertIn("version=\n", self.output.read_text())

    def test_set_applies_a_chosen_version_offline(self):
        def offline(url):
            raise AssertionError("no network with --set")

        with mock.patch("sys.stdout", io.StringIO()):
            bump.main(["--toml", str(self.toml), "--set", "163.0.20270112000000"], text=offline, aar=offline)
        self.assertIn('geckoview = "163.0.20270112000000"', self.toml.read_text())
        with self.assertRaises(bump.BumpError):
            self.main("--set", "163.0.0\nmalicious")

    def test_unreadable_aar_metadata_still_opens_the_bump(self):
        def broken(url):
            raise OSError("connection reset")

        with mock.patch("sys.stdout", io.StringIO()):
            bump.main(["--toml", str(self.toml), "--body", str(self.root / "b.md")], text=self.text, aar=broken)
        self.assertIn("Could not read the AAR's `minCompileSdk` (connection reset)", (self.root / "b.md").read_text())

    def test_any_aar_failure_still_opens_the_bump(self):
        def no_length(url):
            raise TypeError("int() argument must be a string, not 'NoneType'")

        with mock.patch("sys.stdout", io.StringIO()):
            bump.main(["--toml", str(self.toml), "--body", str(self.root / "b.md")], text=self.text, aar=no_length)
        self.assertIn("Could not read the AAR's `minCompileSdk`", (self.root / "b.md").read_text())

    def test_the_body_is_the_change_section_only(self):
        body = self.root / "b.md"
        self.main("--body", str(body))
        text = body.read_text()
        self.assertTrue(text.startswith("## Change\n"))
        self.assertIn("### Compatibility", text)
        self.assertNotIn("## Validation", text)
        self.assertNotIn("## Review notes", text)


if __name__ == "__main__":
    unittest.main()
