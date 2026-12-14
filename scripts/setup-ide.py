#!/usr/bin/env python3
"""Install MyCheongyak TODO filters without replacing personal IDE settings."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from datetime import datetime
import xml.etree.ElementTree as ET

NAMES = ("김한욱", "강영훈", "김동윤", "심민승", "박상민")
FILTERS = {
    **{f"마이청약: {name}": rf"\bTODO\({name},\s*#[0-9]+\):.*"
       for name in NAMES},
    "마이청약: 미배정": r"\bTODO:\s*.*",
}


def merge(raw):
    """Keep pattern indices stable; append only missing patterns and filters."""
    if raw is None:
        root = ET.Element("application")
    else:
        if b"<!DOCTYPE" in raw.upper():
            raise ValueError("DOCTYPE is not supported")
        root = ET.fromstring(raw, parser=ET.XMLParser(
            target=ET.TreeBuilder(insert_comments=True, insert_pis=True)))
    if root.tag != "application":
        raise ValueError("Unexpected editor.xml root")
    components = root.findall("./component[@name='TodoConfiguration']")
    if len(components) > 1:
        raise ValueError("Multiple TodoConfiguration components")
    if components:
        component = components[0]
    else:
        component = ET.SubElement(root, "component", name="TodoConfiguration")
        # Preserve IntelliJ's usual built-in TODO/FIXME patterns.
        for pattern in (r"\btodo\b.*", r"\bfixme\b.*"):
            ET.SubElement(component, "pattern", pattern=pattern)
    patterns = component.findall("pattern")
    changes = []
    for name, regex in FILTERS.items():
        matches = [i for i, p in enumerate(patterns)
                   if p.get("pattern") == regex]
        existing = component.findall("filter")
        same_name = [f for f in existing if f.get("name") == name]
        if same_name:
            if len(same_name) != 1:
                raise ValueError(f"Duplicate filter: {name}")
            refs = same_name[0].findall("pattern")
            if (len(refs) == 1
                    and refs[0].get("index") in {str(i) for i in matches}):
                continue
            raise ValueError(f"Existing personal filter conflicts: {name}")
        if matches:
            index = matches[0]
        else:
            index = len(patterns)
            p = ET.Element("pattern", pattern=regex)
            # Insert before filters, after all prior patterns.
            children = list(component)
            last = max((i for i, child in enumerate(children)
                        if child.tag == "pattern"), default=-1)
            component.insert(last + 1, p)
            patterns.append(p)
        f = ET.SubElement(component, "filter", name=name)
        ET.SubElement(f, "pattern", index=str(index))
        changes.append(name)
    if not changes:
        return raw, changes
    return ET.tostring(root, encoding="utf-8", xml_declaration=True), changes


def discover():
    if sys.platform == "win32":
        base = Path(os.environ["APPDATA"]) / "JetBrains"
    elif sys.platform == "darwin":
        base = Path.home() / "Library/Application Support/JetBrains"
    else:
        base = Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config")) / "JetBrains"
    candidates = []
    for path in base.glob("*"):
        match = re.fullmatch(r"(?:IntelliJIdea|IdeaIC)(\d{4}(?:\.\d+)+)", path.name)
        if match and (path / "options").is_dir():
            candidates.append((tuple(map(int, match[1].split("."))), path))
    if not candidates:
        raise ValueError("No IntelliJ config found. Use --config-dir.")
    candidates.sort(key=lambda item: item[0], reverse=True)
    if len(candidates) > 1 and candidates[0][0] == candidates[1][0]:
        raise ValueError("Multiple latest IntelliJ configs. Use --config-dir.")
    return candidates[0][1]


def is_windows_ide_process(process):
    # Only the exact JetBrains stdio MCP launcher is exempt. Unknown
    # command lines must block writes, not silently bypass the guard.
    name = (process.get("Name") or "").lower()
    if name not in {"idea.exe", "idea64.exe", "idea64a.exe"}:
        return False
    command = process.get("CommandLine") or ""
    proxy = re.fullmatch(
        r'\s*(?:"[^"]*\\idea(?:64a?)?\.exe"|[^\s"]*\\idea(?:64a?)?\.exe)'
        r'\s+stdioMcpServer\s*', command, re.IGNORECASE)
    return proxy is None


def ensure_ide_closed():
    if sys.platform == "win32":
        command = (
            "$ErrorActionPreference='Stop'; "
            "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; "
            "@(Get-CimInstance Win32_Process | Where-Object { "
            "$_.Name -in @('idea.exe','idea64.exe','idea64a.exe') } | "
            "Select-Object Name,ProcessId,CommandLine) | ConvertTo-Json -Compress"
        )
        output = subprocess.check_output(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command],
            encoding="utf-8-sig").strip()
        processes = json.loads(output) if output else []
        if isinstance(processes, dict):
            processes = [processes]
        if not isinstance(processes, list):
            raise ValueError("Unexpected Windows process query response")
        running = any(is_windows_ide_process(p) for p in processes)
    else:
        output = subprocess.check_output(["ps", "-axo", "comm="], text=True)
        running = any(re.search(r"(?i)(?:IntelliJ IDEA|(?:^|/)idea(?:\.sh)?$)", line.strip())
                      for line in output.splitlines())
    if running:
        raise ValueError("Close IntelliJ IDEA completely before applying.")


def install(config_dir, apply=False):
    options = config_dir / "options"
    if not options.is_dir():
        raise ValueError(f"Invalid config directory: {config_dir}")
    path = options / "editor.xml"
    if path.is_symlink():
        raise ValueError("Refusing to replace a symlink")
    raw = path.read_bytes() if path.exists() else None
    updated, changes = merge(raw)
    print(f"Target: {path}")
    for name in changes:
        print(f"  + {name}")
    if not changes:
        print("Already installed; no changes.")
        return
    if not apply:
        print("Preview only. Close IntelliJ, then run again with --apply.")
        return
    ensure_ide_closed()
    backup = None
    if raw is not None:
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S-%f")
        backup = options / f"editor.xml.mycheongyak-{stamp}.bak"
        with backup.open("xb") as f:
            f.write(raw)
        print(f"Backup: {backup}")
    fd, tmp = tempfile.mkstemp(prefix=".mycheongyak-", suffix=".tmp", dir=options)
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(updated)
            f.flush()
            os.fsync(f.fileno())
        if raw is not None:
            shutil.copymode(path, tmp)
        ensure_ide_closed()
        if (path.read_bytes() if path.exists() else None) != raw:
            raise ValueError("editor.xml changed concurrently; retry after closing IntelliJ.")
        os.replace(tmp, path)
    finally:
        Path(tmp).unlink(missing_ok=True)
    print("Installed. Start IntelliJ and select your TODO filter.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config-dir", type=Path, help="IntelliJ config root (contains options/)")
    parser.add_argument("--apply", action="store_true", help="Write changes; default is preview")
    args = parser.parse_args()
    try:
        install(args.config_dir or discover(), args.apply)
    except (OSError, ValueError, ET.ParseError, subprocess.SubprocessError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
