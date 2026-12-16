"""Protect applied Flyway files and require consecutive, unique versions."""
import argparse
import re
import subprocess

MIGRATION_PATH = "src/main/resources/db/migration"
FILENAME = re.compile(r"V([1-9][0-9]*)__[^/]+\.sql")


def migrations(ref):
    """Read paths and blob IDs from a commit so deletions and renames are visible."""
    raw = subprocess.check_output(
        ["git", "ls-tree", "-r", "-z", ref, "--", MIGRATION_PATH],
    )
    result = {}
    for entry in raw.decode("utf-8").split("\0"):
        if entry:
            metadata, path = entry.split("\t", 1)
            result[path.removeprefix(MIGRATION_PATH + "/")] = metadata.split()[2]
    return result


def verify(applied, current):
    """Return violations without allowing a rename to hide a changed file."""
    errors = []
    for name, blob in sorted(applied.items()):
        if name not in current:
            errors.append(f"Applied migration removed or renamed: {name}")
        elif current[name] != blob:
            errors.append(f"Applied migration changed: {name}")

    versions = {}
    for name in sorted(current):
        match = FILENAME.fullmatch(name)
        if match is None:
            errors.append(f"Invalid migration filename: {name}")
            continue
        version = int(match[1])
        if version in versions:
            errors.append(f"Duplicate migration version V{version}: {versions[version]}, {name}")
        versions[version] = name

    for expected, version in enumerate(sorted(versions), start=1):
        if expected != version:
            errors.append(f"Expected migration V{expected}, found V{version}")
            break

    if not versions:
        errors.append("No Flyway migrations found")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, help="40-character SHA of the applied baseline")
    args = parser.parse_args()
    if re.fullmatch(r"[0-9a-fA-F]{40}", args.base) is None or int(args.base, 16) == 0:
        parser.error("base SHA must identify an existing commit")
    if subprocess.check_output(["git", "status", "--porcelain", "--", MIGRATION_PATH]):
        print("Warning: migration worktree changes are excluded from the HEAD check.")
    errors = verify(migrations(args.base), migrations("HEAD"))
    if errors:
        parser.exit(1, "\n".join(errors) + "\n")
    print("Flyway migration history verified.")


if __name__ == "__main__":
    main()
