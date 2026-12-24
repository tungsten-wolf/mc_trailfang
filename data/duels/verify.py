"""Verify the public GuardLab snapshot in the repo or in its extracted directory.

No server access, unzipping, writes or network traffic. All counts come from
the saved observations. An absent version or end event stays unknown.
"""
import csv
import hashlib
import io
from collections import Counter, defaultdict
from pathlib import Path
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parent
NAME = "TrailFang-duels-0001-0488"
TOTAL = 488
WOLVES = {"RED", "BLUE", "GREEN", "YELLOW"}
BITES = {"ENTITY_ATTACK-" + name for name in WOLVES}
ATTRS = ("version", "instrument", "mode", "trialStart", "loadout")
TOOLS = ("viewer.py", "replay.py", "replay.template.html", "pressure.py", "contact.py",
         "combos.py", "knockback.py")


def need(ok, context):
    if not ok:
        raise ValueError(context)


def describe(ordinal, raw, terrain):
    name = f"round-{ordinal:013d}.csv"
    rows = csv.reader(io.StringIO(raw.decode("utf-8-sig")))
    fields = next(rows)
    need(fields[:3] == ["tick", "event", "actor"] and len(fields) == len(set(fields)), name)
    meta = defaultdict(set)
    attrs = [(key, fields.index(key)) for key in ATTRS if key in fields]
    damage = fields.index("damage")
    cause = fields.index("cause")
    counts = Counter()
    actors = set()
    last = -1
    reason = ""
    for row in rows:
        need(len(row) == len(fields), name)
        tick, event, actor = row[:3]
        need(actor in WOLVES or actor == "P", name)
        last = max(last, int(tick))
        counts[event] += 1
        if event == "sample":
            if actor == "P":
                counts["player"] += 1
            else:
                actors.add(actor)
            for key, i in attrs:
                if row[i]:
                    meta[key].add(row[i])
        elif event == "damage":
            if float(row[damage]) > 0:
                counts["positive"] += 1
                if actor == "P" and row[cause] in BITES:
                    counts["bites"] += 1
                elif actor in WOLVES:
                    if row[cause] == "ENTITY_ATTACK-P":
                        counts["direct"] += 1
                    elif row[cause] == "ENTITY_SWEEP_ATTACK-P":
                        counts["sweep"] += 1
        elif event == "end":
            reason = row[cause]
            if "version" in fields and row[fields.index("version")]:
                meta["version"].add(row[fields.index("version")])
        else:
            need(event in ("ringout", "jump"), name)
    need(counts["end"] <= 1, name)
    # Round 50 ended before its first sample. Retain its terrain and end row.
    if not counts["player"]:
        need(counts["end"] == 1 and not counts["sample"] and last == 0, name)
    need(all(len(meta[k]) <= 1 for k in ATTRS if k != "loadout"), name)
    return dict(
        round=ordinal, filename=name, **{k: "|".join(sorted(meta[k])) for k in ATTRS},
        wolves_seen=len(actors), last_tick=last, end_reason=reason, columns=len(fields),
        player_samples=counts["player"], wolf_samples=counts["sample"] - counts["player"],
        damage_events=counts["damage"], positive_damage_events=counts["positive"],
        direct=counts["direct"], sweep=counts["sweep"],
        bites=counts["bites"], jump_events=counts["jump"], ringouts=counts["ringout"],
        terrain_rows=terrain.count(b"\n") if terrain is not None else 0,
        csv_sha256=hashlib.sha256(raw).hexdigest(),
        terrain_sha256=hashlib.sha256(terrain).hexdigest() if terrain is not None else "")


def check(index, names, fetch):
    expected = set()
    need(len(index) == TOTAL, "Unexpected round count")
    for ordinal, saved in enumerate(index, 1):
        stem = f"round-{ordinal:013d}"
        log, geo = stem + ".csv", stem + ".terrain"
        terrain = None
        expected.add(log)
        if ordinal >= 18:
            expected.add(geo)
            terrain = fetch(geo)
        actual = describe(ordinal, fetch(log), terrain)
        need({k: str(v) for k, v in actual.items()} == saved, "Mismatched index entry for " + log)
    need(set(names) == expected and len(names) == len(expected), "Unexpected or missing file")
    print(f"Verified {len(index)} recordings and {len(names)-len(index)} terrain files")


def main():
    with (ROOT / "index.csv").open(encoding="utf-8-sig", newline="") as fp:
        index = list(csv.DictReader(fp))
    package = ROOT / (NAME + ".zip")
    if package.exists():
        digest = (ROOT / (package.name + ".sha256")).read_text(encoding="ascii").split()
        with package.open("rb") as fp:
            need(digest == [hashlib.file_digest(fp, "sha256").hexdigest(), package.name], "ZIP changed")
        with ZipFile(package) as archive:
            base = NAME + "/"
            folder = base + "rounds/"
            files = archive.namelist()
            attachments = [base + p for p in (*TOOLS, "README.md", "verify.py", "index.csv")]
            need(len(set(files)) == len(files), "Duplicate ZIP entry")
            need(sorted(f for f in files if not f.startswith(folder)) == sorted(attachments),
                 "Wrong attachments")
            for name in ("verify.py", "index.csv", "README.md"):
                need(archive.read(base + name) == (ROOT / name).read_bytes(), name)
            for name in TOOLS:
                archive.read(base + name)  # also check the CRC of the frozen viewer
            check(index, [s[len(folder):] for s in files if s.startswith(folder)],
                  lambda name: archive.read(folder + name))
    else:
        directory = ROOT / "rounds"
        files = list(directory.iterdir())
        need(all(f.is_file() and not f.is_symlink() for f in files), "Unexpected directory entry")
        check(index, [f.name for f in files], lambda name: (directory / name).read_bytes())


if __name__ == "__main__":
    main()
