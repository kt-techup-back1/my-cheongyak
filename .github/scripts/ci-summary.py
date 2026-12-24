"""Validate the outcome of every job contributing to the repository gate."""
# 필수 검사 "Repository CI summary"의 판정 로직입니다.
#  - 검사마다 기대 결과(success 또는 skipped)를 계산하고 실제 결과가 정확히 같아야 통과합니다.
#    예: backend는 changes가 "문서만 변경"이라고 판단했을 때만, frontend는 화면에 영향이 없을 때만 skipped가 허용되고, dependency-review는 PR에서만 실행됩니다.
#  - 분류 결과가 true/false가 아니거나 이벤트 종류가 예상 밖이면 실패시킵니다(fail closed).
# 그래서 문서만 바꾼 PR도 summary는 통과하고, 코드가 바뀐 PR에서 backend가 빠지면 실패합니다. 테스트: test_ci_tools.py

import json
import os
from pathlib import Path


def evaluate(needs, event, default_push):
    changes = needs.get("changes", {}).get("outputs", {})
    flags_valid = all(changes.get(key) in {"true", "false"} for key in ("backend", "frontend", "openapi", "workflow"))
    context_valid = (
        event in {"pull_request", "push", "workflow_dispatch"}
        and (default_push == "false" or (default_push == "true" and event == "push"))
    )
    backend_needed = changes.get("backend") != "false"
    frontend_needed = changes.get("frontend") != "false"
    expected = {
        "changes": "success",
        "workflow-lint": "success",
        "secret-scan": "success",
        "dependency-review": "success" if event == "pull_request" else "skipped",
        "openapi-lint": "success",
        "backend": "success" if backend_needed else "skipped",
        "frontend": "success" if frontend_needed else "skipped",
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
    if valid and not frontend_needed:
        lines.append("\nFrontend checks intentionally skipped; no change affects the frontend.")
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
