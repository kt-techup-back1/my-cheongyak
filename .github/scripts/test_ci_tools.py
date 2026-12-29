import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import textwrap
import unicodedata
import unittest
from unittest.mock import patch


def load(filename):
    spec = importlib.util.spec_from_file_location(filename, Path(__file__).with_name(filename + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


changes = load("ci-changes")
lint = load("lint-openapi")
summary = load("ci-summary")
migrations = load("verify-migrations")


class MigrationHistoryTest(unittest.TestCase):
    applied = {"V1__first.sql": "hash-1", "V2__second.sql": "hash-2"}

    def test_allows_new_consecutive_version(self):
        self.assertEqual(migrations.verify(self.applied, self.applied | {"V3__foundation.sql": "hash-3"}), [])

    def test_rejects_applied_file_edit_and_rename(self):
        self.assertEqual(
            migrations.verify(self.applied, {"V1__first.sql": "modified", "V2__renamed.sql": "hash-2"}),
            ["Applied migration changed: V1__first.sql", "Applied migration removed or renamed: V2__second.sql"],
        )

    def test_rejects_applied_file_deletion(self):
        self.assertEqual(
            migrations.verify(self.applied, {"V1__first.sql": "hash-1"}),
            ["Applied migration removed or renamed: V2__second.sql"],
        )

    def test_rejects_duplicate_nonconsecutive_and_invalid_versions(self):
        errors = migrations.verify(self.applied, self.applied | {
            "V02__padded.sql": "padded",
            "V2__duplicate.sql": "duplicate",
            "V4__out_of_order.sql": "out-of-order",
        })
        self.assertTrue(any("Invalid migration filename" in error for error in errors))
        self.assertTrue(any("Duplicate migration version" in error for error in errors))
        self.assertTrue(any("Expected migration V3" in error for error in errors))


class ChangesTest(unittest.TestCase):
    def test_docs_only(self):
        paths = ["README.md", "docs/TEAM_PREPARATION.md", "산출물/02_설계문서/02_ERD.md"]
        self.assertEqual(changes.select(paths), dict.fromkeys(changes.CHECKS, False))

    def test_workflow_or_script(self):
        self.assertTrue(all(changes.select([".github/scripts/x.py"]).values()))

    def test_spec(self):
        self.assertEqual(changes.select(["docs/openapi.yaml"]), {"workflow": False, "openapi": True, "backend": True, "frontend": True})

    def test_backend_impacts_and_unknown_paths(self):
        for path in (
            "build.gradle", "gradle.lockfile", "gradle/verification-metadata.xml", "gradlew",
            "settings.gradle", "gradle.properties", "buildSrc/src/main/java/example.java",
            "src/main/java/App.java", "src/test/java/AppTest.java", "src/integrationTest/java/ApiTest.java",
            "src/main/resources/db/migration/V2__change.sql", "src/main/resources/openapi.yaml",
            "src/main/resources/example.md", "fixtures/munrae.sql", "config/checkstyle/checkstyle.xml",
            ".gitattributes", "new-build-input",
        ):
            with self.subTest(path=path):
                self.assertTrue(changes.select(["README.md", path])["backend"])

    def test_empty_diff_runs_backend_and_frontend(self):
        self.assertTrue(changes.select([])["backend"])
        self.assertTrue(changes.select([])["frontend"])

    def test_backend_only_changes_skip_frontend(self):
        for path in (
            "src/main/java/kr/co/mycheongyak/housing/application/AnnouncementQueryService.java",
            "src/main/resources/db/migration/V9__change.sql", "src/test/java/AppTest.java",
            "src/integrationTest/java/ApiTest.java", "config/checkstyle/checkstyle.xml",
        ):
            with self.subTest(path=path):
                self.assertFalse(changes.select(["README.md", path])["frontend"])
                self.assertTrue(changes.select([path])["backend"])

    def test_frontend_impacts_and_unknown_paths(self):
        for path in (
            "frontend/src/app/main.tsx", "frontend/package-lock.json", "산출물/02_설계문서/openapi.yaml",
            "src/main/java/kr/co/mycheongyak/common/security/ApiSecurity.java",
            "src/main/java/kr/co/mycheongyak/common/web/FrontendController.java",
            "src/main/java/kr/co/mycheongyak/member/account/web/MemberAuthController.java",
            "src/main/resources/application.yml", "build.gradle", "gradle/frontend.gradle", "gradle.lockfile",
            "Dockerfile", ".dockerignore", "compose.yaml", "fixtures/munrae.sql", "new-build-input",
        ):
            with self.subTest(path=path):
                self.assertTrue(changes.select(["src/test/java/AppTest.java", path])["frontend"])
                self.assertTrue(changes.select([path])["backend"])

    def test_git_detects_a_code_file_renamed_to_documentation(self):
        with tempfile.TemporaryDirectory() as folder:
            repo = Path(folder)

            def git(*args):
                return subprocess.check_output(["git", "-C", str(repo), *args], stderr=subprocess.STDOUT)

            git("init", "-q")
            (repo / "build.gradle").write_text("plugins {}\n", encoding="utf-8")
            git("add", "--", "build.gradle")
            git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.org", "commit", "-qm", "Initial")
            base = git("rev-parse", "HEAD").decode().strip()
            git("mv", "--", "build.gradle", "README.md")
            git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.org", "commit", "-qm", "Rename")
            event = repo / "event.json"
            event.write_text(json.dumps({"before": base}), encoding="utf-8")
            with patch.dict(os.environ, {"GITHUB_EVENT_NAME": "push", "GITHUB_EVENT_PATH": str(event)}):
                # detect에는 실제 Git 출력을 쓰되, 작업 디렉터리는 테스트용 임시 저장소로 한정합니다.
                real_check_output = subprocess.check_output
                with patch.object(
                    changes.subprocess,
                    "check_output",
                    side_effect=lambda command: real_check_output(command, cwd=repo),
                ):
                    self.assertTrue(changes.detect()["backend"])

    def test_pr_and_push(self):
        with tempfile.TemporaryDirectory() as folder:
            event = Path(folder) / "event.json"
            event.write_text(json.dumps({"pull_request": {"base": {"sha": "a"*40}}, "before": "d"*40}))
            for name, expected in (("pull_request", "a"*40), ("push", "d"*40)):
                with self.subTest(name=name), patch.dict(os.environ, {"GITHUB_EVENT_NAME": name, "GITHUB_EVENT_PATH": str(event)}), patch.object(changes.subprocess, "check_output", return_value=b"README.md\0") as run:
                    self.assertFalse(changes.detect()["workflow"])
                    run.assert_called_once_with(["git", "diff", "--name-only", "-z", "--no-renames", expected, "HEAD", "--"])

    def test_invalid_sha_falls_back_without_git(self):
        with tempfile.TemporaryDirectory() as folder:
            event = Path(folder) / "event.json"
            output = Path(folder) / "output"
            for invalid in ("--output=/tmp/x", "HEAD^", "z"*40, "a"*39, None):
                event.write_text(json.dumps({"before": invalid}))
                with patch.dict(os.environ, {"GITHUB_EVENT_NAME": "push", "GITHUB_EVENT_PATH": str(event), "GITHUB_OUTPUT": str(output)}), patch.object(changes.subprocess, "check_output") as git:
                    changes.main()
                    git.assert_not_called()
            self.assertEqual(output.read_text().count("workflow=true"), 5)

    def test_manual_and_diff_error_fallback(self):
        with tempfile.TemporaryDirectory() as folder:
            event = Path(folder) / "event.json"
            output = Path(folder) / "output"
            event.write_text(json.dumps({"before": "0"*40}))
            for name in ("workflow_dispatch", "push"):
                with patch.dict(os.environ, {"GITHUB_EVENT_NAME": name, "GITHUB_EVENT_PATH": str(event), "GITHUB_OUTPUT": str(output)}):
                    changes.main()
            self.assertEqual(output.read_text().count("workflow=true"), 2)

    def test_diff_failure_fallback(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "output"
            with patch.object(changes, "detect", side_effect=subprocess.CalledProcessError(128, "git")), patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}):
                changes.main()
            self.assertIn("openapi=true", output.read_text())
            self.assertIn("backend=true", output.read_text())

    def test_success_output(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "output"
            with patch.object(changes, "detect", return_value=changes.select(["README.md"])), patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}):
                changes.main()
            self.assertIn("workflow=false", output.read_text())


class SummaryTest(unittest.TestCase):
    @staticmethod
    def needs():
        jobs = ("changes", "workflow-lint", "secret-scan", "dependency-review", "openapi-lint", "backend", "frontend")
        result = {job: {"result": "success"} for job in jobs}
        result["changes"]["outputs"] = dict.fromkeys(changes.CHECKS, "true")
        result["gradle-dependency-submission"] = {"result": "skipped"}
        return result

    def evaluate(self, needs, event="pull_request", default_push="false"):
        return summary.evaluate(needs, event, default_push)

    def test_pr_with_all_checks(self):
        self.assertTrue(self.evaluate(self.needs())[0])

    def test_documentation_only_skip_requires_classifier_and_job_skip(self):
        needs = self.needs()
        needs["changes"]["outputs"] = dict.fromkeys(changes.CHECKS, "false")
        needs["backend"]["result"] = "skipped"
        needs["frontend"]["result"] = "skipped"
        valid, report = self.evaluate(needs)
        self.assertTrue(valid)
        self.assertIn("documentation-only", report)
        del needs["changes"]["outputs"]["backend"]
        self.assertFalse(self.evaluate(needs)[0])

    def test_every_required_job_must_run_and_pass(self):
        for job in ("changes", "workflow-lint", "secret-scan", "dependency-review", "openapi-lint", "backend", "frontend"):
            for result in ("skipped", "failure", "cancelled", "neutral", ""):
                with self.subTest(job=job, result=result):
                    needs = self.needs()
                    needs[job]["result"] = result
                    self.assertFalse(self.evaluate(needs)[0])

    def test_backend_only_change_skips_frontend_but_never_silently(self):
        needs = self.needs()
        needs["frontend"]["result"] = "skipped"
        self.assertFalse(self.evaluate(needs)[0])
        needs["changes"]["outputs"]["frontend"] = "false"
        valid, report = self.evaluate(needs)
        self.assertTrue(valid)
        self.assertIn("Frontend checks intentionally skipped", report)
        needs["frontend"]["result"] = "success"
        self.assertFalse(self.evaluate(needs)[0])
        del needs["changes"]["outputs"]["frontend"]
        self.assertFalse(self.evaluate(needs)[0])

    def test_missing_job_and_invalid_context_fail(self):
        needs = self.needs()
        del needs["backend"]
        self.assertFalse(self.evaluate(needs)[0])
        invalid = self.evaluate(self.needs(), default_push="true")
        self.assertFalse(invalid[0])
        self.assertIn("invalid event context", invalid[1])

    def test_submission_required_only_for_backend_change_on_default_push(self):
        needs = self.needs()
        needs["dependency-review"]["result"] = "skipped"
        self.assertFalse(self.evaluate(needs, event="push", default_push="true")[0])
        needs["gradle-dependency-submission"]["result"] = "success"
        self.assertTrue(self.evaluate(needs, event="push", default_push="true")[0])
        needs["changes"]["outputs"] = dict.fromkeys(changes.CHECKS, "false")
        needs["backend"]["result"] = "skipped"
        needs["frontend"]["result"] = "skipped"
        needs["gradle-dependency-submission"]["result"] = "skipped"
        self.assertTrue(self.evaluate(needs, event="push", default_push="true")[0])


class PrTitleTest(unittest.TestCase):
    """필수 검사 `PR 제목 검사`의 워크플로 인라인 스크립트를 그대로 꺼내 실행합니다."""

    repo = "owner/repo"

    @classmethod
    def setUpClass(cls):
        workflow = Path(__file__).parents[1].joinpath("workflows", "branch-name.yml").read_text(encoding="utf-8")
        block = workflow.split("- name: Validate PR title", 1)[1].split("run: |\n", 1)[1].split("\n  pr-body:", 1)[0]
        cls.script = textwrap.dedent(block)

    def check(self, title, base="develop", head="feature/공통/1-작업", head_repo=repo, login="member", user_type="User"):
        with tempfile.TemporaryDirectory() as folder:
            event = Path(folder) / "event.json"
            event.write_text(json.dumps({"pull_request": {
                "title": title,
                "base": {"ref": base},
                "head": {"ref": head, "repo": {"full_name": head_repo}},
                "user": {"login": login, "type": user_type},
            }}), encoding="utf-8")
            env = os.environ | {"GITHUB_EVENT_PATH": str(event), "GITHUB_REPOSITORY": self.repo, "PYTHONUTF8": "1"}
            return subprocess.run([sys.executable, "-c", self.script], env=env, capture_output=True).returncode == 0

    def test_accepts_every_type_with_korean_summary(self):
        for kind in ("feat", "fix", "docs", "refactor", "test", "chore", "ci"):
            with self.subTest(kind=kind):
                self.assertTrue(self.check(f"{kind}: 회원가입 API 추가"))

    def test_accepts_english_names_and_versions_mixed_with_korean(self):
        for title in (
            "chore: Spring Boot 4.1.2 업그레이드",
            "fix: GET /api/v1/notices 응답의 NullPointerException 수정",
            "docs: OpenAPI·ERD 갱신 (#316) (#362)",
            unicodedata.normalize("NFD", "feat: 회원가입"),
        ):
            with self.subTest(title=title):
                self.assertTrue(self.check(title))

    def test_rejects_summary_without_korean(self):
        for title in ("feat: add signup API", "chore: 1.2.3", "fix: ㅋㅋ", "docs: 漢字", "ci: ---"):
            with self.subTest(title=title):
                self.assertFalse(self.check(title))

    def test_rejects_wrong_format_and_placeholders(self):
        for title in (
            "", None, "회원가입 API 추가", "Feat: 회원가입", "feature: 회원가입", "feat(member): 회원가입",
            "chore(deps): 의존성 갱신", "feat:회원가입", "feat : 회원가입", "feat:  회원가입", " feat: 회원가입",
            "[#1] feat: 회원가입", "feat: 회원가입\n::set-output name=x::y", "feat: ", "feat: 내용",
            "feat: 작업 내용", "feat: 제목 ",
        ):
            with self.subTest(title=title):
                self.assertFalse(self.check(title))

    def test_release_pr_needs_the_same_title_format(self):
        release = {"base": "main", "head": "develop"}
        self.assertTrue(self.check("chore: 중간 발표 반영", **release))
        self.assertFalse(self.check("Develop", **release))

    def test_only_official_dependabot_is_exempt(self):
        official = {"head": "dependabot/gradle/x", "login": "dependabot[bot]", "user_type": "Bot"}
        title = "chore(deps): 의존성 bump x from 1 to 2"
        self.assertTrue(self.check(title, **official))
        self.assertTrue(self.check("Bump x from 1 to 2", **official))
        for override in (
            {"login": "member"}, {"user_type": "User"}, {"head": "feature/공통/1-작업"},
            {"head_repo": "fork/repo"}, {"base": "main"},
        ):
            with self.subTest(override=override):
                self.assertFalse(self.check(title, **(official | override)))

    def test_title_is_never_interpolated_into_the_script(self):
        self.assertNotIn("${{", self.script)


class LintTest(unittest.TestCase):
    def test_missing(self):
        with patch.object(lint.subprocess, "check_output", return_value=b""), self.assertRaises(SystemExit):
            lint.main()

    def test_two_specs(self):
        with patch.object(lint.subprocess, "check_output", return_value=b"docs/openapi.yaml\0docs/openapi-first-integration.yaml\0"), patch.object(lint.Path, "is_file", return_value=True), patch.object(lint.subprocess, "run") as run:
            lint.main()
            self.assertEqual(run.call_args.args[0][-2:], ["docs/openapi.yaml", "docs/openapi-first-integration.yaml"])
            self.assertTrue(run.call_args.kwargs["check"])


if __name__ == "__main__":
    unittest.main()
