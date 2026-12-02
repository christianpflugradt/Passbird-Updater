"""Write lines of code and test counts as metrics for the Statistics workflow."""

import json
import sys
from pathlib import Path
from typing import TypedDict, cast
from xml.etree import ElementTree as ET

ARG_COUNT = 4


class SccLanguage(TypedDict):
    Code: int


def lines_of_code(scc_report: list[SccLanguage]) -> int:
    return sum(language["Code"] for language in scc_report)


def test_count(results_dir: Path) -> int:
    reports = sorted(results_dir.glob("TEST-*.xml"))
    if not reports:
        message = f"No test results in {results_dir}"
        raise ValueError(message)
    return sum(int(ET.parse(report).getroot().attrib["tests"]) for report in reports)


def write_metrics(scc_path: Path, results_dir: Path, output_dir: Path) -> None:
    scc_report = cast("list[SccLanguage]", json.loads(scc_path.read_text(encoding="utf-8")))
    metrics = {
        "loc": ("LOC", "loc", lines_of_code(scc_report)),
        "tests": ("tests", "tests", test_count(results_dir)),
    }
    output_dir.mkdir(parents=True, exist_ok=True)
    for metric_id, (label, kind, value) in metrics.items():
        metric = {"id": metric_id, "label": label, "value": value, "kind": kind, "badge": True}
        _ = (output_dir / f"{metric_id}.json").write_text(json.dumps(metric, indent=2) + "\n", encoding="utf-8")


def main(argv: list[str]) -> int:
    if len(argv) != ARG_COUNT:
        print("Usage: write_count_metrics.py <scc.json> <test-results-dir> <output-dir>", file=sys.stderr)
        return 2
    write_metrics(Path(argv[1]), Path(argv[2]), Path(argv[3]))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv))
    except Exception as error:  # A crash is a technical failure, never a FAIL verdict.
        print(f"ERROR: {type(error).__name__}: {error}", file=sys.stderr)
        sys.exit(2)
