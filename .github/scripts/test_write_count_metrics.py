import json
import tempfile
import unittest
from pathlib import Path
from typing import cast

import write_count_metrics

SCC = [{"Name": "Kotlin", "Code": 1200}, {"Name": "Java", "Code": 34}]


def suite(tests: int) -> str:
    return f'<testsuite name="s" tests="{tests}" skipped="0" failures="0"/>'


class WriteCountMetricsTest(unittest.TestCase):
    def test_writes_lines_of_code_and_test_counts_as_badge_metrics(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            _ = (root / "scc.json").write_text(json.dumps(SCC), encoding="utf-8")
            (root / "results").mkdir()
            _ = (root / "results" / "TEST-a.xml").write_text(suite(5), encoding="utf-8")
            _ = (root / "results" / "TEST-b.xml").write_text(suite(7), encoding="utf-8")
            write_count_metrics.write_metrics(root / "scc.json", root / "results", root / "out")
            loc = cast("object", json.loads((root / "out" / "loc.json").read_text(encoding="utf-8")))
            tests = cast("object", json.loads((root / "out" / "tests.json").read_text(encoding="utf-8")))
        self.assertEqual(loc, {"id": "loc", "label": "LOC", "value": 1234, "kind": "loc", "badge": True})
        self.assertEqual(tests, {"id": "tests", "label": "tests", "value": 12, "kind": "tests", "badge": True})

    def test_rejects_missing_test_results(self) -> None:
        with tempfile.TemporaryDirectory() as directory, self.assertRaises(ValueError):
            _ = write_count_metrics.test_count(Path(directory))


if __name__ == "__main__":
    _ = unittest.main()
