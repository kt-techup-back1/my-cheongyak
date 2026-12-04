"""Refresh the observed field appendix from the generated profile."""
import json

from .analyze import OUT
from .download import ROOT


def main():
    profiles = json.loads((OUT / "quality.json").read_bytes())
    path = ROOT / "reports" / "데이터_필드_명세서.md"
    start = "<!-- PROFILE START -->"
    end = "<!-- PROFILE END -->"
    report = path.read_text(encoding="utf-8")
    sections = ["## 부록 · 실제 파일의 모든 필드", "",
                "빈값은 공란·null·키 없음의 합입니다. 타입은 파싱 직후 Python 타입입니다."]
    for name, profile in profiles.items():
        rows = profile["rows"]
        sections.extend(["", f"### {name} ({rows:,}행)", "", "| 필드 | 관측 타입 | 빈값 |",
                         "|---|---|---:|"])
        for field, types in profile["fields"].items():
            count = profile["missing"][field]
            sections.append(f"| `{field}` | {', '.join(types)} | {count:,} ({count / rows:.2%}) |")
    prefix, scope = report.split(start, 1)
    _, suffix = scope.split(end, 1)
    path.write_text(prefix + start + "\n\n" + "\n".join(sections) + "\n\n" + end + suffix,
                    encoding="utf-8")


if __name__ == "__main__":
    main()
