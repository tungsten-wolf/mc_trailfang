"""Validate saved Paper rows, reproduce the integration summary and compare matched starts."""
from collections import Counter, defaultdict
from pathlib import Path
from statistics import median
import argparse
import csv
import gzip
import hashlib
import io
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / "tests/paper/field"))
from integration import AXE, DUEL, HOLDOUT, jobs


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def read(path):
    with (gzip.open if path.suffix == ".gz" else open)(path, "rt", encoding="utf-8-sig") as inp:
        yield from csv.DictReader(inp)


def key(row):
    return row["scene"], int(row["run"])


def grouped(path):
    result = defaultdict(list)
    for row in read(path):
        result[row["job"]].append(row)
    return result


def fingerprints(rows):
    out = {}
    for r in rows:
        actor = (*key(r), r["actor"])
        require(actor not in out, actor)
        out[actor] = tuple(r[k] for k in ("type", "mount", "speed", "knockResist", "hp", "x", "y", "z"))
    return out


def summarize(where):
    specs = {name: (f"3.{version}.0", flags) for name, version, flags in jobs()}
    manifest = list(read(where / "servers.csv"))
    require([row["job"] for row in manifest] == list(specs), "Missing or duplicate job")
    trials = grouped(where / "trials.csv.gz")
    starts = grouped(where / "starts.csv.gz")
    hits = grouped(where / "hits.csv.gz")
    fields = set(specs) - set(DUEL) - {"guard"}
    for data in (trials, starts, hits):
        require(set(data) == fields, "Field jobs differ")
    guard = list(read(where / "guard.csv"))
    require(len(guard) == 384 and not any(int(r["treatmentBites"]) for r in guard), "Curing protection")
    trials["guard"] = guard
    for extra in ("mobs", "defense", "body"):
        trials.update(grouped(where / (extra + ".csv")))
    require(set(trials) == set(specs), "Incomplete trial groups")

    report = []
    fingerprints_by_job = {}
    for server in manifest:
        name = server["job"]
        version, flags = specs[name]
        jar = ROOT / f"releases/TrailFang-{version}.jar"
        sha = hashlib.sha256(jar.read_bytes()).hexdigest()
        require(sha == server["jar"] == Path(str(jar) + ".sha256").read_text().split()[0], name)
        require(server["version"] == version and " ".join(flags) == server["args"], name)
        rows = trials[name]
        ids = {key(r) for r in rows}
        require(len(ids) == len(rows) == int(server["count"]), (name, "trial IDs"))
        if name in DUEL:
            require(len(rows) == dict(body=32, defense=64, group6=120, group18=120)[name], name)
        else:
            n = int(flags[flags.index("--repeat") + 1]) * int(flags[flags.index("--cycles") + 1])
            offset = int(flags[flags.index("--offset") + 1])
            require(ids == {(scene, i) for scene in flags[0].split(",")
                            for i in range(offset, offset + n)}, (name, "scene or run mismatch"))

        def total(field):
            return sum(int(r[field]) for r in rows) if field in rows[0] else ""

        pack_hits = pack_bites = ""
        if name in fields:
            fp = fingerprints(starts[name])
            fingerprints_by_job[name] = fp
            require({k[:2] for k in fp} == ids, (name, "starts"))
            events = defaultdict(Counter)
            for hit in hits[name]:
                require(key(hit) in ids, (name, key(hit)))
                source, target = hit["from"], hit["to"]
                counter = events[key(hit)]
                if source.startswith("M") and target == "P":
                    counter["ownerHits"] += 1
                if source.startswith("M") and target.startswith("W"):
                    counter["packHits"] += 1
                    counter["wolfHits"] += int(target == "W")
                if source.startswith("W") and target.startswith("M"):
                    counter["packBites"] += 1
                    counter["bites"] += int(source == "W")
            for r in rows:
                for stat in ("ownerHits", "wolfHits", "bites"):
                    require(events[key(r)][stat] == int(r[stat]), (name, key(r), stat))
            pack_hits = sum(counter["packHits"] for counter in events.values())
            pack_bites = sum(counter["packBites"] for counter in events.values())
        first = [int(r["firstBite"]) for r in rows if r.get("firstBite") and int(r["firstBite"]) >= 0]
        report.append(dict(job=name, version=version, trials=len(rows), ownerHits=total("ownerHits"),
                           wolfHits=total("wolfHits"), packHits=pack_hits, bites=total("bites"),
                           packBites=pack_bites, firstBiteN=len(first) if "firstBite" in rows[0] else "",
                           medianFirstBite=median(first) if first else "", lost=total("lost"),
                           ports=total("ports"), unsafe=total("unsafe"), lavaTicks=total("lavaTicks"),
                           burnTicks=total("burnTicks"), fallTicks=total("fallTicks")))

    old = grouped(HERE.parent / "3.82.0/starts.csv.gz")
    for job in ("paired", "cross", "squad", "holdout", "join", "patrol"):
        require(fingerprints_by_job[job] == fingerprints(old[job + "82"]), (job, "archived starts"))
    for prefix, offsets in (("repeat", HOLDOUT), ("axe", AXE)):
        for offset in offsets:
            old_job = f"{prefix}{offset}v82"
            new_job = "holdout" if prefix == "repeat" and offset == HOLDOUT[0] else f"{prefix}{offset}v83"
            require(fingerprints_by_job[old_job] == fingerprints_by_job[new_job], (new_job, "starts"))

    checks = list(read(where / "watch.csv"))
    require(len(checks) == 94 and len({r["probe"] for r in checks}) == 12
            and all(r["passed"] == "1" for r in checks), "Watch")
    require(Counter(r["stage"] for r in read(where / "armor.csv")) == {"1": 1, "2": 7, "3": 57}, "Armor")
    require([r["index"] for r in read(where / "kit.csv")] == list(map(str, range(8))), "GuardLab")
    require({r["job"]: r["checks"] for r in read(where / "spar.csv")} ==
            {"spar": "50", "standalone": "50"}, "TrailSpar")
    print("Watch 94, armor 65, GuardLab 8, TrailSpar 50 + 50. Starts and damage events verified.")
    for prefix, offsets in (("repeat", HOLDOUT), ("axe", AXE)):
        for version in ("82", "83"):
            names = {f"{prefix}{offset}v{version}" for offset in offsets}
            if prefix == "repeat" and version == "83":
                names.add("holdout")
            sub = [r for r in report if r["job"] in names]
            print(prefix, version, {k: sum(r[k] for r in sub)
                                   for k in ("trials", "ownerHits", "wolfHits", "bites", "lost")})
    text = io.StringIO()
    writer = csv.DictWriter(text, fieldnames=report[0], lineterminator="\n")
    writer.writeheader()
    writer.writerows(report)
    return text.getvalue()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=HERE, help="Folder created by collect.py")
    parser.add_argument("--write", action="store_true", help="Write a new summary.csv instead of checking it")
    options = parser.parse_args()
    summary = summarize(options.data)
    path = options.data / "summary.csv"
    if options.write:
        with path.open("x", encoding="utf-8", newline="") as out:
            out.write(summary)
    else:
        require(summary == path.read_text(encoding="utf-8"), "Summary differs")
    print("Summary OK")
