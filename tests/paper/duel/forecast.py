"""Score LeadReplay against player samples in the published 488-round GuardLab archive."""
import argparse
import csv
import hashlib
import io
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
ARCHIVE = ROOT / "data/duels/TrailFang-duels-0001-0488.zip"


def extract(archive, path):
    """Use only player positions, ground and water flags. Never expose future samples to the predictor."""
    digest = Path(str(archive) + ".sha256").read_text().split()[0]
    if hashlib.sha256(archive.read_bytes()).hexdigest() != digest.lower():
        raise ValueError("Unexpected recording archive")
    with zipfile.ZipFile(archive) as z, path.open("w", encoding="ascii", newline="") as out:
        write = csv.writer(out, lineterminator="\n").writerow
        files = sorted(n for n in z.namelist() if "/rounds/round-" in n and n.endswith(".csv"))
        if len(files) != 488:
            raise ValueError("Expected 488 GuardLab rounds")
        for name in files:
            number = int(Path(name).stem.split("-")[-1])
            with z.open(name) as raw:
                lines = io.TextIOWrapper(raw, encoding="utf-8-sig", newline="")
                head = next(lines)
                rows = csv.DictReader((line for line in lines if ",sample,P," in line),
                                      fieldnames=next(csv.reader([head])))
                for r in rows:
                    if r["actor"] != "P" or r["event"] != "sample":
                        continue
                    dry = r.get("water") != "true" and r.get("ground") != "false" and r.get("lava") != "true"
                    write((number, r["tick"], r["x"], r["y"], r["z"], int(dry)))


def run(jar, data, output, split, baseline=None):
    def java(folder, name, plugin, *args):
        cp = os.pathsep.join([folder, str(plugin.resolve()), str(ROOT / "deps/*")])
        subprocess.run(["javac", "--release", "25", "-encoding", "UTF-8", "-proc:none", "-cp", cp,
                        "-d", folder, str(HERE / (name + ".java"))], check=True)
        subprocess.run(["java", "-cp", cp, "dev.trailfang." + name, *args], check=True)

    with tempfile.TemporaryDirectory() as d:
        reference = []
        if baseline:
            reference.append(Path(d) / "linear.bin")
            java(d, "LinearReference", baseline, data, reference[0], split)
        java(d, "LeadReplay", jar, data, output, split, *reference)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--baseline", type=Path, help="Verify every linear prediction with the 3.75.0 JAR")
    parser.add_argument("--archive", type=Path, default=ARCHIVE)
    parser.add_argument("--cache", type=Path, help="Optional local player samples CSV")
    parser.add_argument("--split", choices=["dev", "test", "all"], default="test")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as temp:
        data = args.cache or Path(temp) / "paths.csv"
        if not data.exists():
            extract(args.archive, data)
        run(args.jar, data, args.output, args.split, args.baseline)
