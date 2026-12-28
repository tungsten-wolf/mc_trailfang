"""Control the approach and equipment of a targetless zombie, not the wolf."""
import argparse
from collections import defaultdict
from contextlib import ExitStack
import math
from pathlib import Path
import subprocess
import sys

import collect
import verify as v
from retreat import trial, release

HERE = Path(__file__).resolve().parent
SCENES = "TESTMAIN,TESTOFF,TESTDROP,TESTAWAY,TESTCROSS,TESTSLOW,TESTBLADE,TESTSTILL".split(",")
FLAGS = trial(",".join(SCENES), 12, 2, 98000, 64, 12, 8919, 121, 181, flags="--ambient-time 0")
TABLES = ("trials", "actors", "weapons", "frames", "hits", "actions")


def jar(version):
    return collect.ROOT / f"releases/TrailFang-{release(version)}.jar"


def run(paper, work):
    for version in (83, 84):
        dest = work / f"zero-{version}"
        if dest.exists():
            raise FileExistsError(dest)
        subprocess.run([sys.executable, "-B", collect.ROOT / "tests/paper/field/run.py",
                        paper, jar(version), dest, *FLAGS], check=True, stdout=subprocess.DEVNULL)


def pack(work, out):
    out.mkdir(parents=True)
    meta = []
    with ExitStack() as stack:
        sink = collect.Archive(out, stack)
        for version in (83, 84):
            src = work / f"zero-{version}"
            paper, java, *_ = collect.validate(src, release(version), False)
            sha = (src / "jar.sha256").read_text(encoding="ascii").strip()
            meta.append(dict(job=src.name, sha256=sha, paper=paper, java=java, args=" ".join(FLAGS)))
            for name in TABLES:
                if name == "actions":
                    sink.actions(src)
                else:
                    sink.raw(src, name)
    v.save_or_check(out / "servers.csv", meta, True)
    check(out, True)


def check(out, write=False):
    servers = list(v.read(out / "servers.csv"))
    assert [m["job"] for m in servers] == ["zero-83", "zero-84"]
    records = {name:defaultdict(list) for name in TABLES}
    for name, table in records.items():
        for row in v.read(out / (name+".csv.gz")):
            table[row["job"], *v.key(row)].append(row)
    assert not records["hits"]
    logs = []
    for meta in servers:
        job = meta["job"]
        assert meta["sha256"] == v.digest(jar(job[-2:]))
        assert meta["args"] == " ".join(FLAGS)
        assert meta["paper"] == "26.4-64-main@fa1a15d" and meta["java"] == "25"
        for scene in SCENES:
            for run in range(98000, 98024):
                key = job, scene, run
                assert len(records["trials"][key]) == 1
                assert v.values(records["actors"][key]) == v.values(records["actors"]["zero-83",scene,run])
                weapon, = records["weapons"][key]
                assert weapon["uses"] == weapon["ownerTarget"] == weapon["wolfTarget"] == "0"
                frames = {(r["actor"], int(r["tick"])):r for r in records["frames"][key]}
                assert len(frames) == 36 and all(f["target"] == "-" for (a, _), f in frames.items() if a=="M1")
                z = frames["M1",4]
                w = frames["W",4]
                old = next(f for f in records["frames"]["zero-83",scene,run]
                           if f["actor"] == "M1" and f["tick"] == "4")
                assert all(z[k] == old[k] for k in ("x","y","z","vx","vz"))
                x, y = float(z["vx"]), float(z["vz"])
                speed = math.hypot(x, y)
                expected = {"TESTSLOW":.04,"TESTSTILL":0}.get(scene,.43)
                assert abs(speed - expected) < .0001
                dx, dz = (float(w[a]) - float(z[a]) for a in ("x", "z"))
                toward = (dx*x + dz*y) / max(.001, math.hypot(dx,dz) * speed)
                assert abs(toward - {"TESTAWAY":-1,"TESTCROSS":0,"TESTSTILL":0}.get(scene,1)) < .0003
                # Compare the actual wolf displacement after the stimulus with the
                # initial direction of motion. A steering command can take time to turn.
                fx, fz = (float(frames["W",12][a])-float(w[a]) for a in ("x","z"))
                length = math.hypot(fx, fz)
                along = (fx*x + fz*y) / max(speed,.001)
                turns = [r for r in records["actions"][key] if r["defenseMove"] == "RUN_WITH"]
                assert bool(turns) == (job=="zero-84" and scene in ("TESTMAIN","TESTOFF")), key
                assert all(r["chargeAim"]=="NONE" and r["chargeType"]=="FOOT"
                           and float(r["chargeAlignment"]) >= .7 and 4 <= int(r["at"]) <= 12 for r in turns)
                logs.append(dict(job=job, scene=scene, run=run, inputs=len(turns),
                                 idle=sum(r["chargeFocus"]=="NONE" for r in turns),
                                 first=min((int(r["at"]) for r in turns), default=""),
                                 movement=round(length,4), along=round(along,4),
                                 cosine=round(along/length,4) if length > .01 and speed else ""))
    v.save_or_check(out / "checks.csv", logs, write)
    summary = []
    for meta in servers:
        for scene in SCENES:
            rows = [r for r in logs if r["job"] == meta["job"] and r["scene"] == scene]
            summary.append(dict(job=meta["job"], scene=scene, n=len(rows),
                                reacted=sum(bool(r["inputs"]) for r in rows),
                                noFocus=sum(bool(r["idle"]) for r in rows),
                                withCharge=sum(r["along"] > .01 for r in rows),
                                aligned=sum((r["cosine"] or 0) >= .7 for r in rows),
                                meanAlong=round(sum(r["along"] for r in rows)/len(rows),4)))
    v.save_or_check(out / "summary.csv", summary, write)
    digest = "".join(f"{v.digest(file)}  {file.name}\n" for file in sorted(out.glob("*.csv*")))
    checksum = out / "SHA256SUMS"
    if write:
        with checksum.open("x", encoding="ascii", newline="") as f:
            f.write(digest)
    assert checksum.read_text(encoding="ascii") == digest
    print((out/"summary.csv").read_text(encoding="utf8"))


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", nargs=2, type=Path, metavar=("PAPER", "SCRATCH"))
    p.add_argument("--pack", type=Path, metavar="SCRATCH")
    p.add_argument("--output", type=Path, default=HERE / "neutral")
    opts = p.parse_args()
    if opts.run:
        run(*opts.run)
    elif opts.pack:
        pack(opts.pack, opts.output)
    else:
        check(opts.output)
