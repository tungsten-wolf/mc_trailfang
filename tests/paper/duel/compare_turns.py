"""Fixed-seed comparisons using isolated Paper instances. No server data leaves the test tree."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
import hashlib
from pathlib import Path
import subprocess
import sys

from compare_pack import check_returns, checked_log, normalized

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
VERSIONS = {"old": "3.77.0", "v75": "3.75.0"}
SWITCH = {"noshield": " --no-release", "norush": " --no-ward-rush", "off": " --no-release --no-ward-rush",
          "cut": " --until-turn"}
TRACK_HASH = "5c62eb2108c26b0785f984fdb086adc6ffb35710bfb96bfe12ec13a27c4c8e24"
BOTH = ("old", "new")
THREE = ("v75", *BOTH)
PARTS = ("noshield", "norush")
SCRIPTS = "cross bend arc reverse meal flee sprint tight sweep figure kite snack shield".split()


def escort(routes, offset, repeat, sizes="3", human=False, dart=False, sword=True,
           exposure=True, extra=""):
    scenes = ",".join(name + n for name in routes.split() for n in sizes)
    args = f"--escort --pack-sizes {sizes} --windows"
    if human:
        args += " --human"
        if dart:
            args += " --opponent dart"
    else:
        args += " --fresh-pack"
        if sword:
            args += " --server-sword"
    if scenes:
        args += " --scenes " + scenes
    args += f" --offset {offset} --repeat {repeat}"
    if exposure:
        args += " --pack-exposure"
    if extra:
        args += " " + extra
    return args


def plan():
    # A rerun of the earlier four sword routes and the natural mix of TrailSpar styles.
    for i in range(3):
        yield "exact", f"exact{i}", escort("meal sprint snack shield", 4000+100*i, 100, exposure=False), THREE
    for i in range(6):
        yield "mix", f"mix{i}", escort("", 4500+100*i, 100, human=True), BOTH
    # Reserve new start ranges. Subsets for switches are not additional independent matches.
    for i in range(5):
        arms = THREE + (PARTS if i < 2 else ())
        yield "shield", f"shield{i}", escort("shield", 15000+300*i, 300), arms
    for i in range(2):
        yield "release", f"release{i}", escort("release", 16500+300*i, 300), THREE + PARTS
        yield "block", f"block{i}", escort("block", 18300+300*i, 300, human=True), THREE + PARTS
    for i in range(3):
        yield "feint", f"feint{i}", escort("feint", 17300+300*i, 300), BOTH + (("norush",) if i == 0 else ())
        yield "dart", f"dart{i}", escort("", 19000+200*i, 200, human=True, dart=True), BOTH + (("norush",) if i == 0 else ())
    # Confirm behavior with three other pack sizes and with a different mixture of threats.
    yield "size", "size", escort("shield feint release", 20000, 90, "124"), BOTH
    yield "dogs", "dogs", escort("", 20100, 90, "124", human=True, dart=True), BOTH
    for i in range(3):
        yield "general", f"general{i}", escort(" ".join(SCRIPTS), 20300+80*i, 80), BOTH
    yield "switch", "switch", escort("shield release feint", 21000, 90), (*BOTH, "off")
    yield "restore", "restore", escort("orbit switchback recover block", 21100, 70, human=True, dart=True), (*BOTH, "off")
    # Same starts as release0+1. Delay the first attack until after the block.
    yield "bait", "bait", escort("bait", 16500, 300), THREE + PARTS
    yield "bait", "bait1", escort("bait", 16800, 300), THREE + PARTS
    # Additional comparison using the same starts as shield0, with resistance reversed.
    yield "mirror", "mirror", escort("shield", 15000, 300, extra="--swap-resistance"), THREE
    for course in ("gate", "grove", "ridge", "silk", "embers"):
        yield "terrain", course, escort("", 21500, 100, human=True, extra="--course " + course), BOTH
    yield "tracks", "tracks", escort("", 0, 139, human=True, extra="--recorded tracks.csv --track-profile dart-quick"), BOTH
    yield "tracks", "slow", escort("", 0, 139, human=True, extra="--recorded tracks.csv --track-profile dart-slow"), BOTH
    for i in range(2):
        yield "bout", f"bout{i}", ("--escort --human --bout --pack-sizes 3 --opponent dart "
                                    f"--offset {22200+i*100} --repeat 100"), BOTH
    yield "replay", "replay", escort("shield release feint", 23000, 8, extra="--trace"), THREE
    yield "watch", "watch", escort("orbit recover block", 23100, 8, human=True, dart=True, extra="--trace"), BOTH
    for key, repeat in {"ward": 24, "defense": 18, "body": 6, "range": 4, "mobs": 6, "intent": 5}.items():
        yield key, key, f"--{key} --repeat {repeat}", BOTH
    for i in range(3):
        yield "backstep", f"backstep{i}", "--ward --scenes step3 --repeat 100", BOTH
    yield "movement", "movement", escort("brake crawl restart hold", 22400, 110), BOTH
    yield "support", "support", "--pack-check", ("new",)
    yield "spar", "spar", "--spar-check", ("new",)
    # Reserved confirmation, to be run after choosing the shipped build.
    yield "confirm", "confirm", escort("shield release bait feint", 27000, 200), THREE
    yield "confirmBot", "confirmBot", escort("orbit switchback recover block", 27500, 130,
                                              human=True, dart=True), THREE
    yield "passage", "passage", escort("", 28000, 300, human=True, extra="--course gate"), BOTH
    # Matched starts for every size, including a solitary wolf and the main trio.
    for route in ("shield", "release", "feint"):
        yield "counts", "counts-"+route, escort(route, 28500, 160, "1234"), THREE if route != "feint" else BOTH
    # Do earlier movement choices explain the results alone? Switch both reactions
    # off when the shield drops or the first retreat begins. Match all three groups.
    yield "split", "split", escort("shield release bait feint", 29000, 300), ("off", "cut", "new")
    yield "clock", "clock", escort("shield release feint", 23300, 4, extra="--realtime"), BOTH


def jobs():
    for suite, label, flags, arms in plan():
        for arm in arms:
            yield suite, arm + "-" + label, arm, flags + SWITCH.get(arm, "")


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def release(arm):
    version = VERSIONS.get(arm, "3.78.0")
    folder = "releases/escort" if version == "3.75.0" else "releases"
    return ROOT / folder / f"TrailFang-{version}.jar"


def verify(dest, arm, flags):
    version = VERSIONS.get(arm, "3.78.0")
    audit = checked_log(dest, version, flags)
    if version == "3.78.0" and "--escort" in flags:
        log = (dest/"server.log").read_text(encoding="utf8", errors="replace")
        wanted = f"DUELCHECK release {'--no-release' not in flags} rush {'--no-ward-rush' not in flags}".lower()
        if wanted not in log.lower() or "DUELCHECK cooperation true" not in log:
            raise ValueError(f"Unexpected switch values in {dest}")
    with (dest/"results.csv").open(encoding="ascii", newline="") as f:
        rows = list(csv.DictReader(f))
    if not rows:
        raise ValueError(f"No results in {dest}")
    if "--swap-resistance" in flags:
        log = (dest/"server.log").read_text(encoding="utf8", errors="replace")
        measured = [s.partition("DUELCHECK resistance ")[2].strip()
                    for s in log.splitlines() if "DUELCHECK resistance " in s]
        expected = [f"{r['scene']},{r['run']},{0 if int(r['run']) % 4 < 2 else 40}" for r in rows]
        if measured != expected:
            raise ValueError(f"Unmatched resistance in {dest}")
    if "--until-turn" in flags:
        observed = [s.partition("DUELCHECK cut ")[2].strip() for s in log.splitlines() if "DUELCHECK cut " in s]
        expected = []
        for r in rows:
            start = int(r["run"])
            stop = {"shield3": 67+start%16, "release3": 13+start%17,
                    "bait3": 13+start%17, "feint3": 24+start%9}[r["scene"]]
            expected.extend((f"{r['scene']},{start},0,on", f"{r['scene']},{start},{stop},off"))
        if observed != expected:
            raise ValueError(f"Unexpected settings or switching time in {dest}")
    check_returns(dest, flags, rows)
    if "--escort" in flags and len({(r["scene"], r["run"]) for r in rows}) != len(rows):
        raise ValueError(f"Duplicate start in {dest}")
    return rows, audit


def run(args, job):
    suite, name, arm, flags = job
    dest = args.out / name
    jar = release(arm)
    signature = digest(jar)
    if signature != Path(str(jar) + ".sha256").read_text(encoding="ascii").split()[0]:
        raise ValueError(f"Unexpected archive for {arm}")
    if (dest/"ok").exists():
        if (dest/"ok").read_text().strip() != signature or normalized((dest/"args").read_text()) != flags:
            raise ValueError(f"A different run exists at {dest}")
        verify(dest, arm, flags)
        return
    if dest.exists():
        raise FileExistsError(f"Incomplete or unrelated folder at {dest}")
    command = flags.split()
    if "tracks.csv" in command:
        if not args.tracks or digest(args.tracks) != TRACK_HASH:
            raise ValueError("--tracks must be the original 139 movement paths")
        command[command.index("tracks.csv")] = str(args.tracks.resolve())
    subprocess.run([sys.executable, "-B", str(HERE/"run.py"), str(args.paper.resolve()), str(jar.resolve()),
                    str(dest.resolve()), *command], check=True, stdout=subprocess.DEVNULL)
    rows, _ = verify(dest, arm, flags)
    if digest(jar) != signature:
        raise ValueError(f"Archive changed during {name}")
    (dest/"args").write_text(flags, encoding="ascii")
    (dest/"ok").write_text(signature, encoding="ascii")
    print(suite, name, len(rows), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--tracks", type=Path, help="Optional existing movement paths, not distributed")
    parser.add_argument("--only", help="Comma-separated experiment or batch names")
    parser.add_argument("--arms", help="Comma-separated versions or switch groups")
    parser.add_argument("--jobs", type=int, default=1)
    parser.add_argument("--list", action="store_true")
    args = parser.parse_args()
    wanted = set(args.only.split(",")) if args.only else set()
    arms = set(args.arms.split(",")) if args.arms else set()
    if args.jobs < 1 or wanted - {name for job in jobs() for name in job[:2]} or arms - {j[2] for j in jobs()}:
        parser.error("Check --jobs, --arms and --only")
    todo = []
    for job in jobs():
        suite, batch, arm, flags = job
        if (wanted and wanted.isdisjoint((suite, batch))) or (arms and arm not in arms):
            continue
        if args.list:
            print(suite, batch, arm, flags)
        elif suite == "tracks" and not args.tracks:
            if wanted:
                parser.error("The optional movement replay requires --tracks")
            print("Skipping local movement data", batch)
        else:
            todo.append(job)
    if args.list:
        return
    if not todo:
        parser.error("No matching jobs")
    args.out.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        list(pool.map(lambda job: run(args, job), [j for j in todo if j[0] != "clock"]))
    for job in todo:
        if job[0] == "clock":
            run(args, job)


if __name__ == "__main__":
    main()
