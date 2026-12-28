"""Observe a wounded wolf pursued away from its owner, then remove one threat at a known time."""
import argparse
from collections import defaultdict
from contextlib import ExitStack
import gzip
import math
from pathlib import Path
from statistics import median
import subprocess
import sys

import collect
import verify as v
from retreat import trial

HERE = Path(__file__).resolve().parent
VERSIONS = {"83":"3.83.0", "preview":"3.84.0", "previous":"3.84.1", "draft":"3.84.2", "84":"3.84.3", "again":"3.84.3"}
SCENES = "PIGFAR,PIGRIM"


def setup(scenes, lanes, rounds, offset, rate, ticks, seed, first, step, sensors):
    return trial(scenes, lanes, rounds, offset, rate, ticks, seed, first, step,
                 flags=f"--ambient-time 0 --sensor-seed {sensors} --owner-motion")


FLAGS = {
    "far": setup(SCENES,20,4,98960,85,190,8577,30,287,235),
    "rim": setup(SCENES,24,6,101460,85,301,8547,96,312,1871),
    "holdout": setup(SCENES,24,7,103260,84,321,9141,82,317,728),
    "ring20": setup(SCENES,18,3,119410,20,221,8019,39,317,2441),
    "unseen": setup(SCENES,24,8,124930,85,241,3570,53,271,1389),
    "farther": setup(SCENES,30,10,151230,85,281,6343,93,367,3851),
    "home": setup("PIGHOME",24,4,102710,85,401,9137,111,305,1865),
}
RAW = ("trials","actors","starts","hits","ports","weapons","contacts","strikes")


def jobs():
    for case, flags in FLAGS.items():
        for tag, version in VERSIONS.items():
            if tag == "again" and case not in ("holdout", "home"):
                continue
            if case == "farther" and tag not in ("83", "draft", "84"):
                continue
            yield case+"-"+tag, case, tag, version, flags


def jar(version):
    return collect.ROOT / f"releases/TrailFang-{version}.jar"


def run(server, output, selected):
    for job, case, tag, version, flags in jobs():
        if selected and tag not in selected:
            continue
        print(job, flush=True)
        subprocess.run([sys.executable, "-B", collect.ROOT / "tests/paper/field/run.py",
                        server, jar(version), output / job, *flags], check=True, stdout=subprocess.DEVNULL)


def collect_home(archive, source):
    # The fixture is removed just before sampling tick 101. Store both actual
    # end points, so the distance, missed returns and timing can be recomputed.
    out = archive.sink("home", b"scene,run,tick,actor,x,y,z,hp")
    with gzip.open(source / "frames.csv.gz", "rb") as stream:
        fields = stream.readline().strip().split(b",")
        use = [fields.index(k) for k in b"scene,run,tick,actor,x,y,z,hp".split(b",")]
        for raw in stream:
            q = raw.strip().split(b",")
            if q[3] == b"M1":
                assert int(q[2]) < 101
            elif int(q[2]) >= 101:
                assert q[3] in {b"P",b"W"}
                out.write(source.name.encode("ascii")+b","+b",".join(q[i] for i in use)+b"\n")


EXAMPLES = {("PIGRIM", 124945), ("PIGRIM", 151484)}


def selected(rows):
    result = set(EXAMPLES)
    first = set()
    for r in rows:
        key = (r["scene"], int(r["run"]))
        if (r["scene"] not in first or int(r["ownerDeaths"]) or int(r["wolfDeaths"])
                or int(r["fallTicks"]) or int(r["ports"])):
            first.add(r["scene"])
            result.add(key)
    return result


def samples(source, dest):
    import variants
    keep = {(s.encode(), str(r).encode()) for s, r in selected(v.read(dest/"cases.csv"))}
    with ExitStack() as stack:
        out = collect.Archive(dest, stack)
        for job, _, _, _, _ in jobs():
            src = source / job
            out.actions(src, only=keep)
            with gzip.open(src/"frames.csv.gz", "rb") as f:
                sink = out.sink("positions", variants.position(f.readline()))
                prefix = job.encode() + b","
                for row in f:
                    scene, run, _ = row.split(b",", 2)
                    if (scene, run) in keep:
                        sink.write(prefix + variants.position(row) + b"\n")


def pack(source, dest):
    dest.mkdir(parents=True)
    meta = []
    with ExitStack() as stack:
        out = collect.Archive(dest, stack)
        for job, case, tag, version, flags in jobs():
            src = source / job
            sha = (src / "jar.sha256").read_text().strip()
            paper, java, *_ = collect.validate(src, version, False)
            assert sha == v.digest(jar(version))
            meta.append(dict(job=job, version=version, sha256=sha, paper=paper, java=java, args=" ".join(flags),
                             frameSha=v.digest(src/"frames.csv.gz"), decisionSha=v.digest(src/"decisions.csv.gz")))
            for name in RAW:
                out.raw(src, name)
            if case == "home":
                collect_home(out, src)
    v.save_or_check(dest / "servers.csv", meta, True)
    check(dest, True, source)


def reunion(data, k, row):
    by_tick = defaultdict(dict)
    for sample in data["home"][k]:
        mark = by_tick[int(sample["tick"])]
        actor = sample["actor"]
        assert actor not in mark and actor in ("P","W")
        if float(sample["hp"]) > 0:
            mark[actor] = tuple(float(sample[c]) for c in ("x","y","z"))
    assert set(by_tick) == set(range(101,402))
    distances = {t: math.dist(s["P"],s["W"]) for t,s in by_tick.items() if s.keys() >= {"P","W"}}
    if not row["wolfDeaths"] and not row["ownerDeaths"]:
        assert len(distances) == 301
    row["returnTicks"] = min((t-101 for t,d in distances.items() if d <= 5), default="")
    row["endDistance"] = round(distances[401],4) if 401 in distances else ""
    row["returned"] = int(row["returnTicks"] != "" and not row["wolfDeaths"] and not row["ownerDeaths"])
    row["walkedBack"] = int(row["returned"] and not row["ports"])
    row["outside"] = int(401 in distances and distances[401] > 5)


def check(folder, write=False, source=None):
    meta = list(v.read(folder / "servers.csv"))
    assert [row["job"] for row in meta] == [a[0] for a in jobs()]
    streams = {name:v.Stream(folder,name) for name in (*RAW,"home")}
    totals, examples, baseline, initial = [], [], {}, {}
    for m, (job, case, tag, version, flags) in zip(meta, jobs(), strict=True):
        assert m["paper"] == "26.4-64-main@fa1a15d" and m["java"] == "25"
        assert m["args"] == " ".join(flags)
        assert m["version"] == version and m["sha256"] == v.digest(jar(version))
        data = {name:s.take(job) for name,s in streams.items()}
        assert len(data["trials"]) == v.count(flags)
        keys = sorted(data["trials"])
        if tag == "83":
            initial = {k:(v.values(data["starts"][k]), v.values(data["actors"][k])) for k in keys}
        assert list(initial) == keys
        rows = []
        for k in keys:
            assert initial[k] == (v.values(data["starts"][k]), v.values(data["actors"][k]))
            start = {r["actor"]:r for r in data["starts"][k]}
            assert float(start["W"]["hp"]) == 7 and start["M1"]["type"] == "PIGLIN"
            assert any("=" in q["sensors"] for q in data["actors"][k])
            (weapon,) = data["weapons"][k]
            assert weapon["firstUse"] == "1" and weapon["weapon"] == "GOLDEN_SPEAR"
            if case == "home":
                assert int(weapon["alive"]) == 100
            (trial_row,) = data["trials"][k]
            wolf = [e for e in data["hits"][k] if e["to"]=="W"]
            owner = [e for e in data["hits"][k] if e["to"]=="P"]
            assert len(wolf) == int(trial_row["wolfHits"]) and len(owner) == int(trial_row["ownerHits"])
            assert len(data["ports"][k]) == int(trial_row["ports"])
            for events, column in ((wolf,"lost"),(owner,"self")):
                assert sum(float(e["damage"]) >= float(e["hp"]) > 0 for e in events) == int(trial_row[column])
            contacts = [r for r in data["contacts"][k] if r["victim"]=="W"]
            assert len(contacts) == sum(r["damageType"]=="spear" and r["victim"]=="W" for r in data["strikes"][k])
            row = dict(job=job,scene=k[0],run=k[1],ownerHits=len(owner),wolfHits=len(wolf),
                       ownerDeaths=int(trial_row["self"]),wolfDeaths=int(trial_row["lost"]),
                       fallTicks=int(trial_row["fallTicks"]),ports=int(trial_row["ports"]),
                       furthest=float(trial_row["furthest"]),negative=sum(float(e["receiving"])<0 for e in contacts),
                       returned=0,walkedBack=0,outside=0,returnTicks="",endDistance="")
            if tag == "83":
                baseline[case,k] = row
            for column in ("ownerHits","wolfHits","ownerDeaths","wolfDeaths"):
                row[column+"Up"] = int(row[column] > baseline[case,k][column])
            if case=="home":
                reunion(data,k,row)
            rows.append(row)
        examples.extend(rows)
        stats = dict(job=job, n=len(rows))
        for c in ("ownerHits","wolfHits","ownerDeaths","wolfDeaths","ownerHitsUp","wolfHitsUp","ownerDeathsUp",
                  "wolfDeathsUp","fallTicks","ports","negative","returned","walkedBack","outside"):
            stats[c] = sum(r[c] for r in rows)
        stats["maxDistance"] = max(r["furthest"] for r in rows)
        stats["p90Distance"] = sorted(r["furthest"] for r in rows)[math.ceil(.9*len(rows))-1]
        times = sorted(r["returnTicks"] for r in rows if r["returned"])
        stats["medianTicks"] = median(times) if times else ""
        stats["p90Ticks"] = times[math.ceil(.9*len(times))-1] if times else ""
        totals.append(stats)
        print(*stats.values())
    assert all(s.head is None for s in streams.values())
    v.save_or_check(folder/"summary.csv", totals, write)
    v.save_or_check(folder/"cases.csv", examples, write)
    if source is not None:
        assert write
        samples(source, folder)
    assert all((folder/(name + ".csv.gz")).is_file() for name in ("positions","actions"))
    checksum = "".join(f"{v.digest(p)}  {p.name}\n" for p in sorted(folder.glob("*.csv*")))
    manifest = folder/"SHA256SUMS"
    if write:
        manifest.write_bytes(checksum.encode("ascii"))
    assert manifest.read_text(encoding="ascii") == checksum


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, nargs=2, metavar=("PAPER","SCRATCH"))
    action.add_argument("--pack", type=Path, metavar="SCRATCH")
    parser.add_argument("--mode", nargs="+", choices=list(VERSIONS))
    parser.add_argument("--data", type=Path, default=HERE/"distance")
    args = parser.parse_args()
    if args.run:
        run(*args.run, args.mode)
    elif args.pack:
        pack(args.pack, args.data)
    else:
        check(args.data)
