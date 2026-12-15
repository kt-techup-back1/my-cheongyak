import importlib.util
import io
from unittest import mock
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

    def test_skipped_tests_are_listed_separately(self):
        self.report(
            '<testsuite><testcase name="active"/>'
            '<testcase classname="ProfileTest" name="future"><skipped/></testcase></testsuite>'
        )
        skipped = []
        self.assertEqual(verify.executed_tests(self.path, skipped), 1)
        self.assertEqual(skipped, [("ProfileTest", "future")])

    def test_only_source_verified_skeletons_can_skip_during_execution(self):
        self.report(
            '<testsuite><testcase name="active()"/>'
            '<testcase classname="ProfileTest$Nested" name="future(String)"><skipped/></testcase>'
            '<testcase classname="ProfileTest" name="usedToRun()"><skipped/></testcase></testsuite>'
        )
        skipped = []
        verify.executed_tests(self.path, skipped)
        allowed = self.path / "allowed.txt"
        allowed.write_text("ProfileTest.Nested#future\n", encoding="utf-8")
        verify.require_allowed_skips(allowed, skipped[:1])
        with self.assertRaisesRegex(ValueError, r"ProfileTest#usedToRun"):
            verify.require_allowed_skips(allowed, skipped)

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


    def test_bad_suite_and_error(self):
        for xml in ["<invalid/>", "<testsuite><testcase><error/></testcase></testsuite>"]:
            with self.subTest(xml=xml):
                self.report(xml)
                with self.assertRaises(ValueError):
                    verify.executed_tests(self.path)

    def test_invalid_coverage(self):
        p = self.path / "jacoco.xml"
        for xml in [
            "<report/>",
            '<other><counter type="LINE" covered="7" missed="3"/></other>',
            '<report><counter type="LINE" covered="-1" missed="3"/></report>',
            '<report><counter type="LINE" covered="8" missed="-1"/></report>',
        ]:
            with self.subTest(xml=xml):
                p.write_text(xml, encoding="utf-8")
                with self.assertRaises(ValueError):
                    verify.line_coverage(p)

    def test_main_accepts_real_reports(self):
        for name in ["test", "integrationTest"]:
            p = self.path / "build" / "test-results" / name
            p.mkdir(parents=True)
            (p / "TEST-example.xml").write_text(
                "<testsuite><testcase/></testsuite>", encoding="utf-8"
            )
        p = self.path / "build/reports/jacoco/test"
        p.mkdir(parents=True)
        (p / "jacocoTestReport.xml").write_text(
            '<report><counter type="LINE" covered="7" missed="3"/></report>',
            encoding="utf-8",
        )
        with mock.patch.object(verify, "Path", side_effect=lambda p: self.path / p):
            with mock.patch("sys.stdout", new_callable=io.StringIO) as output:
                self.assertEqual(verify.main(), 0)
                self.assertIn("70.00%", output.getvalue())

    def test_main_rejects_missing_reports(self):
        with mock.patch.object(verify, "Path", side_effect=lambda p: self.path / p):
            with mock.patch("sys.stderr", new_callable=io.StringIO) as output:
                self.assertEqual(verify.main(), 1)
                self.assertIn("Verification failed", output.getvalue())


if __name__ == "__main__":
    unittest.main()
