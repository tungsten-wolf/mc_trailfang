"""Collect only measurements. Server logs, game data and per-player files never enter the report."""
import argparse
import csv
import gzip
import hashlib
import io
from pathlib import Path
import re
import shutil

from compare import ADVENTURE, DUEL, MANIFEST, ROOT, VERSIONS


def write_csv(path, data):
    if not data:
        raise ValueError(f"No data for {path.name}")
    cols = list(dict.fromkeys(key for row in data for key in row))
    stream = io.StringIO(newline="")
    writer = csv.DictWriter(stream, fieldnames=cols, lineterminator="\n")
    writer.writeheader()
    writer.writerows(data)
    contents = stream.getvalue().encode("utf-8")
    path.write_bytes(gzip.compress(contents, compresslevel=9, mtime=0) if path.suffix == ".gz" else contents)


def read_csv(path):
    with path.open(encoding="utf-8-sig", newline="") as src:
        return list(csv.DictReader(src))


def validate(folder, version, sha, duel=False):
    log = (folder / "server.log").read_text(encoding="utf-8", errors="replace")
    server = re.search(r"Loading Paper (\S+)", log)
    if not server or f"Enabling TrailFang v{version}" not in log or "ERROR]" in log or "PROBE FAIL" in log:
        raise ValueError(f"Server failed in {folder}")
    if not duel and (folder / "jar.sha256").read_text().strip() != sha:
        raise ValueError(f"Wrong plugin in {folder}")
    return server.group(1)


def collect(source, target):
    target.mkdir(parents=True, exist_ok=True)
    if (target / "batches.csv").resolve() != MANIFEST.resolve():
        shutil.copyfile(MANIFEST, target / "batches.csv")
    batches = read_csv(MANIFEST)
    trials, metadata, duels, adventure, extra, reach = [], [], [], [], [], []
    for version in VERSIONS:
        jar = ROOT / "releases" / f"TrailFang-{version}.jar"
        sha = hashlib.sha256(jar.read_bytes()).hexdigest()

        def record(folder, key, kind, count):
            paper = validate(folder, version, sha, duel=kind == "duel")
            metadata.append(dict(version=version, suite=kind, batch=key, rows=count, paper=paper, sha256=sha))

        for batch in batches:
            if int(batch["disabled"]) and version != VERSIONS[-1]:
                continue
            key = batch["set"]
            folder = source(version, key)
            values = read_csv(folder / "trials.csv")
            runs = int(batch["repeat"]) * int(batch["cycles"])
            first = int(batch["offset"])
            expected = {(s, i) for s in batch["scenes"].split(",") for i in range(first, first + runs)}
            if len(values) != len(expected) or {(r["scene"], int(r["run"])) for r in values} != expected:
                raise ValueError(f"Missing or duplicate runs in {folder}")
            record(folder, key, "field", len(values))
            trials.extend(dict(version=version, batch=key, **row) for row in values)
        for i, scenes in enumerate(ADVENTURE):
            key = f"adventure{i}"
            folder = source(version, key)
            lines = (folder / "adventure.txt").read_text(encoding="utf8").splitlines()
            if sorted(s.split()[0] for s in lines) != sorted(scenes.split(",")):
                raise ValueError(f"Adventure scene mismatch in {folder}")
            record(folder, key, "adventure", len(lines))
            for line in lines:
                name, *items = line.split(" | ")
                for item in items:
                    label, value = item.rsplit(" ", 1)
                    float(value)
                    adventure.append(dict(version=version, batch=key, scene=name, metric=label, mean=value))
        for key in DUEL:
            folder = source(version, key)
            rows = read_csv(folder / "results.csv")
            record(folder, key, "duel", len(rows))
            log = (folder / "server.log").read_text(encoding="utf-8", errors="replace")
            distance = re.findall(r"DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)", log)
            if len(distance) != 1:
                raise ValueError(f"Missing bite ranges in {folder}")
            bites, far, longer = distance[0]
            reach.append(dict(version=version, batch=key, bites=bites, far=far, longerThanVanilla=longer))
            duels.extend(dict(version=version, batch=key, row=i, **r) for i, r in enumerate(rows))
            for f in ("coverage", "exposure", "footwork", "sword", "windows"):
                path = folder / (f + ".csv")
                if path.exists():
                    extra.extend(dict(version=version, batch=key, metric=f, **r) for r in read_csv(path))
    write_csv(target / "trials.csv.gz", trials)
    write_csv(target / "adventure.csv", adventure)
    write_csv(target / "duels.csv.gz", duels)
    write_csv(target / "duel-details.csv.gz", extra)
    write_csv(target / "servers.csv", metadata)
    write_csv(target / "reach.csv", reach)
    print(len(trials), "field runs,", len(duels), "duel rows,", len(metadata), "Paper sessions")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("out", type=Path, help="Complete run tree produced by compare.py")
    p.add_argument("target", type=Path, help="New folder for CSV output")
    opts = p.parse_args()
    if opts.target.exists():
        p.error("Use a new output folder")
    collect(lambda version, key: opts.out / version / key, opts.target)
