"""assign_todos.py 검사. 실행: python -B -m unittest discover -s scripts"""
import contextlib
import io
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parent))
sys.dont_write_bytecode = True

import assign_todos  # noqa: E402

SERVICE = (
    "class Service {\r\n"
    "    // TODO: [공고 1] 목록을 만든다.\r\n"
    "    //   이어지는 설명 줄\r\n"
    "    // TODO: [공고 2] 분석 재료를 만든다.\r\n"
    "    // TODO: [수집 1] 호출한다.\r\n"
    "}\r\n"
)


def issue(title="feat: [공고 1] 공고 목록", assignees=("Dy-990221",), state="OPEN", number=12):
    return {"number": number, "title": title, "state": state,
            "assignees": [{"login": login} for login in assignees]}


class AssignTodosTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = pathlib.Path(directory.name)
        self.file = self.root / "src/main/java/Service.java"
        self.file.parent.mkdir(parents=True)
        self.file.write_bytes(SERVICE.encode("utf-8"))

    def run_script(self, data, *args):
        output = io.StringIO()
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            code = assign_todos.main([str(data["number"]), *args], fetch=lambda number: data, root=self.root)
        return code, output.getvalue()

    def text(self):
        return self.file.read_bytes().decode("utf-8")

    def test_preview_does_not_write(self):
        code, output = self.run_script(issue())

        self.assertEqual(0, code)
        self.assertIn("TODO(Dy-990221, #12): [공고 1]", output)
        self.assertIn("--apply", output)
        self.assertEqual(SERVICE, self.text())

    def test_apply_changes_only_the_tagged_line_and_keeps_crlf(self):
        code, _ = self.run_script(issue(), "--apply")

        self.assertEqual(0, code)
        self.assertEqual(SERVICE.replace("TODO: [공고 1]", "TODO(Dy-990221, #12): [공고 1]"), self.text())

    def test_domain_tag_without_number_covers_all_numbers_of_that_domain(self):
        self.run_script(issue(title="feat: [공고] 목록과 분석 재료"), "--apply")

        self.assertEqual(2, self.text().count("TODO(Dy-990221, #12): [공고 "))
        self.assertIn("TODO: [수집 1]", self.text())

    def test_reassigning_the_same_issue_replaces_the_owner(self):
        self.run_script(issue(), "--apply")

        code, _ = self.run_script(issue(assignees=("kyhdudgns113",)), "--apply")

        self.assertEqual(0, code)
        self.assertIn("TODO(kyhdudgns113, #12): [공고 1]", self.text())
        self.assertNotIn("Dy-990221", self.text())

    def test_second_run_reports_no_change(self):
        self.run_script(issue(), "--apply")

        code, output = self.run_script(issue(), "--apply")

        self.assertEqual(0, code)
        self.assertIn("바꿀 TODO가 없습니다", output)

    def assert_rejected(self, data, expected, *args):
        before = self.text()
        code, output = self.run_script(data, "--apply", *args)
        self.assertEqual(1, code, output)
        self.assertIn(expected, output)
        self.assertEqual(before, self.text())

    def test_rejects_title_without_tag(self):
        self.assert_rejected(issue(title="feat: 공고 목록"), "도메인 번호")

    def test_rejects_tag_that_matches_no_todo_even_if_another_tag_matches(self):
        self.assert_rejected(issue(title="[공고 1][자격 9]"), "[자격 9]")

    def test_rejects_closed_issue(self):
        self.assert_rejected(issue(state="CLOSED"), "닫힌")

    def test_rejects_issue_without_assignee(self):
        self.assert_rejected(issue(assignees=()), "담당자가 없습니다")

    def test_rejects_several_assignees_until_one_is_chosen(self):
        both = issue(assignees=("Dy-990221", "Sara03C"))

        self.assert_rejected(both, "--assignee")
        code, _ = self.run_script(both, "--apply", "--assignee", "Sara03C")

        self.assertEqual(0, code)
        self.assertIn("TODO(Sara03C, #12): [공고 1]", self.text())

    def test_rejects_assignee_that_is_not_on_the_issue(self):
        self.assert_rejected(issue(), "이슈 담당자가 아닙니다", "--assignee", "Sara03C")

    def test_piped_output_is_utf8_so_agents_can_read_korean(self):
        done = subprocess.run([sys.executable, "-B", assign_todos.__file__, "--help"], capture_output=True,
                              env={**os.environ, "PYTHONIOENCODING": "cp949", "PYTHONUTF8": "0"})

        self.assertIn("이슈 번호", done.stdout.decode("utf-8"))

    def test_does_not_take_over_todo_of_another_issue(self):
        self.run_script(issue(), "--apply")

        self.assert_rejected(issue(number=13), "#12")


if __name__ == "__main__":
    unittest.main()
