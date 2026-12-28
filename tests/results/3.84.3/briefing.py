"""Create a local, filterable overview of matched owner scenarios."""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re

import variants
import viewer
from verify import HERE, read


FIELDS = ("ownerHits wolfHits ownerDeaths wolfDeaths ownerDamage wolfDamage ownerSpear "
          "ownerWhileWolfTarget warned stepped unseen waiting blocked early later cleared "
          "trialsNonTarget firstDodge firstOwnerHit cue firstRunWith").split()


def data(folder):
    source = folder / "evasion"
    assert viewer.linked(source, "cases.csv")
    series = defaultdict(dict)
    for row in read(source / "cases.csv"):
        key = row["scene"] + "-" + row["run"]
        job = row["job"]
        assert re.fullmatch(r"(PIG|RIDER)[A-Z]+-\d+", key) and key not in series[job]
        frame = [float(row[f]) if row[f] else None for f in FIELDS]
        assert sum(frame[FIELDS.index(f)] for f in ("unseen", "waiting", "blocked", "early", "later")) == frame[6]
        assert re.fullmatch(r"W\d*(\|W\d*)*|", row["victims"])
        series[job][key] = [int(x) if x is not None and x.is_integer() else x for x in frame] + [row["victims"]]
    for job, rows in series.items():
        assert rows.keys() == series[job.rsplit("-", 1)[0]+"-prior"].keys()
    checked = set()
    for row in read(source / "summary.csv"):
        if row["scene"] != "ALL":
            continue
        job = row["job"]
        checked.add(job)
        results = series[job]
        assert len(results) == int(row["n"])
        for i, name in enumerate(FIELDS[:FIELDS.index("firstDodge")]):
            assert abs(sum(r[i] for r in results.values()) - float(row[name])) < .001, (job, name)
    assert checked == set(series)
    timing = {r["job"]:[int(r["target"]), float(r["tps"]) if r["tps"] else None]
              for r in read(source / "timing.csv")}
    assert timing.keys() == checked
    samples = ([f"{s}-{r}" for s, r in variants.targets(source, "evasion")]
               if (source / "replays" / "positions.csv.gz").is_file() else [])
    assert set(samples) <= set(series["normal-prior"])
    return dict(fields=FIELDS + ["victims"], series=series, timing=timing, samples=samples)


def build(folder, file, prefix=""):
    if not re.fullmatch(r"[a-zA-Z0-9_-][a-zA-Z0-9_.-]*|", prefix):
        raise ValueError("Supply only a file prefix")
    obj = data(folder)
    obj["prefix"] = prefix
    value = json.dumps(obj, separators=(",", ":"), ensure_ascii=True).replace("<", "\\u003c")
    html = (HERE / "briefing.template.html").read_text(encoding="utf-8")
    assert html.count("__RESULTS__") == 1
    file.write_text(html.replace("__RESULTS__", value), encoding="utf-8")
    print(f"{len(obj['series'])} jobs, {sum(map(len, obj['series'].values()))} observed trials")


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("output", type=Path)
    cli.add_argument("--prefix", default="", help="Shared filename prefix of owners.html, live.html and replay.html")
    cli.add_argument("--data", type=Path, default=HERE)
    args = cli.parse_args()
    build(args.data, args.output, args.prefix)
