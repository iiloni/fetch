"""Shows a failing `check` before approval on the PR for FET-123; reverted in the next commit."""

import unittest


class DeliberateFailure(unittest.TestCase):
    def test_fails(self):
        self.fail("On purpose.")
