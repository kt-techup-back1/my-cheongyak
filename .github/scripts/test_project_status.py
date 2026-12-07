import unittest
from pathlib import Path
import textwrap

source = (Path(__file__).resolve().parents[1] / "workflows" / "project-status.yml").read_text(encoding="utf-8")
workflow = {"__name__": "test"}
exec(textwrap.dedent(source.split("run: |\n", 1)[1]), workflow)

class ProjectStatusTest(unittest.TestCase):
    def test_valid_branch(self):
        self.assertEqual(workflow["issue_number"]("feature/member/123-sign-up"), 123)
        self.assertEqual(workflow["issue_number"]("fix/\uacf5\uace0/27-\uc624\ub958"), 27)

    def test_invalid_branches(self):
        for branch in ["develop", "main", "dependabot/pip/xyz", "feature/member/0-test", "feature/member/2147483648-test", "feature/member/27", "feature/other/27-test"]:
            with self.subTest(branch=branch):
                self.assertIsNone(workflow["issue_number"](branch))

    def item(self, status, archived=False, project=None):
        return {"id": "x", "isArchived": archived, "project": {"id": project or workflow["PROJECT_ID"]}, "fieldValueByName": {"optionId": status}}

    def issue(self, item, state="OPEN"):
        return {"state": state, "projectItems": {"nodes": [item]}}

    def test_planned_issue(self):
        self.assertEqual(workflow["eligible_item"](self.issue(self.item(workflow["TODO"]))), "x")

    def test_no_regression(self):
        for item in [self.item(workflow["IN_PROGRESS"]), self.item("review"), self.item("done"), self.item(workflow["TODO"], True), self.item(workflow["TODO"], project="another")]:
            with self.subTest(item=item):
                self.assertIsNone(workflow["eligible_item"](self.issue(item)))

    def test_closed_or_missing_issue(self):
        self.assertIsNone(workflow["eligible_item"](self.issue(self.item(workflow["TODO"]), "CLOSED")))
        self.assertIsNone(workflow["eligible_item"](None))

if __name__ == "__main__":
    unittest.main()
