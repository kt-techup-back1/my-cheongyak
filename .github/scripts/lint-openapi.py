"""Lint both tracked OpenAPI contracts, never succeed on missing specs."""
from pathlib import Path
import os
import subprocess


def main():
    paths = subprocess.check_output(["git", "ls-files", "-z"]).split(b"\0")
    specs = [p.decode("utf-8") for p in paths if p.endswith((b"/openapi.yaml", b"/openapi-first-integration.yaml"))]
    if len(specs) != 2 or any(not Path(p).is_file() for p in specs):
        raise SystemExit("Expected both tracked OpenAPI contracts")
    cli = Path(".github/tools/openapi/node_modules/.bin/redocly" + (".cmd" if os.name == "nt" else ""))
    subprocess.run([str(cli.resolve()), "lint", "--extends", "minimal", *specs], check=True)


if __name__ == "__main__":
    main()
