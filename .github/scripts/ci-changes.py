"""Select CI checks; default to full validation on uncertain input."""
import json
import os
import re
from pathlib import Path
import subprocess

CHECKS = ("workflow", "openapi", "backend")


def documentation(path):
    return path in {"README.md", "SECURITY.md"} or (
        path.startswith(("docs/", "산출물/")) and path.lower().endswith(".md")
    )


def select(paths):
    github = any(p.startswith(".github/") for p in paths)
    return {
        "workflow": github,
        "openapi": github or any(p.lower().endswith((".yaml", ".yml", ".json")) for p in paths),
        # Only proven documentation changes may skip the backend. New or unknown paths run it.
        "backend": not paths or any(not documentation(p) for p in paths),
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
