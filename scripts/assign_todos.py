"""GitHub 이슈의 담당자를 코드 TODO에 연결합니다.

사용법(저장소 루트에서)
  python scripts/assign_todos.py 12            바뀔 내용만 보여 줍니다
  python scripts/assign_todos.py 12 --apply    파일을 고칩니다

이슈 제목의 [공고 1]처럼 번호가 있는 태그는 그 TODO만, [공고]처럼 번호가 없는 태그는 해당 도메인 전체를 가리킵니다.
src 아래의 해당 TODO를 TODO(담당자, #이슈번호) 형식으로 바꿉니다. GitHub는 읽기만 하며 커밋·푸시는 하지 않습니다.
GitHub CLI(gh)에 로그인되어 있어야 합니다.
"""
import argparse
import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOMAINS = "공고|수집|임시|자격"
TITLE_TAG = re.compile(rf"\[({DOMAINS})(?: (\d+))?\]")
TODO = re.compile(rf"(?P<head>//[ \t]*)TODO(?:\((?P<owner>[^,()]+), #(?P<issue>\d+)\))?: "
                  rf"\[(?P<domain>{DOMAINS}) (?P<step>\d+)\]")


class Rejected(Exception):
    """추측해서 고치지 않고 멈춰야 하는 상황."""


def fetch_issue(number):
    command = ["gh", "issue", "view", str(number), "--json", "number,title,state,assignees"]
    try:
        done = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, encoding="utf-8")
    except FileNotFoundError:
        raise Rejected("GitHub CLI(gh)를 찾을 수 없습니다.") from None
    if done.returncode != 0:
        raise Rejected(f"이슈 #{number}을(를) 읽지 못했습니다: {done.stderr.strip()}")
    return json.loads(done.stdout)


def choose_assignee(issue, requested):
    logins = [person["login"] for person in issue["assignees"]]
    if requested:
        if requested not in logins:
            raise Rejected(f"{requested}은(는) 이슈 담당자가 아닙니다. 현재 담당자: {', '.join(logins) or '없음'}")
        return requested
    if not logins:
        raise Rejected("이슈에 담당자가 없습니다. GitHub에서 담당자를 지정한 뒤 다시 실행하세요.")
    if len(logins) > 1:
        raise Rejected(f"담당자가 여러 명입니다({', '.join(logins)}). --assignee로 한 명을 지정하세요.")
    return logins[0]


def plan(root, number, tags, assignee):
    """바꿀 파일 내용과 줄 목록을 만듭니다. 파일은 쓰지 않습니다."""
    contents, lines, found, conflicts = {}, [], set(), []
    for path in sorted((root / "src").rglob("*.java")):
        text = path.read_bytes().decode("utf-8")
        name = path.relative_to(root).as_posix()

        def replace(match):
            domain, step = match["domain"], match["step"]
            matched = {tag for tag in tags if tag[0] == domain and tag[1] in ("", step)}
            if not matched:
                return match[0]
            found.update(matched)
            line = text.count("\n", 0, match.start()) + 1
            if match["issue"] and int(match["issue"]) != number:
                conflicts.append(f"{name}:{line} 은 이미 #{match['issue']}({match['owner']})에 연결되어 있습니다.")
                return match[0]
            new = f"{match['head']}TODO({assignee}, #{number}): [{domain} {step}]"
            if new != match[0]:
                lines.append(f"{name}:{line}  {new.lstrip('/ ')}")
            return new

        changed = TODO.sub(replace, text)
        if changed != text:
            contents[path] = changed
    missing = [f"[{domain} {step}]" if step else f"[{domain}]" for domain, step in tags if (domain, step) not in found]
    if missing:
        raise Rejected(f"해당하는 TODO가 없습니다: {', '.join(missing)}. 이슈 제목의 태그를 확인하세요.")
    if conflicts:
        raise Rejected("다른 이슈의 TODO는 덮어쓰지 않습니다.\n" + "\n".join(conflicts))
    return contents, lines


def main(argv=None, fetch=fetch_issue, root=ROOT):
    parser = argparse.ArgumentParser(description="GitHub 이슈 담당자를 코드 TODO에 연결합니다.")
    parser.add_argument("issue", type=int, help="이슈 번호")
    parser.add_argument("--apply", action="store_true", help="미리보기 대신 파일을 고칩니다")
    parser.add_argument("--assignee", help="담당자가 여러 명일 때 TODO에 쓸 GitHub ID")
    args = parser.parse_args(argv)
    try:
        issue = fetch(args.issue)
        if issue["state"] != "OPEN":
            raise Rejected(f"#{args.issue}은(는) 닫힌 이슈입니다. 구현이 끝났다면 TODO를 제거하세요.")
        tags = list(dict.fromkeys(TITLE_TAG.findall(issue["title"])))
        if not tags:
            raise Rejected(f"이슈 제목에 도메인 번호가 없습니다(예: [공고 1] 또는 [임시]). 제목: {issue['title']}")
        contents, lines = plan(root, args.issue, tags, choose_assignee(issue, args.assignee))
    except Rejected as reason:
        print(f"중단: {reason}", file=sys.stderr)
        return 1
    if not lines:
        print("바꿀 TODO가 없습니다. 이미 최신 상태입니다.")
        return 0
    print("\n".join(lines))
    if args.apply:
        for path, text in contents.items():
            path.write_bytes(text.encode("utf-8"))
        print(f"\n{len(lines)}개를 고쳤습니다. git diff로 확인한 뒤 커밋하세요.")
    else:
        print(f"\n미리보기입니다. {len(lines)}개를 고치려면 --apply를 붙여 다시 실행하세요.")
    return 0


if __name__ == "__main__":
    for stream in (sys.stdout, sys.stderr):
        # 터미널이 아니면(에이전트·파이프) Windows 기본 CP949 대신 UTF-8로 씁니다.
        stream.reconfigure(encoding=stream.encoding if stream.isatty() else "utf-8", errors="replace")
    sys.exit(main())
