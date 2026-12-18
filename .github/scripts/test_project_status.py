import unittest
from unittest import mock

import project_status as ps

REPO = "kt-techup-back1/my-cheongyak"


class BranchTest(unittest.TestCase):
    def test_valid_branch(self):
        self.assertEqual(ps.issue_number("feature/member/123-sign-up"), 123)
        self.assertEqual(ps.issue_number("fix/공고/27-오류"), 27)

    def test_invalid_branches(self):
        for branch in ["develop", "main", "dependabot/pip/xyz", "feature/member/0-test",
                       "feature/member/2147483648-test", "feature/member/27", "feature/other/27-test", None]:
            with self.subTest(branch=branch):
                self.assertIsNone(ps.issue_number(branch))


class EligibleItemTest(unittest.TestCase):
    def item(self, status, archived=False, project=None):
        return {"id": "x", "isArchived": archived, "project": {"id": project or ps.PROJECT_ID},
                "fieldValueByName": {"optionId": status}}

    def issue(self, item, state="OPEN"):
        return {"state": state, "projectItems": {"nodes": [item]}}

    def test_planned_issue(self):
        self.assertEqual(ps.eligible_item(self.issue(self.item(ps.TODO))), "x")

    def test_start_has_no_regression(self):
        for status in [ps.IN_PROGRESS, ps.IN_REVIEW, ps.DONE]:
            with self.subTest(status=status):
                self.assertIsNone(ps.eligible_item(self.issue(self.item(status))))

    def test_other_board_archived_or_closed(self):
        self.assertIsNone(ps.eligible_item(self.issue(self.item(ps.TODO, archived=True))))
        self.assertIsNone(ps.eligible_item(self.issue(self.item(ps.TODO, project="another"))))
        self.assertIsNone(ps.eligible_item(self.issue(self.item(ps.TODO), "CLOSED")))
        self.assertIsNone(ps.eligible_item(None))

    def test_review_sources_skip_done_and_review(self):
        sources, _ = ps.TRANSITIONS["review"]
        for status, expected in [(ps.TODO, "x"), (ps.IN_PROGRESS, "x"), (ps.IN_REVIEW, None), (ps.DONE, None)]:
            with self.subTest(status=status):
                self.assertEqual(ps.eligible_item(self.issue(self.item(status)), sources), expected)

    def test_rework_only_from_review(self):
        sources, target = ps.TRANSITIONS["rework"]
        self.assertEqual(target, ps.IN_PROGRESS)
        self.assertEqual(ps.eligible_item(self.issue(self.item(ps.IN_REVIEW)), sources), "x")
        self.assertIsNone(ps.eligible_item(self.issue(self.item(ps.TODO)), sources))
        self.assertIsNone(ps.eligible_item(self.issue(self.item(ps.DONE)), sources))


class PullRequestTransitionTest(unittest.TestCase):
    def event(self, action, draft=False, ref="feature/회원/13-회원가입", repo=REPO, review=None):
        data = {"action": action, "pull_request": {"draft": draft, "head": {"ref": ref, "repo": {"full_name": repo}}}}
        if review:
            data["review"] = {"state": review}
        return data

    def transition(self, name, event):
        return ps.pr_transition(name, event, REPO)

    def test_ready_pull_request_goes_to_review(self):
        for action in ["opened", "reopened", "ready_for_review"]:
            with self.subTest(action=action):
                self.assertEqual(self.transition("pull_request", self.event(action)), (13, "review"))

    def test_draft_pull_request_stays_in_progress(self):
        self.assertIsNone(self.transition("pull_request", self.event("opened", draft=True)))

    def test_converted_to_draft_or_changes_requested_returns_to_work(self):
        self.assertEqual(self.transition("pull_request", self.event("converted_to_draft", draft=True)), (13, "rework"))
        self.assertEqual(
            self.transition("pull_request_review", self.event("submitted", review="CHANGES_REQUESTED")), (13, "rework"))

    def test_other_reviews_and_actions_are_ignored(self):
        for review in ["APPROVED", "COMMENTED"]:
            self.assertIsNone(self.transition("pull_request_review", self.event("submitted", review=review)))
        self.assertIsNone(self.transition("pull_request", self.event("synchronize")))
        self.assertIsNone(self.transition("push", self.event("opened")))

    def test_fork_or_unnamed_branch_is_ignored(self):
        self.assertIsNone(self.transition("pull_request", self.event("opened", repo="someone/fork")))
        self.assertIsNone(self.transition("pull_request", self.event("opened", ref="dependabot/pip/x")))


class UnblockedTest(unittest.TestCase):
    def issue(self, states, state="OPEN", total=None):
        return {"number": 1, "state": state,
                "blockedBy": {"totalCount": len(states) if total is None else total,
                              "nodes": [{"state": s} for s in states]}}

    def test_all_blockers_closed(self):
        self.assertTrue(ps.unblocked(self.issue(["CLOSED", "CLOSED"])))

    def test_any_open_blocker_keeps_blocking(self):
        self.assertFalse(ps.unblocked(self.issue(["CLOSED", "OPEN"])))

    def test_no_blockers_or_truncated_or_closed_issue(self):
        self.assertFalse(ps.unblocked(self.issue([])))
        self.assertFalse(ps.unblocked(self.issue(["CLOSED"], total=101)))
        self.assertFalse(ps.unblocked(self.issue(["CLOSED"], state="CLOSED")))
        self.assertFalse(ps.unblocked({"number": 1, "state": "OPEN", "blockedBy": None}))


class ReleaseBacklogTest(unittest.TestCase):
    def issue(self, number, states):
        return {"number": number, "state": "OPEN",
                "blockedBy": {"totalCount": len(states), "nodes": [{"state": s} for s in states]}}

    def release(self, candidates, statuses, dry_run=False):
        calls = []

        def fake(args, payload=None):
            calls.append(args)
            if args[0].startswith("repos/") and "PATCH" not in args:
                number = int(args[0].rsplit("/", 1)[1])
                return {"status": {"name": statuses[number]}}
            return {}

        with mock.patch.object(ps, "run_gh", side_effect=fake):
            moved = ps.release_backlog("o", "r", candidates, dry_run)
        patches = [c for c in calls if "PATCH" in c]
        return moved, patches

    def test_only_backlog_with_all_blockers_closed_moves_to_todo(self):
        moved, patches = self.release(
            [self.issue(1, ["CLOSED"]), self.issue(2, ["CLOSED"]), self.issue(3, ["OPEN"])],
            {1: "Backlog", 2: "In progress", 3: "Backlog"})
        self.assertEqual(moved, [1])
        self.assertEqual(patches, [["-X", "PATCH", "repos/o/r/issues/1", "-f", "status=Todo"]])

    def test_dry_run_changes_nothing(self):
        moved, patches = self.release([self.issue(1, ["CLOSED"])], {1: "Backlog"}, dry_run=True)
        self.assertEqual(moved, [1])
        self.assertEqual(patches, [])


if __name__ == "__main__":
    unittest.main()
