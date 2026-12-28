"""Reconcile a separately unpacked trace bundle with the release tables. No world or logs needed."""
import argparse
import gzip
from collections import Counter
from pathlib import Path

import measure as m
import viewer


def raw_check(root, replay):
    servers = list(m.read_rows(m.HERE / "servers.csv"))
    m.require([s["job"] for s in servers] == list(m.PLANS), "missing or reordered servers")
    archives = {k: iter(m.read_rows(m.HERE / (k + ".csv.gz"))) for k in m.ARCHIVES}
    files = ("trials.csv", "hits.csv.gz", "starts.csv.gz", "frames.csv.gz",
             "results.csv", "timing.csv", "decisions.csv.gz")
    totals = Counter()
    for server in servers:
        job, batch = server["job"], server["batch"]
        m.require(job in m.PLANS, job)
        folder = root / job
        for file in files:
            name = file.split(".")[0]
            expected = server[name+"SHA"]
            if not expected:
                m.require(not (folder/file).is_file(), (job, file, "unexpected"))
                continue
            path = folder / file
            m.require(m.digest(path)==expected, (job, file, "sha256"))
            totals["files"] += 1
            if name == "decisions":
                continue
            if name == "frames":
                table = "movement"
                data = m.summarize_frames(job, path)
            else:
                if name == "results":
                    table = batch if batch in ("body", "defense") else "mobs"
                else:
                    table = "guard" if batch == "guard" else name
                data = m.read_rows(path)
            for row in data:
                got = {"job":job, **row}
                ref = next(archives[table], None)
                m.require(ref is not None and got.keys() <= ref.keys() and
                          all(str(got.get(k, "")) == v for k, v in ref.items()), (job, table, row))
                totals[table] += 1
    for table, records in archives.items():
        m.require(next(records, None) is None, (table,"unmatched rows"))
    if replay:
        payload = viewer.build(root)
        totals["replays"] = viewer.verify(payload)
        m.require(gzip.decompress(payload) == gzip.decompress(viewer.PACK.read_bytes()), "replay mismatch")
    print("Trace audit passed.", dict(totals))


def history(source, write):
    dest = m.HERE/"history.csv"
    if source:
        records = list(m.read_rows(source))
        keep = "batch scene run ports firstPort firstTarget firstBite bites wolfHits ownerHits".split()
        rows = [{k:r[k] for k in keep} for r in records if r["batch"] in ("r80","r81","roff") and r["scene"] in m.ROUTE]
        data = m.csv_text(rows)
        if write:
            dest.write_text(data, encoding="utf8", newline="\n")
        else:
            m.require(dest.read_text(encoding="utf8") == data, "history source mismatch")
    rows = list(m.read_rows(dest))
    m.require(len(rows)==144 and {(r["batch"], r["scene"], int(r["run"])) for r in rows} ==
              {(k,scene,run) for k in ("r80","r81","roff") for scene in m.ROUTE for run in range(200,224)}, dest)
    for label, batch in m.groups(rows, lambda r:r["batch"]).items():
        first = m.stat(int(r["firstBite"]) for r in batch if int(r["firstBite"]) >= 0)
        numbers = {k:sum(int(r[k]) for r in batch) for k in ("ports","bites","wolfHits","ownerHits")}
        print(label, len(batch), "trials,", first, "first bite,", numbers)
    m.require([(r["batch"],r["scene"],r["run"],r["ownerHits"]) for r in rows if int(r["ownerHits"])] ==
              [("r81","FORKCHASE","204","2")], "owner hit history")


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--history", type=Path, help="3.81.0/trials.csv.gz")
    p.add_argument("--write", action="store_true", help="Write the historic subset")
    p.add_argument("--traces", type=Path, help="Folder containing job subdirectories")
    p.add_argument("--skip-replay", action="store_true")
    a=p.parse_args()
    if a.write and not a.history:
        p.error("--write requires --history")
    history(a.history,a.write)
    if a.traces:
        raw_check(a.traces,not a.skip_replay)


if __name__ == "__main__":
    main()
