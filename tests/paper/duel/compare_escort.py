"""Recreate the Paper side of the 3.76.0 comparison. No worlds or server logs are exported."""
import argparse
import csv
import hashlib
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
# output prefix, --trajectory, --legacy-intent, expected server log
ARMS = {
    "old": ("v375", "", False, "LINEAR legacy"),
    "new": ("curve", "", False, "CURVE intent true"),
    "present": ("current", "current", False, "CURRENT intent true"),
    "line": ("linear", "linear", False, "LINEAR intent true"),
    "pure": ("old-curve", "curve", True, "CURVE intent false"),
    "null": ("old-current", "current", True, "CURRENT intent false"),
    "v75": ("compat", "linear", True, "LINEAR intent false"),
}
ESCORT = {"base": [], "turn": ["--curves"], "rt": ["--curves", "--realtime"], "human": ["--human"], "track": ["--human"],
          "bout": ["--human", "--bout"]}
COUNTS = {"base": 14, "turn": 12, "rt": 12, "human": 6, "track": 2, "bout": 6, "intent": 10, "defense": 8, "ward": 8, "body": 8}


def matrix():
    for arm in ARMS:
        for offset in (1300, 1360):
            for kind in ("turn", "base"):
                yield arm, kind, offset, 60
        for offset in (1500, 1600, 1700):
            yield arm, "human", offset, 100
        yield arm, "track", 0, 139
        if arm in ("old", "new", "line", "present"):
            yield arm, "bout", 1900, 100
        if arm in ("old", "new"):
            yield arm, "rt", 1420, 1
            for kind, repeat in (("intent", 10), ("ward", 12), ("defense", 12), ("body", 6)):
                yield arm, kind, 0, repeat


def command(paper, output, arm, kind, offset, repeat):
    version = "3.75.0" if arm == "old" else "3.76.0"
    # The escort experiment and the collar-team release share version 3.75.0.
    folder = "releases/escort" if version == "3.75.0" else "releases"
    jar = ROOT / folder / f"TrailFang-{version}.jar"
    args = [sys.executable, "-B", HERE / "run.py", paper, jar, output, "--repeat", str(repeat)]
    if kind in ESCORT:
        args += ["--escort", "--offset", str(offset), *ESCORT[kind]]
        _, mode, legacy, _ = ARMS[arm]
        if mode:
            args += ["--trajectory", mode]
        if legacy:
            args.append("--legacy-intent")
    else:
        args.append("--" + kind)
    return args, jar, version


def gather(raw, paper=None, tracks=None):
    audit, groups = [], {}
    for arm, kind, offset, repeat in matrix():
        folder = raw / f"{kind}-{arm}-{offset}"
        args, jar, version = command(paper, folder, arm, kind, offset, repeat)
        sha = hashlib.sha256(jar.read_bytes()).hexdigest()
        if not folder.exists() and paper:
            if kind == "track":
                if not tracks:
                    raise ValueError("Supply --tracks FILE from recorded.py")
                args.extend(["--recorded", tracks])
            print("Running", folder.name, flush=True)
            subprocess.run(args, check=True)
            if sha != hashlib.sha256(jar.read_bytes()).hexdigest():
                raise ValueError("JAR changed during run")
            (folder / "ok").write_text(sha, encoding="ascii")
        if not (folder / "ok").exists() or (folder / "ok").read_text().strip() != sha:
            raise ValueError(f"Missing or different JAR for {folder}")
        log = (folder / "server.log").read_text(encoding="utf8", errors="replace")
        required = ["version " + version, "done"]
        if kind in ESCORT:
            required += ["ward true prediction true", "trajectory " + ARMS[arm][3]]
        if kind == "track":
            required.append("movement tracks 139")
        if kind == "bout":
            required.append("bout orbit1 1901")
        body = re.findall(r"DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)", log)
        if (any(("DUELCHECK " + value) not in log for value in required) or "ERROR]" in log
                or len(body) != 1 or int(body[0][1])):
            raise ValueError(f"Check the log of {folder}")
        with (folder / "results.csv").open(encoding="utf-8-sig", newline="") as stream:
            results = list(csv.DictReader(stream))
        if len(results) != COUNTS[kind] * repeat or any(int(r["ports"]) for r in results):
            raise ValueError(f"Unexpected trials or teleports in {folder}")
        name = ARMS[arm][0]
        prefix = "" if kind in ("turn", "base") else "bot-" if kind == "human" else kind + "-"
        groups.setdefault(prefix + name, []).extend(results)
        bites, far, longer = map(int, body[0])
        audit.append(dict(suite=kind, arm=name, offset=offset, repeat=repeat, trials=len(results),
                          bites=bites, far=far, longer=longer, ports=0, sha256=sha))
    groups["audit"] = audit
    return groups


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("raw", type=Path, help="Private scratch folder for the Paper runs")
    parser.add_argument("dest", type=Path, help="New folder for anonymised CSVs")
    parser.add_argument("--paper", type=Path, help="Disposable Paper runtime for any missing trials")
    parser.add_argument("--tracks", type=Path, help="Private file created by recorded.py")
    args = parser.parse_args()
    if args.dest.exists():
        parser.error("Use a new output directory")
    groups = gather(args.raw, args.paper, args.tracks)
    args.dest.mkdir(parents=True)
    for name, group in groups.items():
        with (args.dest / (name + ".csv")).open("w", encoding="utf8", newline="") as out:
            w = csv.DictWriter(out, fieldnames=list(group[0]), lineterminator="\n")
            w.writeheader()
            w.writerows(group)
    print(len(groups["audit"]), "Paper runs exported to", args.dest)


if __name__ == "__main__":
    main()
