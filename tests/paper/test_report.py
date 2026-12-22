"""Check the saved Paper measurements and reject corrupted comparisons."""
import contextlib
import csv
import io
import tempfile
import unittest
from pathlib import Path

import report


class MeasurementTest(unittest.TestCase):
    def test_saved_comparison(self):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            report.compare()
        self.assertIn("버전별 대련 312장면과 블록 이동 224장면", out.getvalue())

    def test_reject_bad_scenes(self):
        # A result can have multiple bites before the player turns around.
        # firstAfterMove is relative to the change, not to the start.
        rows = report.scenes(report.SAVED / "level-3.44.3.csv")
        first = {**rows[0], "playerHitsReceived": "2", "firstBite": "30", "firstAfterMove": "10"}
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "scene.csv"

            def parse(*records):
                with path.open("w", newline="", encoding="utf-8") as f:
                    writer = csv.DictWriter(f, fieldnames=first)
                    writer.writeheader()
                    writer.writerows(records)
                return report.scenes(path)

            self.assertEqual(parse(first), [first])
            for records in ([], [first, first], [rows[1]], [first, rows[2]]):
                with self.subTest(count=len(records)), self.assertRaises(ValueError):
                    parse(*records)
            for field, value in (("firstAfterMove", "-2"), ("firstAfterMove", first["ticks"]),
                                 ("firstBite", "119"), ("firstHit", first["ticks"]),
                                 ("playerHitsReceived", "0"), ("targetTicks", "0"),
                                 ("enteredTicks", "-1"), ("exposedTicks", "999"),
                                 ("jumps", "-1"), ("cancelled", "-1"), ("falls", "-1")):
                with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                    parse({**first, field: value})

    def test_reject_bad_matrix(self):
        lines = (report.SAVED / "shapes-3.44.3.txt").read_text(encoding="utf-8").splitlines()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "matrix.txt"
            for records in (lines[:-1], lines[:-1] + lines[:1],
                            [lines[0].replace("roof=false", "roof=?"), *lines[1:]]):
                path.write_text("\n".join(records), encoding="utf-8")
                with self.assertRaises(ValueError):
                    report.shapes(path)


if __name__ == "__main__":
    unittest.main()
