"""Tests for scripts/update-public-suffixes.py. No network."""

import contextlib
import http.client
import importlib.util
import io
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "update-public-suffixes.py"
spec = importlib.util.spec_from_file_location("update_public_suffixes", SCRIPT)
suffixes = importlib.util.module_from_spec(spec)
spec.loader.exec_module(suffixes)

LIST = """\
// VERSION: 2026-01-02_03-04-05_UTC
// COMMIT: 0123abcd

// ===BEGIN ICANN DOMAINS===

// uk : a comment
uk
co.uk
*.sch.uk
*.ck
!www.ck
ac.za
com trailing words are ignored
भारत
公司.cn

// ===END ICANN DOMAINS===
// ===BEGIN PRIVATE DOMAINS===
github.io
example.private-only
// ===END PRIVATE DOMAINS===
"""


class UpdatePublicSuffixesTest(unittest.TestCase):
    def test_keeps_the_last_label_of_every_icann_rule(self):
        self.assertEqual(
            suffixes.top_level_domains(LIST),
            ["ck", "cn", "com", "uk", "xn--h2brj9c", "za"],
        )

    def test_writes_the_license_the_version_and_the_labels(self):
        kotlin = suffixes.render(LIST, minimum=1)
        self.assertIn("Mozilla Public\n// License, v. 2.0", kotlin)
        self.assertIn("// Version: 2026-01-02_03-04-05_UTC\n// Commit: 0123abcd\n", kotlin)
        self.assertIn('"""\nck cn com uk xn--h2brj9c za\n"""', kotlin)

    def test_refuses_a_list_it_does_not_know(self):
        for text in ("", LIST.replace("// ===END ICANN DOMAINS===", ""), LIST.replace("co.uk", "co.u$k")):
            with self.assertRaises(suffixes.ListError):
                suffixes.render(text, minimum=1)

    def test_a_short_list_leaves_the_file_alone(self):
        with tempfile.TemporaryDirectory() as directory:
            source, output = Path(directory, "list.dat"), Path(directory, "Data.kt")
            source.write_text(LIST, encoding="utf-8")
            output.write_text("before", encoding="utf-8")
            with contextlib.redirect_stderr(io.StringIO()) as errors:
                status = suffixes.main(["--from", str(source), "--output", str(output)])
            self.assertEqual(status, 1)
            self.assertIn("Only 6 top-level domains", errors.getvalue())
            self.assertEqual(output.read_text(encoding="utf-8"), "before")

    def test_a_broken_download_is_reported(self):
        broken = (http.client.IncompleteRead(b"// VERSION"), UnicodeDecodeError("utf-8", b"\xff", 0, 1, "bad"))
        for error in broken:
            with self.subTest(error=error), tempfile.TemporaryDirectory() as directory:
                output = Path(directory, "Data.kt")
                with (
                    mock.patch.object(suffixes, "download", side_effect=error),
                    contextlib.redirect_stderr(io.StringIO()) as errors,
                ):
                    status = suffixes.main(["--output", str(output)])
                self.assertEqual(status, 1)
                self.assertIn("Could not update the public suffixes", errors.getvalue())
                self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
