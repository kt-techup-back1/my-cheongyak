#!/usr/bin/env python3
"""개발 보드 상태와 GitHub 이슈 상태를 자동 전환합니다.

모드(첫 번째 인자):
  start    작업 브랜치 생성 -> 보드 '작업 예정'을 '진행 중'으로
  review   PR 준비 완료 -> '리뷰 대기', PR draft 전환·변경 요청 -> '진행 중' 복귀
  unblock  선행 이슈 종료 -> 선행 이슈가 모두 닫힌 이슈의 상태 Backlog를 Todo로
  block    선행 이슈 재오픈 -> 막힌 이슈의 상태 Todo를 Backlog로
  sync     열린 이슈 전체를 위 두 규칙으로 맞춤(선행 이슈 신규 추가 반영, 주기 실행)

보드 변경(start·review)은 PROJECT_STATUS_TOKEN(GH_TOKEN)이 필요합니다. 보드 변경 때 이슈 상태도 함께 바꾸며
(ISSUE_TOKEN), unblock·block·sync의 이슈 상태 변경은 이슈 쓰기 권한 토큰(GH_TOKEN)만 씁니다.
이슈 상태가 Todo이면 '아직 시작하지 않은 이슈'로 보고, 그래서 보드를 조회하지 않습니다.
"""
import json
import os
import re
import subprocess
import sys
import unicodedata

PROJECT_ID = "PVT_kwDOFbAyx84BuX_D"
FIELD_ID = "PVTSSF_lADOFbAyx84BuX_DzhscyxQ"
TODO = "f75ad846"
IN_PROGRESS = "47fc9ee4"
IN_REVIEW = "ee1e43f4"
DONE = "98236657"

BRANCH_RULE = re.compile(
    r"(feature|fix|docs|chore|test|refactor)/"
    r"(공고|회원|매칭|생활환경|공통|notice|member|matching|location|common)/"
    r"([1-9][0-9]*)-[A-Za-z0-9가-힣]+(?:-[A-Za-z0-9가-힣]+)*"
)

# 이름: (전환 가능한 현재 상태, 전환 후 상태). 그 밖의 상태는 건드리지 않아 되돌림·건너뛰기를 막습니다.
TRANSITIONS = {
    "start": ((TODO,), IN_PROGRESS),
    "review": ((TODO, IN_PROGRESS), IN_REVIEW),
    "rework": ((IN_REVIEW,), IN_PROGRESS),
}

# 보드 전환에 맞춰 함께 바꾸는 이슈 상태. Todo는 '아직 시작하지 않음'을 뜻하도록 유지합니다.
ISSUE_STATUS = {"start": "In progress", "review": "In review", "rework": "In progress"}

BOARD_QUERY = """
query($owner: String!, $repo: String!, $number: Int!) {
  repository(owner: $owner, name: $repo) {
    issue(number: $number) {
      state
      projectItems(first: 100) {
        nodes {
          id isArchived project { id }
          fieldValueByName(name: "Status") {
            ... on ProjectV2ItemFieldSingleSelectValue { optionId }
          }
        }
      }
    }
  }
}
"""

BOARD_MUTATION = """
mutation($project: ID!, $item: ID!, $field: ID!, $option: String!) {
  updateProjectV2ItemFieldValue(input: {
    projectId: $project, itemId: $item, fieldId: $field,
    value: {singleSelectOptionId: $option}
  }) { projectV2Item { id } }
}
"""

ISSUE_FIELDS = "number state blockedBy(first: 100) { totalCount nodes { state } }"

BLOCKING_QUERY = (
    "query($owner: String!, $repo: String!, $number: Int!) {"
    " repository(owner: $owner, name: $repo) { issue(number: $number) {"
    " blocking(first: 100) { nodes { " + ISSUE_FIELDS + " } } } } }"
)

OPEN_ISSUES_QUERY = (
    "query($owner: String!, $repo: String!, $after: String) {"
    " repository(owner: $owner, name: $repo) {"
    " issues(states: OPEN, first: 100, after: $after) {"
    " pageInfo { hasNextPage endCursor } nodes { " + ISSUE_FIELDS + " } } } }"
)


def issue_number(branch):
    match = BRANCH_RULE.fullmatch(branch or "")
    if not match or branch != unicodedata.normalize("NFC", branch):
        return None
    number = int(match.group(3))
    return number if number <= 2147483647 else None


def eligible_item(issue, sources=(TODO,)):
    """열린 이슈가 이 보드에서 sources 중 한 상태일 때만 보드 항목 ID를 돌려줍니다."""
    if not issue or issue["state"] != "OPEN":
        return None
    for item in issue["projectItems"]["nodes"]:
        if item and not item["isArchived"] and item["project"]["id"] == PROJECT_ID:
            value = item.get("fieldValueByName") or {}
            return item["id"] if value.get("optionId") in sources else None
    return None


def pr_transition(event_name, event, repository):
    """PR 이벤트를 (이슈 번호, 전환 이름)으로 바꿉니다. 대상이 아니면 None입니다."""
    pr = event.get("pull_request") or {}
    head = pr.get("head") or {}
    if (head.get("repo") or {}).get("full_name") != repository:
        return None
    action = event.get("action")
    if event_name == "pull_request":
        if action in ("opened", "reopened", "ready_for_review") and not pr.get("draft"):
            name = "review"
        elif action == "converted_to_draft":
            name = "rework"
        else:
            return None
    elif event_name == "pull_request_review":
        state = ((event.get("review") or {}).get("state") or "").lower()
        if action != "submitted" or state != "changes_requested":
            return None
        name = "rework"
    else:
        return None
    number = issue_number(head.get("ref", ""))
    return (number, name) if number else None


def unblocked(issue):
    """열린 이슈이고 선행 이슈가 1개 이상이며 전부 닫혔을 때만 True입니다. 100개 초과(잘림)는 False입니다."""
    blockers = issue.get("blockedBy") or {"totalCount": 0, "nodes": []}
    nodes = blockers["nodes"]
    return (
        issue["state"] == "OPEN"
        and blockers["totalCount"] > 0
        and blockers["totalCount"] == len(nodes)
        and all(node["state"] == "CLOSED" for node in nodes)
    )


def run_gh(args, payload=None, token=None):
    env = {**os.environ, "GH_TOKEN": token} if token else None
    result = subprocess.run(
        ["gh", "api", *args], input=payload, text=True, env=env,
        capture_output=True, check=True, timeout=25,
    )
    return json.loads(result.stdout)


def graphql(query, variables, token=None):
    response = run_gh(
        ["graphql", "--input", "-"], json.dumps({"query": query, "variables": variables}), token
    )
    if response.get("errors"):
        raise RuntimeError("GitHub GraphQL returned errors.")
    return response["data"]


def move_board(owner, repo, number, transition):
    sources, target = TRANSITIONS[transition]
    data = graphql(BOARD_QUERY, {"owner": owner, "repo": repo, "number": number})
    item = eligible_item(data["repository"]["issue"], sources)
    if not item:
        print(f"Issue #{number}: not an open item in an eligible board status; skipped.")
        return
    result = graphql(BOARD_MUTATION, {
        "project": PROJECT_ID, "item": item, "field": FIELD_ID, "option": target,
    })
    if result["updateProjectV2ItemFieldValue"]["projectV2Item"]["id"] != item:
        raise RuntimeError("Unexpected project item response.")
    print(f"Issue #{number}: board status moved by '{transition}'.")
    issue_token = os.environ.get("ISSUE_TOKEN")
    if not issue_token:
        print(f"::warning::ISSUE_TOKEN is not configured. Issue #{number} status not updated.")
        return
    run_gh(["-X", "PATCH", f"repos/{owner}/{repo}/issues/{number}", "-f", f"status={ISSUE_STATUS[transition]}"],
           token=issue_token)
    print(f"Issue #{number}: issue status set to {ISSUE_STATUS[transition]}.")


def release_backlog(owner, repo, candidates, dry_run=False):
    """선행 이슈가 모두 닫힌 후보 중 이슈 상태가 Backlog인 것만 Todo로 바꿉니다."""
    moved = []
    for issue in candidates:
        if not unblocked(issue):
            continue
        number = issue["number"]
        current = (run_gh([f"repos/{owner}/{repo}/issues/{number}"]).get("status") or {}).get("name")
        if current != "Backlog":
            print(f"Issue #{number}: status is {current!r}, not Backlog; skipped.")
            continue
        if dry_run:
            print(f"Issue #{number}: would move Backlog -> Todo.")
        else:
            run_gh(["-X", "PATCH", f"repos/{owner}/{repo}/issues/{number}", "-f", "status=Todo"])
            print(f"Issue #{number}: Backlog -> Todo (all blocking issues closed).")
        moved.append(number)
    return moved


def blocked(issue):
    """열린 이슈이고 선행 이슈 중 열린 것이 하나라도 있으면 True입니다."""
    nodes = (issue.get("blockedBy") or {"nodes": []})["nodes"]
    return issue["state"] == "OPEN" and any(node["state"] == "OPEN" for node in nodes)


def hold_backlog(owner, repo, candidates, dry_run=False):
    """열린 선행 이슈가 있는 후보 중 이슈 상태가 Todo인 것만 Backlog로 되돌립니다.

    작업을 시작하면 이슈 상태가 In progress 이상으로 바뀌므로(move_board), Todo는 시작 전 이슈입니다.
    """
    moved = []
    for issue in candidates:
        if not blocked(issue):
            continue
        number = issue["number"]
        current = (run_gh([f"repos/{owner}/{repo}/issues/{number}"]).get("status") or {}).get("name")
        if current != "Todo":
            print(f"Issue #{number}: status is {current!r}, not Todo; skipped.")
            continue
        if dry_run:
            print(f"Issue #{number}: would move Todo -> Backlog.")
        else:
            run_gh(["-X", "PATCH", f"repos/{owner}/{repo}/issues/{number}", "-f", "status=Backlog"])
            print(f"Issue #{number}: Todo -> Backlog (open blocking issue exists).")
        moved.append(number)
    return moved


def open_issues(owner, repo):
    after = None
    while True:
        data = graphql(OPEN_ISSUES_QUERY, {"owner": owner, "repo": repo, "after": after})
        page = data["repository"]["issues"]
        yield from page["nodes"]
        if not page["pageInfo"]["hasNextPage"]:
            return
        after = page["pageInfo"]["endCursor"]


def main(argv):
    mode = argv[1] if len(argv) > 1 else ""
    with open(os.environ["GITHUB_EVENT_PATH"], encoding="utf-8") as file:
        event = json.load(file)
    event_name = os.environ.get("GITHUB_EVENT_NAME", "")
    repository = os.environ["GITHUB_REPOSITORY"]
    owner, repo = repository.split("/", 1)

    if mode in ("start", "review"):
        if mode == "start":
            is_branch = event.get("ref_type") == "branch"
            target = (issue_number(event.get("ref", "")), "start") if is_branch else None
        else:
            target = pr_transition(event_name, event, repository)
        if not target or not target[0]:
            print("Not a valid work branch event; skipped.")
            return
        if not os.environ.get("GH_TOKEN"):
            print("::warning::PROJECT_STATUS_TOKEN is not configured. Project update skipped.")
            return
        move_board(owner, repo, *target)
    elif mode in ("unblock", "block", "sync"):
        dry_run = os.environ.get("DRY_RUN") == "true"
        if mode == "sync":
            candidates = list(open_issues(owner, repo))
        else:
            data = graphql(BLOCKING_QUERY, {
                "owner": owner, "repo": repo, "number": event["issue"]["number"],
            })
            candidates = data["repository"]["issue"]["blocking"]["nodes"]
        changed = []
        if mode in ("unblock", "sync"):
            changed += release_backlog(owner, repo, candidates, dry_run)
        if mode in ("block", "sync"):
            changed += hold_backlog(owner, repo, candidates, dry_run)
        if not changed:
            print("No issue status to change.")
    else:
        raise SystemExit("usage: project_status.py start|review|unblock|block|sync")


if __name__ == "__main__":
    main(sys.argv)
