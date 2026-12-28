"""Matched escort experiments on disposable Paper servers. See tests/results/3.77.0."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
from hashlib import sha256
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SCRIPTS = "cross bend arc reverse meal flee sprint tight sweep figure kite snack shield".split()
TRACK_HASH = "5c62eb2108c26b0785f984fdb086adc6ffb35710bfb96bfe12ec13a27c4c8e24"
CONTROL_SUITES = ("causes", "events", "parts", "partners", "backstep", "approach")
COMPONENTS = ("anchor", "steps", "flank")
CONTROLS = ("keep", "rear", "free", "nofilter", "observe", "wide") + COMPONENTS
SWITCH = {"off": " --legacy-intent", "compat": " --legacy-intent --trajectory linear",
          "disabled": " --no-pack-ward"}


def digest(path):
    return sha256(path.read_bytes()).hexdigest()


def script(offset, repeat, sizes="3", routes=SCRIPTS, pre="--pack-motion --fresh-pack"):
    scenes = ",".join(name + n for name in routes for n in sizes)
    prefix = f"--escort {pre}" if pre else "--escort"
    return f"{prefix} --pack-sizes {sizes} --scenes {scenes} --offset {offset} --repeat {repeat}"


def bot(offset, repeat, sizes="3", course="", bout=False):
    probe = "--bout" if bout else "--pack-motion"
    args = f"--escort --human {probe} --pack-sizes {sizes} --offset {offset} --repeat {repeat}"
    return args + (" --course " + course if course else "")


def plan():
    """Keep batches distinct. The wide approach deliberately repeats the primary starts."""
    both = ("old", "new")
    for offset in (3000, 3060, 3120):
        yield "causes", str(offset), script(offset, 60, pre="--pack-audit"), (
            "old", "v75", "compat", "off", "keep", "rear", "free", "nofilter")
    for offset in (3400, 3460):
        flags = script(offset, 60, pre="--pack-motion") + " --fresh-pack --pack-events"
        yield "events", f"events{offset}", flags, ("observe",)
    for i in range(2):
        arms = ("old", *COMPONENTS, "new")
        yield "parts", f"part{i}", script(7100 + 60*i, 60), arms
        yield "partners", f"partner{i}", bot(7300 + 100*i, 100), arms
    for i in range(5):
        yield "approach", f"wide{i}", script(4000 + 60*i, 60), ("wide",)
    for i in range(6):
        yield "approach", f"wideBot{i}", bot(4500 + 100*i, 100), ("wide",)
    # Re-run the exact case sequence published for 3.76, including the solo trials
    # and the old inter-round delay. A separate arm freshly measures version drift.
    for offset in (1300, 1360):
        for name, routes in (("turn", SCRIPTS[7:]), ("base", SCRIPTS[:7])):
            # Explicitly enumerate both sizes so future changes to run.py's defaults
            # cannot silently change the order. No movement observer in these runs.
            flags = script(offset, 60, "13", routes, pre="--curves" if name == "turn" else "")
            yield "original", name + str(offset), flags, ("v75", "old", "new")
    for offset in (1500, 1600, 1700):
        flags = f"--escort --human --pack-sizes 13 --offset {offset} --repeat 100"
        yield "originalBot", "human" + str(offset), flags, ("v75", "old", "new")
    for i in range(5):
        yield "script", f"main{i}", script(4000 + 60*i, 60), both
    for i in range(6):
        yield "bot", f"bot{i}", bot(4500 + 100*i, 100), both
    # On the same four routes and starts as the main sample, let the server
    # resolve the owner's incoming sword attack with the normal hurt timer.
    for i in range(3):
        flags = script(4000 + 100*i, 100, routes=("meal", "sprint", "snack", "shield"),
                       pre="--pack-motion --fresh-pack --server-sword")
        yield "sword", f"sword{i}", flags, ("v75", "old", "new")
    # Use the full primary sample for the same-JAR comparison as well. The
    # original runs are reused, and these cannot become extra primary pairs.
    for i in range(5):
        yield "sameJar", f"offMain{i}", script(4000 + 60*i, 60), ("disabled",)
    for i in range(6):
        yield "sameJar", f"offBot{i}", bot(4500 + 100*i, 100), ("disabled",)
    for i in range(3):
        yield "life", f"life{i}", bot(5200 + 100*i, 100, bout=True), both
    for n in "124":
        yield "script", "sizes"+n, script(5600, 90, n), both
    yield "bot", "counts", bot(5700, 100, "124"), both
    for course in ("gate", "grove"):
        for i in range(2):
            yield course, f"{course}{i}", bot(5800 + 100*i, 100, course=course), both
        yield course, course+"Multi", bot(6000, 50, "124", course), both
    # Replay the same inputs as sizes1/2/4, counts, gateMulti and groveMulti.
    # Keep these extra 3-wolf trials out of the primary estimates.
    yield "matched", "sizes3", script(5600, 90) + " --pack-exposure", both
    yield "matched", "counts3", bot(5700, 100) + " --pack-exposure", both
    for course in ("gate", "grove"):
        yield "matched", course+"Three", bot(6000, 50, course=course), both
    # Preserve the rare return event as a separate, repeated-start check.
    yield "trench", "trench", bot(0, 100, course="ridge") + " --ridge-start 7808", both
    yield "returning", "returning", bot(0, 40, course="ridge") + " --ridge-start 7808 --ridge-return", both
    for course in ("ridge", "embers", "silk"):
        yield "terrain", course, bot(7800, 100, course=course), both
    for offset in (7900, 8000):
        yield "terrain", "ridge"+str(offset), bot(offset, 100, course="ridge"), both
    yield "tracks", "tracks", bot(0, 139, "1234") + " --recorded tracks.csv", both
    for style in ("push", "clear", "dart"):
        for reaction in ("quick", "slow"):
            label = style + "-" + reaction
            yield "profiles", label, bot(0, 139) + " --recorded tracks.csv --track-profile " + label, both
    yield "switch", "repeat", script(6200, 60), both + ("disabled",)
    yield "switch", "switch", bot(6300, 100), both + ("disabled",)
    yield "realtime", "realtime", script(6400, 2, pre="--pack-motion") + " --realtime", both
    for key, arg in [("forecasts", "--trajectory current"), ("straight", "--trajectory linear"),
                     ("curves", "--trajectory curve"), ("oldintent", "--legacy-intent"),
                     ("fixed", "--no-prediction")]:
        yield "options", key, script(6550, 14) + " " + arg, ("new",)
    yield "transition", "transition", script(7600, 100, routes="brake crawl restart hold".split()), both
    paths = "sprint meal snack shield tight kite figure sweep".split()
    yield "replay", "replay", script(6700, 3, routes=paths) + " --trace", both
    for key, repeat in {"ward": 20, "defense": 12, "intent": 5, "body": 6, "mobs": 6, "range": 3}.items():
        yield key, key, f"--{key} --repeat {repeat}", both
    # Repeat the same 11 lateral offsets on three fresh JVMs per arm.
    for i in range(3):
        yield "backstep", f"slow{i}", "--ward --scenes step3 --repeat 100", ("old", "new", "flank", "wide")
    yield "spar", "spar", "--spar-check", ("new",)
    yield "support", "health", "--pack-check", ("new",)


def jobs():
    for suite, name, command, versions in plan():
        for arm in versions:
            yield suite, name, arm, command + SWITCH.get(arm, "")


def release(arm, controls):
    if arm in CONTROLS:
        return controls / (arm + ".jar"), "3.77.0" if arm in COMPONENTS or arm == "wide" else "3.76.0"
    version = "3.77.0" if arm in ("new", "disabled") else "3.75.0" if arm == "v75" else "3.76.0"
    folder = "releases/escort" if version == "3.75.0" else "releases"
    return ROOT / folder / f"TrailFang-{version}.jar", version


def checked_log(dest, version, flags):
    log = (dest / "server.log").read_text(encoding="utf8", errors="replace")
    required = ["DUELCHECK version " + version, "DUELCHECK done"]
    if "--escort" in flags:
        prediction = "false" if "--no-prediction" in flags else "true"
        required.append("DUELCHECK ward true prediction " + prediction)
        if version == "3.77.0":
            coop = "false" if "--no-pack-ward" in flags else "true"
            required.append("DUELCHECK cooperation " + coop)
        if version != "3.75.0":
            mode = re.search(r"--trajectory (\w+)", flags)
            curve = mode[1].upper() if mode else "CURVE"
            intent = "false" if "--legacy-intent" in flags else "true"
            required.append(f"DUELCHECK trajectory {curve} intent {intent}")
    if "ERROR]" in log or "DUELCHECK failed" in log or any(token not in log for token in required):
        raise ValueError(f"Check version, flags and errors at {dest}")
    m = re.search(r"DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)", log)
    if "--spar-check" not in flags and (not m or int(m[2])):
        raise ValueError(f"Missing or out-of-range bite audit at {dest}")
    return m.groups() if m else ("", "", "")


def check_returns(dest, flags, rows):
    """Reject unexpected transfers. Keep each observed trench recall, including its origin."""
    if "--course ridge" not in flags:
        if any(int(r.get("ports", 0)) for r in rows):
            raise ValueError("Unexpected teleport in " + str(dest))
        return
    parts = flags.split()
    fixed = parts[parts.index("--ridge-start")+1] if "--ridge-start" in parts else None
    log = (dest / "server.log").read_text(encoding="utf8", errors="replace").splitlines()
    visits, transfers = {}, {}
    last_tick = 480 if "--ridge-return" in parts else 220
    for line in log:
        if "DUELCHECK trench " in line:
            scene, run, start = line.split("DUELCHECK trench ", 1)[1].split(",")
            if (scene, run) in visits:
                raise ValueError("Duplicated trench run")
            visits[scene, run] = start
        if "DUELCHECK return " in line:
            fields = line.split("DUELCHECK return ", 1)[1].split(",")
            scene, run, tick, wolf, before, after, transferring, emergency, origin = fields
            if (transferring != "true" or not origin.startswith("Landing.transfer>Companion.recall")
                    or "Ward." in origin or not 0 <= int(tick) <= last_tick or not 0 <= int(wolf) < int(scene[-1])):
                raise ValueError("Unclassified teleport. Inspect " + str(dest))
            transfers.setdefault((scene, run), []).append("/".join(fields[2:]))
    for row in rows:
        key = row["scene"], row["run"]
        events = transfers.pop(key, [])
        row["startSeed"] = visits.pop(key, None)
        if row["startSeed"] != (fixed or row["run"]) or len(events) != int(row["ports"]):
            raise ValueError("Missing return trace at " + str(dest))
        row["trace"] = "|".join(events)
    if visits or transfers:
        raise ValueError("Unmatched trench observation in " + str(dest))


def normalized(flags):
    """Replace only a local track filename. Keep all following options."""
    if " --recorded " not in flags:
        return flags
    head, tail = flags.split(" --recorded ", 1)
    _, sep, profile = tail.partition(" --track-profile ")
    return head + " --recorded tracks.csv" + sep + profile


def execute(args, job):
    suite, name, arm, flags = job
    dest = args.out / (arm + "-" + name)
    jar, version = release(arm, args.controls)
    signature = digest(jar)
    if arm not in CONTROLS and signature != Path(str(jar)+".sha256").read_text().split()[0].lower():
        raise ValueError("Release checksum failed for " + arm)
    command = flags.split()
    if "tracks.csv" in command:
        if not args.tracks or digest(args.tracks) != TRACK_HASH:
            raise ValueError("--tracks must point to the verified 139 recorded paths")
        command[command.index("tracks.csv")] = str(args.tracks.resolve())
    if (dest / "ok").exists():
        previous = (dest / "args").read_text()
        if " --recorded " in previous:
            previous = normalized(previous)
        if (dest / "ok").read_text().strip() != signature or previous != flags:
            raise ValueError("A different run exists at " + str(dest))
        checked_log(dest, version, flags)
        return
    if dest.exists():
        raise FileExistsError("Choose a clean output directory for " + str(dest))
    subprocess.run([sys.executable, "-B", str(HERE/"run.py"), str(args.paper.resolve()), str(jar.resolve()),
                    str(dest.resolve()), *command], check=True, stdout=subprocess.DEVNULL)
    checked_log(dest, version, flags)
    with (dest/"results.csv").open(encoding="ascii", newline="") as f:
        rows = list(csv.DictReader(f))
    check_returns(dest, flags, rows)
    if not rows or digest(jar) != signature:
        raise ValueError("Check trial integrity at " + str(dest))
    (dest/"args").write_text(flags, encoding="ascii")
    (dest/"ok").write_text(signature, encoding="ascii")
    print(suite, dest.name, len(rows), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--controls", type=Path, help="Directory created by pack_controls.py")
    parser.add_argument("--tracks", type=Path, help="Optional local 3.76 path data")
    parser.add_argument("--only", help="Comma-separated suite or batch names, e.g. main0,bot0,body")
    parser.add_argument("--jobs", type=int, default=1)
    parser.add_argument("--list", action="store_true")
    args = parser.parse_args()
    if args.jobs < 1:
        parser.error("--jobs must be positive")
    selection = set(args.only.split(",")) if args.only else set()
    if selection - {label for job in jobs() for label in job[:2]}:
        parser.error("Unknown suite or batch name")
    selected = []
    for job in jobs():
        suite, batch, arm, flags = job
        if selection and selection.isdisjoint((suite, batch)):
            continue
        if args.list:
            print(suite, batch, arm, flags)
            continue
        if (not args.controls and suite in CONTROL_SUITES) or (not args.tracks and suite in ("tracks", "profiles")):
            if selection:
                parser.error(f"{suite} requires --controls or --tracks")
            print("Skipping optional", suite, batch, arm)
            continue
        selected.append(job)
    if args.list:
        return
    args.out.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        list(pool.map(lambda job: execute(args, job), [j for j in selected if j[0] != "realtime"]))
    for job in selected:
        if job[0] == "realtime":
            execute(args, job)


if __name__ == "__main__":
    main()
