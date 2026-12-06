import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location(
    "verify_reports", Path(__file__).with_name("verify-backend-reports.py")
)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)


class VerificationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name)

    def report(self, contents):
        (self.path / "TEST-sample.xml").write_text(contents, encoding="utf-8")

    def test_missing(self):
        with self.assertRaises(ValueError):
            verify.executed_tests(self.path)

    def test_empty(self):
        self.report("<testsuite/>")
        with self.assertRaises(ValueError):
            verify.executed_tests(self.path)

    def test_skipped(self):
        self.report("<testsuite><testcase><skipped/></testcase></testsuite>")
        with self.assertRaises(ValueError):
            verify.executed_tests(self.path)

    def test_failure(self):
        self.report("<testsuite><testcase><failure/></testcase></testsuite>")
        with self.assertRaises(ValueError):
            verify.executed_tests(self.path)

    def test_success(self):
        self.report("<testsuite><testcase/><testcase><skipped/></testcase></testsuite>")
        self.assertEqual(verify.executed_tests(self.path), 1)

    def test_coverage_threshold(self):
        p = self.path / "jacoco.xml"
        for covered, missed, passes in [(7, 3, True), (69, 31, False), (0, 0, False)]:
            with self.subTest(covered=covered, missed=missed):
                p.write_text(
                    f'<report><counter type="LINE" covered="{covered}" missed="{missed}"/></report>',
                    encoding="utf-8",
                )
                if passes:
                    self.assertEqual(verify.line_coverage(p), (covered, covered + missed))
                else:
                    with self.assertRaises(ValueError):
                        verify.line_coverage(p)


if __name__ == "__main__":
    unittest.main()