"""Tests for how scripts/e2e.py finds, picks and shares out the end-to-end tests. They read the real sources of those
tests, unlike test_dev_e2e.py, which is slow and so runs on GitHub only when a script changed (scripts/script-tests.py)."""

import importlib.util
import unittest
from collections import Counter
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]


def load_script():
    spec = importlib.util.spec_from_file_location("e2e", SCRIPTS / "e2e.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class ShardTest(unittest.TestCase):
    def setUp(self):
        self.script = load_script()

    def test_every_run_is_in_exactly_one_shard_and_shards_are_even(self):
        for size in (1, 2, 3, 4, 5, 13, 50):
            tests = [f"Test{number % 7}#t{number}" for number in range(size)]
            for repeat in (1, 2, 3, 20):
                for count in (1, 2, 3, 4, 7):
                    with self.subTest(size=size, repeat=repeat, count=count):
                        # Whatever order a runner's own build lists them in.
                        shards = [
                            self.script.share(tests[index:] + tests[:index], repeat, (index, count))
                            for index in range(1, count + 1)
                        ]
                        runs = Counter(run for shard in shards for run in shard)
                        self.assertEqual(runs, Counter((n, test) for n in range(1, repeat + 1) for test in tests))
                        sizes = [len(shard) for shard in shards]
                        self.assertLessEqual(max(sizes) - min(sizes), 1)

    def test_a_tests_repeats_are_spread_over_the_shards(self):
        tests = ["A#slow", "B#one", "C#two", "D#three"]
        for index in range(1, 5):
            runs = Counter(test for _, test in self.script.share(tests, 20, (index, 4)))
            self.assertEqual(set(runs.values()), {5})
            self.assertEqual(set(runs), set(tests))

    def test_without_a_shard_the_order_stays(self):
        self.assertEqual(self.script.share(["b", "a"], 2, None), [(1, "b"), (1, "a"), (2, "b"), (2, "a")])

    def test_a_targeted_run_has_a_runner_for_every_12_tests(self):
        for chosen, expected in ((1, 1), (12, 1), (13, 2), (24, 2), (25, 3), (36, 3), (37, 4), (156, 4)):
            with self.subTest(chosen=chosen):
                self.assertEqual(self.script.runners_for(chosen, 1, 157), expected)

    def test_the_full_set_has_every_runner(self):
        self.assertEqual(self.script.RUNNERS, 4)
        # Also with so few tests that 12 each would need fewer, and with sources in which no test was found,
        # which leave it to the build's own list.
        for tests in (157, 20, 0):
            for repeat in (1, 3):
                with self.subTest(tests=tests, repeat=repeat):
                    self.assertEqual(self.script.runners_for(tests, repeat, tests), 4)

    def test_repeats_have_as_few_runners_as_have_no_more_each_than_in_the_full_set(self):
        # A quarter of 157 is 40.
        for chosen, repeat, expected in ((1, 20, 1), (20, 2, 1), (13, 3, 1), (1, 41, 2), (21, 2, 2), (40, 3, 3), (1, 121, 4), (50, 20, 4)):
            with self.subTest(chosen=chosen, repeat=repeat):
                self.assertEqual(self.script.runners_for(chosen, repeat, 157), expected)

    def test_a_filter_has_one_name_or_several(self):
        tests = ["A#one", "A#two", "B#one", "C#three"]
        for text, expected in (
            ("", tests),
            ("a#ONE", ["A#one"]),
            ("B,A", ["A#one", "A#two", "B#one"]),
            # A test that two names match still runs once.
            ("A,#one", ["A#one", "A#two", "B#one"]),
            (" three , A#two, ", ["A#two", "C#three"]),
        ):
            with self.subTest(text):
                self.assertEqual(self.script.matching(tests, self.script.parse([text]).filter), expected)
        self.assertEqual(self.script.matching(tests, self.script.parse([]).filter), tests)

    def test_each_name_must_match(self):
        with self.assertRaisesRegex(self.script.Failure, "^No test matches 'Tow' or 'D'\\. There are:\n  A#one\n  B#two$"):
            self.script.matching(["A#one", "B#two"], ["one", "Tow", "D"])

    def test_the_upgrade_test_is_never_among_the_others(self):
        step = f"{self.script.UPGRADE_TEST}#aFreshInstallBlocks"
        tests = ["A#one", step, "B#blocks"]
        self.assertEqual(self.script.matching(tests, []), ["A#one", "B#blocks"])
        # A name that others have too still picks those.
        self.assertEqual(self.script.matching(tests, ["blocks"]), ["B#blocks"])
        for name in ("UBlockUpgradeTest", "ublock", "aFreshInstallBlocks"):
            with self.subTest(name), self.assertRaisesRegex(self.script.Failure, "needs the network.*--ublock-upgrade"):
                self.script.matching(tests, ["one", name])

    def test_the_upgrades_steps_are_those_of_its_test(self):
        prefix = f"{self.script.UPGRADE_TEST}#"
        steps = [test.removeprefix(prefix) for test in self.script.tests_in_sources() if test.startswith(prefix)]
        self.assertEqual(steps, list(self.script.UPGRADE_STEPS))

    def test_the_sources_have_every_test(self):
        tests = self.script.tests_in_sources()
        annotations = sum(
            line.strip().startswith("@Test")
            for source in (SCRIPTS.parent / "app/src/androidTest").rglob("*.kt")
            for line in source.read_text().splitlines()
        )
        self.assertEqual(len(tests), annotations)
        self.assertEqual(len(set(tests)), len(tests))
        self.assertFalse([test for test in tests if ".None#" in test])
        self.assertIn("org.iloni.fetch.e2e.PageTest#foldingAndUnfoldingKeepsThePage", tests)


if __name__ == "__main__":
    unittest.main()
