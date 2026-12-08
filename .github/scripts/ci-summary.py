"""Validate the outcome of every job contributing to the repository gate."""

import json
import os
from pathlib import Path


def evaluate(needs, event, default_push):
    changes = needs.get("changes", {}).get("outputs", {})
    flags_valid = all(changes.get(key) in {"true", "false"} for key in ("backend", "openapi", "workflow"))
    context_valid = (
        event in {"pull_request", "push", "workflow_dispatch"}
        and (default_push == "false" or (default_push == "true" and event == "push"))
    )
    backend_needed = changes.get("backend") != "false"
    expected = {
        "changes": "success",
        "workflow-lint": "success",
        "secret-scan": "success",
        "dependency-review": "success" if event == "pull_request" else "skipped",
        "openapi-lint": "success",
        "backend": "success" if backend_needed else "skipped",
        "gradle-dependency-submission": "success" if default_push == "true" and backend_needed else "skipped",
    }
    valid = flags_valid and context_valid
    lines = ["## Repository CI", "", "| Job | Expected | Actual |", "| --- | --- | --- |"]
    for job, wanted in expected.items():
        result = needs.get(job, {}).get("result")
        actual = result if result in {"success", "skipped", "failure", "cancelled"} else "missing or invalid"
        lines.append(f"| {job} | {wanted} | {actual} |")
        valid = valid and actual == wanted
    if not flags_valid:
        lines.append("\nChange detection did not report all expected decisions.")
    if not context_valid:
        lines.append("\nThis workflow has an invalid event context.")
    if valid and not backend_needed:
        lines.append("\nBackend checks intentionally skipped for a documentation-only change.")
    if valid and changes.get("openapi") == "false":
        lines.append("\nOpenAPI validation steps intentionally skipped for unchanged contracts and CI configuration.")
    if valid and changes.get("workflow") == "false":
        lines.append("\nWorkflow lint steps intentionally skipped for unchanged CI configuration.")
    lines.append("\nRepository gate " + ("passed." if valid else "failed."))
    return valid, "\n".join(lines) + "\n"


def main():
    valid, markdown = evaluate(
        json.loads(os.environ["CI_NEEDS"]),
        os.environ["GITHUB_EVENT_NAME"],
        os.environ["CI_DEFAULT_PUSH"],
    )
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as output:
        output.write(markdown)
    print(markdown)
    return 0 if valid else 1


if __name__ == "__main__":
    raise SystemExit(main())
