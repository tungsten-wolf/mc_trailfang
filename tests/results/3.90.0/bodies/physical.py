"""Recheck real body contact on 15 maps. No collision exceptions, scripted knockback or resistance boost."""
import argparse
from collections import defaultdict
import gzip
import json
from pathlib import Path

import bodies as b
from bodies import check
from repeat_delta import injuries

HERE = b.HERE / "physical"
VERSIONS = b.BARE, b.BASE, b.NEW
KINDS = ("PASS", "FIGHT", "CLEAR")


def collect(scratch, out):
    trials, events = [], []
    sums = b.signatures()
    for job, spec in b.PHYSICAL.items():
        source = scratch / job
        check(not spec.seed and spec.control in ("", "paper") and not spec.gear, job)
        check(not any((source / f"body-{name}.txt").exists() for name in
                      ("split", "gear", "pack", "contacts", "slip", "endurance", "withdraw", "deck", "rail", "depth")), job)
        rows = b.read_test(source, spec, job, sums)
        confirmations = {}
        with (source / "server.log").open(encoding="utf8", errors="replace") as log:
            for line in log:
                if "BODY_SOLID " in line:
                    scene, run, count = line.split("BODY_SOLID ", 1)[1].split()
                    check((scene, run) not in confirmations, job)
                    confirmations[scene, run] = int(count)
        samples, damage = b.detail(source, rows, also=map(b.sample_name, rows))
        for row in rows:
            n = confirmations.pop((row["scene"], row["run"]))
            points = samples[b.sample_name(row)]["p"]
            visible = sum(point[9] is not None for point in points)
            check(0 <= n <= visible and (n > 0) == (row["mob"] != "EMPTY"), (job, row["run"]))
            check(int(row["overlaps"]) <= n, (job, "contact without check"))
            row.update(verifiedTicks=n, visibleTicks=visible)
        check(not confirmations, job)
        trials.extend(rows)
        events.extend(damage)
        print(job, "checked", flush=True)
    out.mkdir(exist_ok=True, parents=True)
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS+b.ANNOTATED+["verifiedTicks", "visibleTicks"], trials))
    b.packed(out / "events.csv.gz", b.data(events[0].keys(), events))


def counts(batch):
    hurt = [r for r in batch if injuries(r)]
    def lead(row):
        t = min(int(row[k]) for k in ("heatAt", "fallAt", "hotAt") if int(row[k]) > 0)
        return 0 < int(row["touch"]) <= t
    return dict(**b.counts(batch), checked=sum(int(r["verifiedTicks"]) for r in batch),
                touchBefore=sum(map(lead, hurt)), withoutTouch=sum(int(r["touch"]) < 0 for r in hurt),
                directBefore=sum(0 < int(r["hitBefore"]) and 0 < int(r["knockBefore"]) for r in hurt))


def verify(folder=HERE, html=None):
    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))
    rows = read("trials")
    hits = b.event_totals(rows, read("events"))
    trials, buckets = defaultdict(list), defaultdict(list)
    starts = {}
    for r in rows:
        job, mob, mode = r["job"], r["mob"], r["mode"]
        trials[job].append(r)
        key = b.sample_name(r)
        check(mode in KINDS and (mode == "CLEAR") == (mob == "EMPTY"), key)
        n = int(r["verifiedTicks"])
        check(int(r["overlaps"]) <= n <= int(r["visibleTicks"]) <= int(r["ticks"]), key)
        check((n > 0) == (mob != "EMPTY"), key)
        check(int(r["touch"]) <= 0 or int(r["overlaps"]) > 0, key)
        block = r["floor"], mob, mode, r["run"]
        shape = tuple(r[k] for k in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace"))
        check(starts.setdefault(block, shape) == shape, (block, "initial positions"))
        for floor in (r["floor"], "ALL"):
            for label in ((mob, "ALL") if mode != "CLEAR" else (mob,)):
                buckets[r["version"], floor, label, mode].append(r)
    check(trials.keys() == b.PHYSICAL.keys() and len(rows) == 11880, "incomplete physical contact series")
    sums = b.signatures()
    for job, spec in b.PHYSICAL.items():
        b.check_trial_set(trials[job], job, spec, sums)
    table = [dict(version=v, floor=floor, mob=who, mode=mode, **counts(group))
             for (v, floor, who, mode), group in buckets.items()]
    output = list(b.version_changes(rows))
    for name, data in [("summary", table), ("changes", output)]:
        (folder / f"{name}.csv").write_bytes(b.data(data[0].keys(), data))
    if html:
        render(rows, hits, table, html)
    print(len(rows), "trials,", len(starts), "matched starts,", sum(int(r["verifiedTicks"]) for r in rows),
          "live wolf and mob ticks verified")
    return table


def render(rows, hits, table, html):
    keys = "version floor mob mode run touch firstHit hitBefore knockBefore cliff firstPort ticks minY lost lavaTicks ownerHits fallAt heatAt hotAt verifiedTicks fatal".split()
    payload = []
    for row in rows:
        rec = [row[k] if k in b.TEXT else float(row[k]) if k == "minY" else int(row[k]) for k in keys]
        events = hits[b.sample_name(row)]
        rec.append(events)
        payload.append(rec)
    info = dict(keys=keys+["damage"], trials=payload, rows=table, versions=VERSIONS, floors=b.TERRAIN, mobs=b.MOBS)
    text = json.dumps(info, separators=(",", ":"), ensure_ascii=True, allow_nan=False).replace("</", "<\\/")
    template = (b.HERE / "physical.template.html").read_text(encoding="utf8")
    check(template.count("__CONTACT__") == 1, "template marker")
    html.parent.mkdir(exist_ok=True, parents=True)
    html.write_text(template.replace("__CONTACT__", text), encoding="utf8", newline="\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--collect", type=Path, metavar="SCRATCH")
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--html", type=Path)
    args = parser.parse_args()
    if args.collect:
        collect(args.collect, args.out)
    verify(args.out, args.html)
