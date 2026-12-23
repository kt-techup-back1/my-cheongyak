"""Select CI checks; default to full validation on uncertain input."""
# PR에서 바뀐 파일 목록을 보고 어떤 검사가 필요한지 true/false로 출력합니다.
#  - 문서만 바뀐 경우(README.md, SECURITY.md, docs/ 또는 산출물/ 아래 .md)에만 backend 검사를 건너뜁니다.
#    처음 보는 경로나 판단이 애매하면 항상 "전체 검사"를 선택합니다(fail closed: 모르면 안전한 쪽).
#  - 화면 검사(frontend)는 문서와 "화면에 영향이 없다고 확인된 백엔드 코드"만 바뀐 경우에 건너뜁니다.
#    인증·보안·화면 주소·설정과 처음 보는 경로는 화면 검사를 실행합니다.
#  - 비교 기준 커밋이 이상하거나 수동 실행이면 예외를 일으켜 main()에서 모든 검사를 켭니다.
# 결과는 GITHUB_OUTPUT에 workflow=…, openapi=…, backend=…, frontend=… 형식으로 기록됩니다. 테스트: test_ci_tools.py
import json
import os
import re
from pathlib import Path
import subprocess

CHECKS = ("workflow", "openapi", "backend", "frontend")


def documentation(path):
    return path in {"README.md", "SECURITY.md"} or (
        path.startswith(("docs/", "산출물/")) and path.lower().endswith(".md")
    )


def backend_only(path):
    """Backend code that cannot change how the frontend is built, served or authorized."""
    if path.startswith(("src/test/", "src/integrationTest/", "src/main/resources/db/", "config/checkstyle/")):
        return True
    return path.startswith("src/main/java/") and re.search(
        r"/(security|member/account|common/web|common/dev|common/ratelimit)/", path) is None


def select(paths):
    github = any(p.startswith(".github/") for p in paths)
    return {
        "workflow": github,
        "openapi": github or any(p.lower().endswith((".yaml", ".yml", ".json")) for p in paths),
        # Only proven documentation changes may skip the backend. New or unknown paths run it.
        "backend": not paths or any(not documentation(p) for p in paths),
        "frontend": not paths or any(not documentation(p) and not backend_only(p) for p in paths),
    }


def detect():
    event = os.environ["GITHUB_EVENT_NAME"]
    payload = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
    if event == "pull_request":
        base = payload["pull_request"]["base"]["sha"]
    elif event == "push":
        base = payload["before"]
    else:
        raise ValueError("full validation for manual or other event")
    if not isinstance(base, str) or re.fullmatch(r"[0-9a-fA-F]{40}", base) is None:
        raise ValueError("invalid base commit")
    # Reconstruct from an integer to allow only a canonical hexadecimal commit ID.
    commit = int(base, 16)
    if commit == 0:
        raise ValueError("no previous commit")
    raw = subprocess.check_output(["git", "diff", "--name-only", "-z", "--no-renames", format(commit, "040x"), "HEAD", "--"])
    return select([p.decode("utf-8") for p in raw.split(b"\0") if p])


def main():
    try:
        flags = detect()
    except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        print(f"Full validation fallback: {error}")
        flags = dict.fromkeys(CHECKS, True)
    with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as out:
        for key, value in flags.items():
            print(f"{key}={str(value).lower()}", file=out)


if __name__ == "__main__":
    main()
