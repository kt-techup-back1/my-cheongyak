import importlib.util
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


def load(filename):
    spec = importlib.util.spec_from_file_location(filename, Path(__file__).with_name(filename + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


changes = load("ci-changes")
lint = load("lint-openapi")


class ChangesTest(unittest.TestCase):
    def test_docs_only(self):
        self.assertEqual(changes.select(["README.md"]), dict.fromkeys(("workflow", "openapi", "repository"), False))

    def test_workflow_or_script(self):
        self.assertTrue(all(changes.select([".github/scripts/x.py"]).values()))

    def test_spec(self):
        self.assertEqual(changes.select(["docs/openapi.yaml"]), {"workflow": False, "openapi": True, "repository": False})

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

    def test_success_output(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "output"
            with patch.object(changes, "detect", return_value=changes.select(["README.md"])), patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}):
                changes.main()
            self.assertIn("workflow=false", output.read_text())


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
