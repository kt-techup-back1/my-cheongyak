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

        def fake(args, payload=None, token=None):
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


class HoldBacklogTest(unittest.TestCase):
    def issue(self, number, states, state="OPEN"):
        return {"number": number, "state": state,
                "blockedBy": {"totalCount": len(states), "nodes": [{"state": s} for s in states]}}

    def hold(self, candidates, statuses, dry_run=False):
        calls = []

        def fake(args, payload=None, token=None):
            calls.append(args)
            if "PATCH" in args:
                return {}
            return {"status": {"name": statuses[int(args[0].rsplit("/", 1)[1])]}}

        with mock.patch.object(ps, "run_gh", side_effect=fake):
            moved = ps.hold_backlog("o", "r", candidates, dry_run)
        return moved, [c for c in calls if "PATCH" in c]

    def test_blocked_requires_open_blocker(self):
        self.assertTrue(ps.blocked(self.issue(1, ["CLOSED", "OPEN"])))
        self.assertFalse(ps.blocked(self.issue(1, ["CLOSED"])))
        self.assertFalse(ps.blocked(self.issue(1, [])))
        self.assertFalse(ps.blocked(self.issue(1, ["OPEN"], state="CLOSED")))

    def test_only_todo_with_open_blocker_returns_to_backlog(self):
        moved, patches = self.hold(
            [self.issue(1, ["OPEN"]), self.issue(2, ["OPEN"]), self.issue(3, ["OPEN"]), self.issue(4, ["CLOSED"])],
            {1: "Todo", 2: "In progress", 3: "In review", 4: "Todo"})
        self.assertEqual(moved, [1])
        self.assertEqual(patches, [["-X", "PATCH", "repos/o/r/issues/1", "-f", "status=Backlog"]])

    def test_dry_run_changes_nothing(self):
        moved, patches = self.hold([self.issue(1, ["OPEN"])], {1: "Todo"}, dry_run=True)
        self.assertEqual((moved, patches), ([1], []))


class MoveBoardTest(unittest.TestCase):
    def board(self, status):
        item = {"id": "x", "isArchived": False, "project": {"id": ps.PROJECT_ID},
                "fieldValueByName": {"optionId": status}}
        return {"repository": {"issue": {"state": "OPEN", "projectItems": {"nodes": [item]}}}}

    def move(self, transition, status, env):
        patches = []

        def fake_graphql(query, variables, token=None):
            if "mutation" in query:
                return {"updateProjectV2ItemFieldValue": {"projectV2Item": {"id": "x"}}}
            return self.board(status)

        def fake_gh(args, payload=None, token=None):
            patches.append((args, token))
            return {}

        with mock.patch.dict(ps.os.environ, env, clear=False), \
                mock.patch.object(ps, "graphql", side_effect=fake_graphql), \
                mock.patch.object(ps, "run_gh", side_effect=fake_gh):
            ps.move_board("o", "r", 5, transition)
        return patches

    def test_issue_status_follows_board(self):
        for transition, status, expected in [("start", ps.TODO, "In progress"), ("review", ps.IN_PROGRESS, "In review"),
                                             ("rework", ps.IN_REVIEW, "In progress")]:
            with self.subTest(transition=transition):
                patches = self.move(transition, status, {"ISSUE_TOKEN": "t"})
                self.assertEqual(patches, [(["-X", "PATCH", "repos/o/r/issues/5", "-f", f"status={expected}"], "t")])

    def test_ineligible_board_status_changes_nothing(self):
        self.assertEqual(self.move("start", ps.IN_PROGRESS, {"ISSUE_TOKEN": "t"}), [])

    def test_missing_issue_token_skips_issue_status(self):
        with mock.patch.dict(ps.os.environ, {}, clear=False):
            ps.os.environ.pop("ISSUE_TOKEN", None)
            self.assertEqual(self.move("start", ps.TODO, {}), [])


if __name__ == "__main__":
    unittest.main()
