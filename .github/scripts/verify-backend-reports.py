"""Fail closed when Gradle test or coverage evidence is missing."""
# Gradle이 "성공"이라고 해도, 테스트 결과 XML과 JaCoCo 커버리지 보고서가 실제로 있고
#  단위·통합 테스트가 각각 1개 이상 실행되었는지 다시 확인합니다. 설정 실수로 테스트가 0개 실행된 빌드를 통과시키지 않기 위해서입니다.
#  테스트: test_verify_backend_reports.py
import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def executed_tests(directory, skipped=None):
    paths = sorted(directory.glob("TEST-*.xml"))
    if not paths:
        raise ValueError(f"No JUnit XML in {directory}")
    executed = 0
    for path in paths:
        suite = ET.parse(path).getroot()
        if suite.tag != "testsuite":
            raise ValueError(f"Invalid JUnit report: {path}")
        for case in suite.findall("testcase"):
            if case.find("failure") is not None or case.find("error") is not None:
                raise ValueError(f"Failed test in {path}")
            if case.find("skipped") is None:
                executed += 1
            elif skipped is not None:
                classname = case.get("classname", suite.get("name", path.stem))
                skipped.append((classname, case.get("name", "(unknown test)")))
    if executed == 0:
        raise ValueError(f"No executed tests in {directory}")
    return executed


def line_coverage(path):
    root = ET.parse(path).getroot()
    line = root.find("./counter[@type='LINE']")
    if root.tag != "report" or line is None:
        raise ValueError("Missing aggregate JaCoCo LINE counter")
    covered = int(line.attrib["covered"])
    missed = int(line.attrib["missed"])
    total = covered + missed
    if covered < 0 or missed < 0 or total == 0:
        raise ValueError("Invalid or empty JaCoCo line coverage")
    if covered * 100 < total * 70:
        raise ValueError(f"Line coverage {covered / total:.2%} below 70%")
    return covered, total


def require_allowed_skips(path, skipped):
    allowed = set(path.read_text(encoding="utf-8").splitlines())
    unexpected = sorted(
        f"{classname}#{name}" for classname, name in skipped
        if f"{classname.replace('$', '.')}#{name.split('(', 1)[0]}" not in allowed
    )
    if unexpected:
        raise ValueError("Unexpected skipped tests: " + ", ".join(unexpected))


def main(check_skips=False):
    try:
        skipped = []
        unit = executed_tests(Path("build/test-results/test"), skipped)
        integration = executed_tests(Path("build/test-results/integrationTest"), skipped)
        if check_skips:
            require_allowed_skips(Path(".local/ci/allowed-junit-skips.txt"), skipped)
        covered, total = line_coverage(
            Path("build/reports/jacoco/test/jacocoTestReport.xml")
        )
        print(f"Unit: {unit}, integration: {integration}, line coverage: {covered / total:.2%}")
        print(f"Skipped tests: {len(skipped)}")
        for classname, name in sorted(skipped):
            print(f"- {classname} — {name}")
    except (OSError, ET.ParseError, ValueError, KeyError) as exc:
        print(f"Verification failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check-skips", action="store_true", help="Require source-verified JUnit skips")
    sys.exit(main(parser.parse_args().check_skips))
