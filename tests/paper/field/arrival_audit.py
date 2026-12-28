"""When a long observation catches a change after arrival, check the arrival and damage timeline separately."""
import argparse
from collections import Counter
from pathlib import Path
import re
import subprocess
import sys

from companions import HERE, ROOT, VERSIONS
from collect import read_csv, validate, write_csv
from formations import digest

SERIES = {"central": ("TOENDHOME", 10), "paired": ("TOENDHOME,TOFARHOME", 8)}
STATE = re.compile(
    r"STATE (TO(?:END|FAR)HOME) (\d+) (\S+) t=(\d+) THE_END (-?\d+),(-?\d+),(-?\d+) "
    r"hp=([\d.]+) gear=(\w+) wear=(-?\d+) tamed=(\w+) owner=(\w+) collar=(\w+) tag=(\w+)"
)


def commands(paper, folder):
    for key, (scenes, repeats) in SERIES.items():
        for version in VERSIONS:
            jar = ROOT / "releases" / f"TrailFang-{version}.jar"
            path = folder / version / key
            args = [sys.executable, "-B", HERE / "run.py", paper, jar, path, scenes,
                    "--repeat", "3", "--cycles", str(repeats), "--rate", "80", "--trace"]
            yield version, key, jar, path, args


def collect(folder, target):
    events, trials, meta = [], [], []
    for version, key, jar, path, _ in commands(None, folder):
        sha = digest(jar)
        paper = validate(path, version, sha)
        spec = dict(version=version, batch=key)
        rows = read_csv(path / "trials.csv")
        scenes, repeats = SERIES[key]
        expected = Counter((scene, i) for scene in scenes.split(",") for i in range(3 * repeats))
        if Counter((row["scene"], int(row["run"])) for row in rows) != expected:
            raise ValueError(f"Unexpected scenes at {path}")
        raw = (path / "server.log").read_text(encoding="utf-8", errors="replace")
        found = STATE.findall(raw)
        if len(found) != len(re.findall(r"STATE TO(?:END|FAR)HOME ", raw)):
            raise ValueError(f"Unrecognized audit event in {path}")
        arrived = Counter((scene, run, t) for scene, run, event, t, *_ in found if event=="arrival")
        if arrived != Counter((r["scene"], r["run"], r["arrived"]) for r in rows if int(r["arrived"])>0):
            raise ValueError(f"Unexpected arrival event at {path}")
        for scene, run, event, t, x, y, z, hp, armor, wear, tame, owner, collar, marker in found:
            events.append(dict(**spec, scene=scene, run=run, tick=t, event=event, x=x, y=y, z=z, hp=hp,
                               armor=armor, wear=wear, tamed=tame, ownerMatches=owner, collar=collar, tagMatches=marker))
        trials.extend(dict(**spec, **row) for row in rows)
        meta.append(dict(**spec, paper=paper, rows=len(rows), events=len(found), sha256=sha))
    target.mkdir(parents=True, exist_ok=True)
    write_csv(target / "arrival-tests.csv", trials)
    write_csv(target / "arrival-events.csv", events)
    write_csv(target / "arrival-servers.csv", meta)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("base", type=Path)
    parser.add_argument("--target", type=Path)
    parser.add_argument("--collect-only", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    opt = parser.parse_args()
    if opt.collect_only and not opt.target:
        parser.error("Need --target for --collect-only")
    if not opt.collect_only:
        for version, key, _, path, args in commands(opt.paper, opt.base):
            print(version, key, subprocess.list2cmdline(args), flush=True)
            if not opt.dry_run:
                if path.exists():
                    raise SystemExit(f"Use a fresh directory ({path})")
                subprocess.run(args, check=True)
    if opt.target and not opt.dry_run:
        collect(opt.base, opt.target)


if __name__ == "__main__":
    main()
