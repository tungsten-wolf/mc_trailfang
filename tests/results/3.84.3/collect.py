"""Archive only measurements from the disposable arenas, never worlds or console logs."""
import argparse
from collections import defaultdict
from contextlib import ExitStack
import csv
import gzip
import hashlib
import math
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tests/paper/field"))
from retreat import release, CASES, MOBS, REGRESSION, SPEARS, jobs
import travel


def digest(file):
    with file.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def validate(path, version, duel):
    text = (path / "server.log").read_bytes().decode("utf8", errors="replace")
    for item in ("Enabling TrailFang v" + version, "Stopping server", "DUELCHECK done" if duel else "PROBE done"):
        if item not in text:
            raise ValueError(f"{path.name} missing {item}")
    if any(x in text for x in ("ERROR]", "PROBE FAIL", "DUELCHECK FAIL")):
        raise ValueError(f"Inspect {path.name}")
    paper = re.search(r"running Paper version (\S+)", text).group(1)
    java = re.search(r"Running Java (\d+)", text).group(1)
    body = re.search(r"DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)", text)
    return [paper, java, *(body.groups() if body else ("", "", ""))]


def previous_gap(path, scene, run, actor, at):
    """Recover the last pre-teleport sample, only for an ambiguous wide turn."""
    prefix = b",".join((scene, run, str(at - 1).encode(), b""))
    positions = {}
    with gzip.open(path / "frames.csv.gz", "rb") as stream:
        for line in stream:
            if line.startswith(prefix):
                fields = line.split(b",")
                positions[fields[3]] = (float(fields[5]), float(fields[7]))
                if actor in positions and b"P" in positions:
                    return f"{math.dist(positions[actor], positions[b'P']):.4f}".encode()
    raise ValueError((path.name, scene, run, actor, at, "missing preceding frame"))


class Archive:
    def __init__(self, out, stack):
        self.out = out
        self.stack = stack
        self.files = {}
        self.examples = defaultdict(dict)

    def sink(self, name, header, compress=True):
        if name not in self.files:
            path = self.out / (name + (".csv.gz" if compress else ".csv"))
            dst = self.stack.enter_context(path.open("wb"))
            if compress:
                dst = self.stack.enter_context(gzip.GzipFile(filename="", mode="wb", fileobj=dst,
                                                             mtime=0, compresslevel=6))
            self.files[name] = header, dst
            dst.write(b"job," + header + b"\n")
        prev, dst = self.files[name]
        if prev != header:
            raise ValueError(f"{name} changed columns")
        return dst

    def raw(self, path, name, output=None):
        src = path / (name + ".csv.gz")
        if not src.exists():
            src = src.with_suffix("")
        with (gzip.open if src.suffix == ".gz" else open)(src, "rb") as f:
            header = f.readline().strip()
            # Sensor phase logging is optional. Preserve an empty field when
            # the server ran without --sensor-seed, never infer a phase.
            legacy = name == "actors" and header == b"scene,run,actor,id,pluginTick,worldTick"
            dest = self.sink(output or name, header + (b",sensors" if legacy else b""), output is None)
            n = 0
            prefix = path.name.encode("ascii") + b","
            for line in f:
                dest.write(prefix + line.rstrip() + (b",\n" if legacy else b"\n"))
                n += 1
        return n

    def actions(self, path, track=False, only=None):
        # A measurement can repeat the last decision for four more ticks.
        seen = set()
        runs = []
        prefix = path.name.encode("ascii") + b","
        with gzip.open(path / "decisions.csv.gz", "rb") as stream:
            header = stream.readline().strip()
            assert header.endswith(b",defenseMove,defenseAge")
            legacy = b",chargeAim," not in header
            if legacy:
                header = header.replace(b",defenseMove,", b",chargeAim,chargeFocus,chargeType,chargeAlignment,defenseMove,")
            gap = header.split(b",").index(b"ownerGap")
            dest = self.sink("actions", header + b",at,beforePortGap")
            for line in stream:
                if line.endswith(b",,\n"):
                    continue
                fields = line.rstrip().split(b",")
                if only is not None and (fields[0], fields[1]) not in only:
                    continue
                if not fields[-2]:
                    continue
                at = int(fields[2]) - int(fields[-1])
                stamp = (fields[0], fields[1], fields[3], at, fields[-2])
                if stamp not in seen:
                    seen.add(stamp)
                    if legacy:
                        fields[-2:-2] = [b""] * 4
                    before = b""
                    if (fields[-2] == b"RUN_WITH" and fields[-3] and float(fields[-3]) < .7
                            and float(fields[gap]) < 14):
                        before = previous_gap(path, fields[0], fields[1], fields[3], at)
                    dest.write(prefix + b",".join(fields) + b"," + str(at).encode() + b"," + before + b"\n")
                    move = fields[-2].decode("ascii")
                    if move in ("PASS_OWNER", "RESCUE", "INSIDE", "EXIT", "SIDE",
                                "RESTART", "RETURNING", "SPEAR", "PULL", "DROP", "RUN_WITH", "PRESS", "FLANK"):
                        key = (fields[0].decode(), fields[1].decode())
                        self.examples[path.name].setdefault(move, key)
                        if move == "RUN_WITH" and fields[-6]:
                            if track:
                                runs.append((*key, fields[3].decode(), at, fields[-4].decode(),
                                             fields[-6].decode(), fields[-5].decode()))
                            # Show who drew the charge and what the wolf was
                            # fighting, including runs without an attack target.
                            self.examples[path.name].setdefault((move, fields[-6], fields[-5]), key)
                            if key[0].endswith(("SCREEN", "MATE", "BUSY")):
                                self.examples[path.name].setdefault((move, key[0], fields[-6]), key)
        if runs:
            travel.capture(path, self, runs)
        return len(seen)


# Save full paired trajectories for regressions, fatalities that were avoided and
# examples of each decision. Other changes get windows around hits and divergence.
LANDMARKS = {"replay": {3314}, "replay20": {3314}, "long": {3314}, "other": {3031, 3168},
             "noentry": {89600}, "sync_noentry": {89600}, "low": {12082}, "sync_low": {12082},
             "spears": {15383}, "spear20": {37813, 37816}, "line": {18018, 18030, 18052},
             "flanks": {92000, 92012}, "drops": {92474}, "plunge": {92654, 92730},
             "edge": {92958}, "passing": {93662, 93666, 93687},
             "repeat905": {99303, 99311, 99615}, "spawnmix": {90539}, "angles": {51077, 51090},
             "charge": {68800, 68814}, "closing": {68800, 68814}, "away": {68800, 68814}}


def inspect(paths, case, archive):
    def key(r):
        return r["scene"], r["run"]

    def status(path):
        with (path / "trials.csv").open(encoding="utf8") as f:
            events = {key(r): (int(r["ownerHits"]), float(r["ownerDamage"]), int(r["self"]), int(r["lost"]))
                      for r in csv.DictReader(f)}
        dead = defaultdict(set)
        with gzip.open(path / "hits.csv.gz", "rt", encoding="utf8") as f:
            for r in csv.DictReader(f):
                if r["to"].startswith("W") and float(r["damage"]) >= float(r["hp"]):
                    dead[key(r)].add(r["to"])
        return {k: (*v, frozenset(dead[k])) for k, v in events.items()}

    statuses = [status(path) for path in paths]
    if not all(s.keys() == statuses[0].keys() for s in statuses):
        raise ValueError(case)
    special = {"spears":"RIDERPACK", "spear20":"PIGHUNT", "line":"PIGLINE",
               "low":"HUSKSTEP", "sync_low":"HUSKSTEP", "spawnmix":"AXECHASE"}
    full = {k for k in statuses[0] if
            (int(k[1]) in LANDMARKS.get(case, set()) and special.get(case, k[0]) == k[0]) or
            (k == ("HUSKSPRINT", "2016") and case in ("paired", "sync_paired", "sprint", "sync_sprint", "voice", "warm"))}
    full.update(archive.examples[paths[1].name].values())
    # Preserve the same incident whether or not the new version avoids it.
    for job, scene, number in (
            ("spears","RIDERRUN",15322), ("spears2","PIGSPEAR",25577), ("tip","PIGTIP",59711),
            ("closing","PIGRUN",68858), ("natural","AXECHASE",3045)):
        if case == job:
            key_at_start = (scene, str(number))
            assert key_at_start in statuses[0]
            full.add(key_at_start)
    for k, old in statuses[0].items():
        new = statuses[1][k]
        if new[0] > old[0] or new[1] > old[1]+.001 or new[2:] != old[2:]:
            full.add(k)
    selected = full | {k for k in statuses[0] if any(v[k] != statuses[0][k] for v in statuses[1:])}
    if not selected:
        return
    windows = defaultdict(set)
    for path in paths:
        with gzip.open(path / "hits.csv.gz", "rt", encoding="utf8") as f:
            for r in csv.DictReader(f):
                if key(r) in selected and (r["to"] == "P" or r["to"].startswith("W") and
                                           float(r["hp"]) <= float(r["damage"])):
                    tick = int(r["serverTick"])
                    windows[key(r)].update(range(tick-2, tick+3))
    wanted = {tuple(v.encode() for v in k): k for k in selected}
    def frames(path):
        bucket = defaultdict(dict)
        with gzip.open(path / "frames.csv.gz", "rb") as stream:
            header = stream.readline().strip()
            for line in stream:
                scene, run, rest = line.split(b",", 2)
                if (scene, run) not in wanted:
                    continue
                tick, actor, _ = rest.split(b",", 2)
                k = wanted[scene, run]
                bucket[k][int(tick), actor] = line
        return header, bucket

    pairs = [frames(p) for p in paths]
    for k in sorted(selected):
        base = pairs[0][1][k]
        for path, (_, data) in zip(paths[1:], pairs[1:]):
            other = data[k]
            first = min((t for t in base.keys() | other.keys() if base.get(t) != other.get(t)), default=None)
            dest = archive.sink("differences", b"scene,run,firstFrame,actor", False)
            row = [path.name, *k, str(first[0]) if first else "", first[1].decode() if first else ""]
            dest.write((",".join(row) + "\n").encode())
            if first:
                windows[k].update(range(first[0]-2, first[0]+3))
        for path, (hdr, data) in zip(paths, pairs):
            if k in full:
                ticks = {t for (t, actor) in data[k] if actor == b"P"}
                assert ticks == set(range(1, max(ticks)+1)), (path.name, k)
                index = archive.sink("trajectories", b"scene,run,ticks,rows", False)
                info = [path.name, *k, str(len(ticks)), str(len(data[k]))]
                index.write((",".join(info) + "\n").encode("ascii"))
            dest = archive.sink("windows", hdr)
            prefix = path.name.encode("ascii") + b","
            for (t, actor), line in sorted(data[k].items()):
                if k in full or t in windows[k]:
                    dest.write(prefix + line)


def jumps(path, archive):
    """Count dry-ground upward impulses even if the plugin did not start the leap."""
    dest = archive.sink("jumps", b"scene,run,actor,tick,leapAge")
    prev = {}
    with gzip.open(path / "frames.csv.gz", "rb") as stream:
        assert stream.readline().strip().endswith(b"type,x,y,z,vx,vy,vz,hp,immune,ground,target,readyIn,leapAge")
        for line in stream:
            if not line.startswith(b"PIG"):
                continue
            scene, run, tick, actor, state = line.split(b",", 4)
            if scene.endswith(b"BLADE") or not actor.startswith(b"W"):
                continue
            body = scene, run, actor
            # A same-tick vanilla launch can precede TrackGoal's claim on MOVE.
            # Filter out knockback and distinguish the two sources via leapAge.
            f = state.strip().split(b",")
            if (body in prev and prev[body][9] == b"1" and f[9] == b"0" and int(f[8]) <= 10
                    and abs(float(f[2])-float(prev[body][2])-.4) < .0002 and abs(float(f[5])-.3136) < .0002):
                dest.write(b",".join([path.name.encode(), *body, tick, f[12]])+b"\n")
            prev[body] = f


def collect(paper, out, cases=None):
    out.mkdir(exist_ok=True, parents=True)
    with ExitStack() as stack:
        dst = Archive(out, stack)
        servers = csv.writer(stack.enter_context((out / "servers.csv").open("w", newline="", encoding="utf8")),
                             lineterminator="\n")
        servers.writerow("job case tag version sha256 paper java bodyBites far longer trials hits actors starts "
                         "ports moves frameSha decisionSha args".split())
        for name in cases or [*CASES, *REGRESSION]:
            paths = []
            for _, tag, version, flags in jobs([name], "all"):
                path = paper / f"{name}-{tag}"
                paths.append(path)
                print(path.name, flush=True)
                v = release(version)
                sha = digest(ROOT / f"releases/TrailFang-{v}.jar")
                if (path / "jar.sha256").read_text().strip() != sha:
                    raise ValueError(f"JAR mismatch in {path.name}")
                duel = name in REGRESSION and name not in ("guard", "calibration", "pace", "gravity")
                info = validate(path, v, duel)
                if name in REGRESSION:
                    n = dst.raw(path, "results" if duel else "trials", "mobs" if name in MOBS or name.startswith("group") else name)
                    if name in MOBS:
                        tracker = dst.sink("mob_moves", b"scene,run,firstID,clock,firstOwnerHit,firstMove,move", False)
                        events = re.findall(rb"DUELCHECK moves ([A-Za-z0-9_,\-]+)", (path / "server.log").read_bytes())
                        assert len(events) == n
                        for event in events:
                            tracker.write(path.name.encode() + b"," + event + b"\n")
                    stats = [n, *([""] * 7)]
                else:
                    stats = [dst.raw(path, file) if (path / (file + ".csv.gz")).exists() or
                             file == "trials" else "" for file in ("trials", "hits", "actors", "starts", "ports")]
                    stats.extend([dst.actions(path, name in travel.CASES) if tag == "84" else "",
                                  digest(path / "frames.csv.gz"), digest(path / "decisions.csv.gz")])
                    if name in SPEARS:
                        jumps(path, dst)
                        for table in ("weapons", "strikes", "contacts"):
                            if table == "contacts" and not (path / "contacts.csv.gz").exists():
                                continue
                            dst.raw(path, table)
                        if name in ("flanks", "drops", "plunge", "edge"):
                            dst.raw(path, "aspects")
                servers.writerow([path.name, name, tag, v, sha, *info, *stats, " ".join(flags)])
            if name in CASES:
                inspect(paths, name, dst)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("cases", nargs="*")
    opts = parser.parse_args()
    if unknown := set(opts.cases) - set(CASES) - set(REGRESSION):
        parser.error("Unknown case " + ", ".join(sorted(unknown)))
    collect(opts.paper, opts.out, opts.cases)
