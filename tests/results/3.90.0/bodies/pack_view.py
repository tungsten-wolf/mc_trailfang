"""Replay the 360 matched crossings with three wolves and full body contact."""
from collections import defaultdict
from pathlib import Path
import argparse
import gzip
import json
import math

from bodies import check
import bodies as b
import column as c


def capture(scratch, target):
    data = []
    sums = b.signatures()
    for version in c.VERSIONS:
        job = f"{version}-pack-PASS"
        folder = scratch / job
        _, spec = c.PLAN[job]
        check((folder / "body-seed.txt").read_text("ascii").strip() == str(c.SEED), job)
        check((folder / "body-pack.txt").read_text("ascii").strip() == "pack", job)
        rows = b.rows_of((folder / "trials.csv").read_text("utf8"))
        stamp = (folder / "jar.sha256").read_text("ascii").strip()
        for r in rows:
            r.update(job=job, group="pack", series=spec.series, version=version, sha256=stamp)
        b.check_trial_set([dict(r, lost=r["dead"]) for r in rows], job, spec, sums)
        keep = [r for r in rows if r["mode"] == "PASS"]
        traces, _ = b.detail(folder, rows, also=map(b.sample_name, keep))
        teams, tracks = defaultdict(list), defaultdict(lambda: [[], []])
        with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
            for line in log:
                if "BODY_MEMBER " in line:
                    who = dict(zip(c.MEMBER, line.split("BODY_MEMBER ", 1)[1].split(), strict=True))
                    teams[who["scene"], who["run"]].append(who)
                if "BODY_LINE " in line:
                    scene, run, tick, slot, x, y, z, _, _ = line.split("BODY_LINE ", 1)[1].split()
                    if slot != "0":
                        tail = tracks[scene, run][int(slot)-1]
                        check(len(tail) == int(tick)-1, (job, scene, run))
                        tail.append([float(x), float(y), float(z)])
        for r in keep:
            ident = r["scene"], r["run"]
            clip = traces[b.sample_name(r)]
            points = [[p[1], p[2], p[3], p[7], *p[9:]] for p in clip["p"]]
            data.append(dict(trial={k: r[k] for k in ("job", "version", "sha256", "group", "series", *b.FIELDS)},
                             team=teams[ident], path=points, tails=tracks[ident], hits=clip["h"]))
    target.parent.mkdir(exist_ok=True, parents=True)
    b.packed(target, json.dumps(data, separators=(",", ":"), allow_nan=False).encode("ascii"))


def verify(target, html=None):
    data = json.loads(gzip.decompress(target.read_bytes()))
    sums, seen, starts = b.signatures(), set(), {}
    for d in data:
        r, team, p = d["trial"], d["team"], d["path"]
        version, floor, mob, run = r["version"], r["floor"], r["mob"], int(r["run"])
        key = (floor, mob, run)
        check(version in c.VERSIONS and floor in c.FLOORS and mob in b.MOBS and 0 <= run < 24, key)
        check(r["sha256"] == sums[version] and r["mode"] == "PASS" and r["group"] == "pack", key)
        check((version, key) not in seen and len(team) == 3, key)
        seen.add((version, key))
        check(len(p) == int(r["ticks"]) and all(len(a) in (5, 7) and all(
            v is None or math.isfinite(v) for v in a) for a in p), key)
        check(abs(min(a[1] for a in p) - float(r["minY"])) < .002, key)
        check(abs(sum(h[2] for h in d["hits"]) - float(r["wolfDamage"])) < .02, key)
        initial = (r["startX"], r["startZ"], r["mobX"], r["mobZ"], r["pace"],
                   tuple((w["owner"], w["pet"], w["mobID"]) for w in team))
        check(starts.setdefault(key, initial) == initial, key)
        for i, w in enumerate(team):
            check(w["scene"] == r["scene"] and w["run"] == r["run"], key)
            c.check_wolf(w, r, i, key)
            if i:
                trail = d["tails"][i-1]
                check(len(trail) == (int(w["steps"]) if run % 4 == 0 else 0), key)
                if trail:
                    check(abs(min(a[1] for a in trail) - float(w["minY"])) < .002, key)
        d["result"] = c.outcome(r, team)
        check(int(r["lost"]) == d["result"]["dead"], key)
    check(len(seen) == len(data) == 720 and len(starts) == 360, "incomplete paired pack trials")
    if html:
        source = (b.HERE / "pack.template.html").read_text("utf8")
        check(source.count("__PACK_DATA__") == 1, "missing data slot")
        payload = json.dumps(data, ensure_ascii=False, allow_nan=False, separators=(",", ":"))
        html.write_text(source.replace("__PACK_DATA__", payload.replace("</", "<\\/")), encoding="utf8", newline="\n")
    print(len(data), "pack paths checked")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scratch", type=Path, help="optional existing raw column runs")
    parser.add_argument("--file", type=Path, default=c.HERE / "replay.json.gz")
    parser.add_argument("--html", type=Path)
    args = parser.parse_args()
    if args.scratch:
        capture(args.scratch, args.file)
    verify(args.file, args.html)
