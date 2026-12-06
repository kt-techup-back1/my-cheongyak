"""Fail closed when Gradle test or coverage evidence is missing."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def executed_tests(directory):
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


def main():
    try:
        unit = executed_tests(Path("build/test-results/test"))
        integration = executed_tests(Path("build/test-results/integrationTest"))
        covered, total = line_coverage(
            Path("build/reports/jacoco/test/jacocoTestReport.xml")
        )
        print(f"Unit: {unit}, integration: {integration}, line coverage: {covered / total:.2%}")
    except (OSError, ET.ParseError, ValueError, KeyError) as exc:
        print(f"Verification failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())