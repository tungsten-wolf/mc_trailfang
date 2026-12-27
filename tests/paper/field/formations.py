"""Additional checks for pressure from several sides. Keep these separate from --mobs in the main suite."""
import argparse
from collections import Counter
import hashlib
from pathlib import Path
import subprocess
import sys

from companions import HERE, ROOT, VERSIONS
from collect import read_csv, validate, write_csv


def commands(paper, base):
    for i, shape in enumerate(("ring", "stagger", "group")):
        for time in (6000, 18000):
            order = VERSIONS if (i + (time == 6000)) % 2 else VERSIONS[::-1]
            for version in order:
                jar = ROOT / "releases" / f"TrailFang-{version}.jar"
                dest = base / version / f"{shape}-{time}"
                command = [sys.executable, "-B", HERE.parent / "duel/run.py", paper, jar, dest,
                           "--mobs", "--repeat", "30", "--mob-formation", shape, "--mob-time", str(time)]
                yield version, shape, time, jar, dest, command


def digest(jar):
    return hashlib.sha256(jar.read_bytes()).hexdigest()


def collect(base, target):
    samples, servers, summary = [], [], []
    for version, shape, time, jar, dest, _ in commands(None, base):
        spec = dict(version=version, formation=shape, dayTime=time)
        sha = digest(jar)
        if (dest / "jar.sha256").read_text().strip() != sha:
            raise ValueError(f"Wrong build in {dest}")
        paper = validate(dest, version, sha, duel=True)
        rows = read_csv(dest / "results.csv")
        expected = Counter((s, 30 * i + n) for i, s in enumerate(("zombie1", "zombie3", "mortal1", "mortal3"))
                           for n in range(1, 31))
        if Counter((r["scene"], int(r["run"])) for r in rows) != expected:
            raise ValueError(f"Unexpected trials in {dest}")
        servers.append(dict(**spec, paper=paper, sha256=sha, rows=len(rows)))
        samples.extend(dict(**spec, **row) for row in rows)
        for size in (1, 3):
            sub = [r for r in rows if r["scene"].endswith(str(size))]
            summary.append(dict(**spec, wolves=size, runs=len(sub),
                                untouched=sum(int(r["ownerHits"]) == 0 for r in sub),
                                **{k: sum(int(r[k]) for r in sub) for k in ("ownerHits", "wolfHits", "bites", "ports")}))
    target.mkdir(parents=True, exist_ok=True)
    write_csv(target / "formations.csv.gz", samples)
    write_csv(target / "formation-summary.csv", summary)
    write_csv(target / "formation-servers.csv", servers)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("base", type=Path)
    parser.add_argument("--target", type=Path)
    parser.add_argument("--collect-only", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    opt = parser.parse_args()
    if opt.collect_only and not opt.target:
        parser.error("--collect-only needs --target")
    if not opt.collect_only:
        for version, shape, time, jar, dest, command in commands(opt.paper, opt.base):
            if opt.dry_run:
                print(subprocess.list2cmdline(command))
                continue
            if dest.exists():
                raise SystemExit(f"Use a fresh output directory ({dest})")
            sha = digest(jar)
            print(version, shape, time, sha, flush=True)
            subprocess.run(command, check=True)
            if digest(jar) != sha:
                raise ValueError(f"JAR changed during {dest}")
            (dest / "jar.sha256").write_text(sha + "\n", encoding="ascii")
    if opt.target and not opt.dry_run:
        collect(opt.base, opt.target)


if __name__ == "__main__":
    main()
