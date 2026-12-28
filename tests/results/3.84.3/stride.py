"""Remove one spear input at a time in disposable build directories. No server damage overrides."""
import argparse
from collections import Counter
from contextlib import ExitStack
from pathlib import Path
import shutil
import subprocess
import sys

import collect
import crossings
import opposite
import travel
import verify as v
from retreat import trial

HERE = Path(__file__).resolve().parent
ROOT = collect.ROOT
RELEASE = ROOT / "releases/TrailFang-3.84.3.jar"
BASELINE = ROOT / "releases/TrailFang-3.83.0.jar"
SOURCE = Path("src/main/java/dev/trailfang")
CLOSE = trial("PIGHUNT,PIGLINE,PIGTIP,RIDERTIP", 16, 4, 73820, 80, 341, 9017, 97, 247,
              flags="--ambient-time 0 --owner-motion")
FIELD = trial("PIGHUNT,PIGLINE,PIGRUN,PIGSPEAR,PIGTIP,RIDERHUNT", 24, 5, 61472, 85, 361, 9315, 205, 251,
              flags="--ambient-time 0 --sensor-seed 1669 --owner-motion --run-ticks 36 --run-speed 0.27")
# Diagnostic follow-up. A wolf died on a second charge in this layout while
# developing the evasion. Keep the geometry but vary both entities and sensors.
RECHARGE = trial("PIGHUNT", 20, 10, 82910, 85, 361, 6120, 202, 1265, 82986,
                 flags="--ambient-time 0 --sensor-seed 3291 --owner-motion")
FORMATION = trial("PIGLURE,PIGWING,PIGREAR,PIGPACK", 16, 6, 96400, 80, 321, 8605, 233, 337,
                  flags="--ambient-time 0 --sensor-seed 1930 --owner-motion")
DESCENT = trial("PIGDROP,PIGDIVE,PIGWOUND,PIGPLUNGE", 12, 7, 95844, 80, 221, 8607, 129, 219,
                flags="--ambient-time 0 --sensor-seed 1951 --owner-motion")
PASSING = trial("PIGSCREEN,PIGMATE,PIGBUSY,RIDERSCREEN,RIDERMATE,RIDERBUSY", 12, 4,
                97224, 85, 321, 8608, 197, 303, flags="--ambient-time 0 --sensor-seed 1959 --owner-motion")
TACTICS = ("slow", "rear", "slowrear", "waitside", "waitrear")
START = "        double length = Math.hypot(x,z);"
PATCHES = {
    "immediate": ("SpearRun", "w.waitTicks() > 5 && speed < .155 || ", ""),
    "noarc": ("PiglinGuard", "if (ahead > .25 && ahead < l.gap + 2",
              "if (false && ahead > .25 && ahead < l.gap + 2"),
    "attacker": ("SpearSpace", "return motion(c.wolf).dot(dir);", "return 0;"),
    "noinner": ("SpearSpace", "new Window(room(near, middle, half, padded, padding),", "new Window(-1,"),
    "norun": ("PiglinGuard", START, "        if (action == Defense.RUN_WITH) return false;\n"+START),
    "selfonly": ("PiglinGuard", START,
                 "        if (action == Defense.RUN_WITH && mob.getTarget() != c.wolf) return false;\n"+START),
    "nopress": ("PiglinGuard", "boolean press = closing", "boolean press = false && closing"),
    "noturn": ("TrackGoal", "&& this.pet.piglin.turn(", "&& false && this.pet.piglin.turn("),
    "nolure": ("Motion", "&& this.pet.piglin.lure(", "&& false && this.pet.piglin.lure("),
    "nododge": ("Motion", "&& SpearFall.dodge(", "&& false && SpearFall.dodge("),
    "allowjump": ("PiglinGuard", "return (dodging(pet.app.time)", "return false && (dodging(pet.app.time)"),
}
ORDER = ("full", "attacker", "noinner", "repeat")
OLD = ("prior", "again")
RAW = ("trials", "actors", "starts", "hits", "ports", "weapons", "strikes", "contacts")


def order(flags):
    if flags == RECHARGE:
        return ("full", "repeat") + OLD
    if flags == FORMATION:
        return ("full", "noturn", "nolure", "repeat", *TACTICS) + OLD
    if flags == PASSING:
        return ("full", "selfonly", "norun", "repeat") + OLD
    if flags == DESCENT:
        return ("full", "nododge", "allowjump", "repeat") + OLD
    return ORDER + ("norun", "nopress") + OLD if flags == FIELD else ORDER


def build(scratch, mode):
    if mode in OLD:
        return BASELINE
    if mode in ("full", "repeat"):
        return RELEASE
    root = scratch / "builds" / mode
    name = "PiglinGuard" if mode in TACTICS else PATCHES[mode][0]
    relative = SOURCE / (name + ".java")
    file = root / relative
    source = (ROOT / relative).read_text(encoding="utf8")
    expected = opposite.variant(source, mode) if mode in TACTICS else opposite.replace(source, *PATCHES[mode][1:])
    if not root.exists():
        shutil.copytree(ROOT / "src/main", root / "src/main")
        shutil.copytree(ROOT / "deps", root / "deps")
        (root / "scripts").mkdir()
        shutil.copyfile(ROOT / "scripts/build.py", root / "scripts/build.py")
        file.write_bytes(expected.encode("utf8"))
    assert file.read_text(encoding="utf8") == expected
    subprocess.run([sys.executable, "-B", "scripts/build.py"], cwd=root, check=True)
    return root / "releases" / RELEASE.name


def run(server, scratch, modes, flags):
    scratch = scratch.resolve()
    for mode in modes or order(flags):
        if mode not in order(flags):
            raise ValueError(f"{mode} is not part of this series")
        jar = build(scratch, mode)
        dest = scratch / mode
        print(mode, v.digest(jar), flush=True)
        if dest.exists():
            raise FileExistsError(dest)
        subprocess.run([sys.executable, "-B", ROOT / "tests/paper/field/run.py",
                        server.resolve(), jar, dest, *flags], check=True, stdout=subprocess.DEVNULL)


def pack(scratch, out, flags):
    out.mkdir(parents=True)
    with ExitStack() as stack:
        sink = collect.Archive(out, stack)
        meta = []
        for mode in order(flags):
            path = scratch / mode
            sha = (path / "jar.sha256").read_text(encoding="ascii").strip()
            if mode in PATCHES or mode in TACTICS:
                assert sha == v.digest(scratch / "builds" / mode / "releases" / RELEASE.name)
            paper, java, *_ = collect.validate(path, "3.83.0" if mode in OLD else "3.84.3", False)
            meta.append(dict(job=mode, sha256=sha, paper=paper, java=java, args=" ".join(flags)))
            if flags == PASSING:
                meta[-1]["frameSha"] = v.digest(path / "frames.csv.gz")
            for table in RAW:
                sink.raw(path, table)
            if flags in (FORMATION, DESCENT):
                sink.raw(path, "aspects")
            collect.jumps(path, sink)
            sink.actions(path, flags == PASSING)
    v.save_or_check(out / "servers.csv", meta, True)
    if flags == PASSING:
        crossings.pack(scratch, out)
    check(out, flags, True)


def check(folder, flags, write=False):
    if flags == PASSING and not write:
        crossings.check(folder)
    jobs = list(v.read(folder / "servers.csv"))
    assert [m["job"] for m in jobs] == list(order(flags))
    unique = sum(m in PATCHES or m in TACTICS for m in order(flags)) + 1 + int("prior" in order(flags))
    assert len({m["sha256"] for m in jobs}) == unique
    tables = {n:v.Stream(folder, n) for n in (*RAW, "actions", "aspects", "jumps")}
    summary, modes, support = [], {}, []
    for meta in jobs:
        mode = meta["job"]
        assert meta["paper"] == "26.4-64-main@fa1a15d" and meta["java"] == "25"
        assert meta["args"].split() == flags
        assert (meta["sha256"] == v.digest(RELEASE)) == (mode in ("full", "repeat"))
        assert (meta["sha256"] == v.digest(BASELINE)) == (mode in OLD)
        data = {n:s.take(mode) for n,s in tables.items()}
        keys = sorted(data["trials"])
        assert len(keys) == v.count(flags)
        assert all(set(table) <= set(keys) for table in data.values())
        stats = {}
        for key in keys:
            measures = v.measure(mode+("-83" if mode in OLD else "-84"), key, data, 18)
            weapon = v.weapon_trial(mode, key, data)
            r = measures["stats"]
            r.update(v.spear_checks.position(mode, key, data))
            r["raised"] = weapon["raised"]
            r["pierced"] = weapon["ownerWhileWolfTarget"]
            r["highSpeed"] = weapon["highSpeed"]
            r["speedSum"] = weapon["relativeSum"]
            r["raw"] = weapon["wolfRaw"]
            for field in ("otherWolfHits", "otherWolfDamage", "otherWolfDeaths", "otherOwnerHits",
                          "intoSpear", "sameDirection", *v.CHAINS):
                r[field] = weapon[field]
            if "--sensor-seed" in flags and key[0].startswith("PIG"):
                assert any("=" in e["sensors"] for e in data["actors"][key])
            for action in ("SPEAR", "INSIDE", "PULL", "PRESS", "FLANK", "RUN_WITH", "DROP"):
                r[action] = action in measures["moves"]
            if mode == "noinner":
                assert not r["INSIDE"]
            if mode == "selfonly":
                assert not r["trialsNonTarget"]
            if mode in ("norun", "nopress", "nododge"):
                assert not r[{"norun":"RUN_WITH", "nopress":"PRESS", "nododge":"DROP"}[mode]]
            if mode in OLD:
                assert not measures["moves"]
            stats[key] = r
        modes[mode] = stats
        if mode == "full":
            base, reference = stats, data
        assert set(base) == set(stats)
        for key in keys:
            for table in ("actors", "starts"):
                assert data[table][key] and v.values(data[table][key]) == v.values(reference[table][key])
        for scene in ["ALL", *flags[0].split(",")]:
            selected = [k for k in keys if scene == "ALL" or k[0] == scene]
            result = Counter()
            for k in selected:
                result.update(stats[k])
            columns = ("raised ownerHits pierced ownerDamage ownerDeaths wolfHits wolfDamage wolfDeaths kills cleared bites "
                       "SPEAR INSIDE PULL PRESS FLANK RUN_WITH DROP intoSpear sameDirection "
                       "highSpeed speedSum raw otherWolfHits otherWolfDamage otherWolfDeaths otherOwnerHits")
            summary.append(dict(job=mode, scene=scene, n=len(selected),
                                **{f:round(result[f], 3) for f in columns.split() + v.CHAINS + v.spear_checks.COLUMNS},
                                increased=sum(stats[k]["ownerHits"] > base[k]["ownerHits"] for k in selected),
                                decreased=sum(stats[k]["ownerHits"] < base[k]["ownerHits"] for k in selected),
                                newDeaths=sum(stats[k]["wolfDeaths"] > base[k]["wolfDeaths"] for k in selected),
                                saved=sum(stats[k]["wolfDeaths"] < base[k]["wolfDeaths"] for k in selected),
                                eventMatch=sum(v.values(data["hits"][k]) == v.values(reference["hits"][k])
                                               for k in selected)))
            if flags == FORMATION:
                support.append(opposite.timing(mode, scene, selected, data, stats))
    assert all(s.head is None for s in tables.values())
    v.save_or_check(folder / "summary.csv", summary, write)
    if flags == PASSING:
        results = travel.check(folder, v.read, order(flags))
        v.save_or_check(folder / "travel_summary.csv", results, write)
    if support:
        v.save_or_check(folder / "support.csv", support, write)
    if "prior" in order(flags):
        # Compare two runs per version at the same sensor phases. Treat the two
        # outcomes as a range. Strict increases must exceed BOTH reference runs.
        repeated = []
        for key in sorted(base):
            row = dict(scene=key[0], run=key[1])
            for column in ("ownerHits", "ownerDamage", "ownerDeaths", "wolfHits", "wolfDamage", "wolfDeaths", "kills"):
                old = [modes[m][key][column] for m in OLD]
                new = [modes[m][key][column] for m in ("full","repeat")]
                row.update({column+suffix:round(n, 4) for suffix,n in
                            zip(("83a","83b","84a","84b"), old+new)})
                row[column+"Direction"] = int(min(new)>max(old))-int(max(new)<min(old))
            repeated.append(row)
        v.save_or_check(folder / "repeats.csv", repeated, write)
    digest = "".join(f"{v.digest(file)}  {file.name}\n" for file in sorted(folder.glob("*.csv*")))
    checksum = folder / "SHA256SUMS"
    if write:
        with checksum.open("x", encoding="ascii", newline="") as f:
            f.write(digest)
    assert checksum.read_text(encoding="ascii") == digest
    for row in summary:
        if row["scene"] == "ALL":
            print(*row.values())


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", nargs=2, type=Path, metavar=("PAPER", "SCRATCH"))
    p.add_argument("--mode", nargs="+", choices=("full", "repeat", *PATCHES, *TACTICS, *OLD))
    p.add_argument("--pack", type=Path, metavar="SCRATCH")
    series = p.add_mutually_exclusive_group()
    series.add_argument("--field", action="store_true", help="Use the independent 720-pair sensor phase trial")
    series.add_argument("--recharge", action="store_true", help="Repeat one hazardous layout with 200 sets of actors")
    series.add_argument("--formation", action="store_true", help="Three wolves with varied initial flanks and roles")
    series.add_argument("--descent", action="store_true", help="Natural falls and controlled overhead charges")
    series.add_argument("--passing", action="store_true", help="Cross a charge aimed at a bystander, owner or ally")
    p.add_argument("--output", type=Path)
    opts = p.parse_args()
    name, flags = next(((key, flags) for key, flags in (
        ("passing", PASSING), ("descent", DESCENT), ("formation", FORMATION), ("recharge", RECHARGE), ("field", FIELD))
        if getattr(opts, key)), ("stride", CLOSE))
    out = opts.output or HERE / ("stride_field" if opts.field else name)
    if opts.run:
        run(*opts.run, opts.mode, flags)
    elif opts.pack:
        pack(opts.pack, out, flags)
    else:
        check(out, flags)
