"""Rebuild fitted tables and verify archived 3.49.8 Paper results offline."""
from collections import Counter
import csv
import hashlib
import json
from pathlib import Path
import re
import statistics
import zipfile

import fit
import paired
import run
import support

ROOT = Path(__file__).resolve().parents[3]
RESULTS = ROOT / "tests/results/3.49.8"
SOURCE = ROOT / "src/main/java/dev/trailfang"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def load(path):
    return json.loads(path.read_text(encoding="utf8"))


def constant(name, key="TABLE"):
    # This verifies 3.49.8. Later releases keep the solo trainee but may
    # ship a different formation, so check that fit against its own binary.
    if name == "RushFormation":
        with zipfile.ZipFile(ROOT/"releases/TrailFang-3.49.8.jar") as z:
            matches = re.findall(rb"[0-7]{120}", z.read("dev/trailfang/RushFormation.class"))
        require(len(matches)==1 and key=="TABLE", "Missing historical formation")
        return matches[0].decode("ascii")
    src = (SOURCE/(name+".java")).read_text(encoding="utf8")
    expr = re.search(r"private static final String " + key + r"\s*=([^;]+);", src)
    require(expr is not None, f"Missing {name}.{key}")
    return "".join(re.findall(r'"([0-9]+)"', expr.group(1)))


def training_seeds(study):
    # The opening policy is a second use of the solo encounters. No fitting
    # run may share its initial conditions with an evaluation.
    batches = study["training"]
    require(batches.keys() == study["models"].keys(), "Incomplete training manifest")
    require(batches["entry"] == batches["wolf"], "Opening used different encounters")
    seen = set()
    for name, runs in batches.items():
        if name == "entry":
            continue
        for run in runs:
            start, size = run["begin"], run["size"]
            require(0 <= start < start + size <= 1_000_000, "Invalid training range")
            new = range(start, start + size)
            require(not seen.intersection(new), "Duplicated training seed in " + name)
            seen.update(new)
    return seen


def check_models(study):
    tables = {}
    for name, expected in study["models"].items():
        data = load(RESULTS/"matrices"/(name+".json"))
        role = data["role"]
        runs = study["training"][name]
        require(bool(runs), "Missing training runs in " + name)
        for r in runs:
            require(1 <= r["wolves"] <= 4 and (r["wolves"] > 1) == (role in ("squad", "hunter")),
                    "Wrong training pack size in " + name)
            require(r["arm"] in (("cpu", "npc") if role in ("rival", "hunter") else ("fit", "mix")),
                    "Wrong explorer for " + name)
        require((name == "entry") == data.get("opening", False), "Wrong opening phase")
        expected_count = sum(r["size"] * (r["wolves"] if name == "partners" else 1) for r in runs)
        require(0 < data["episodes"] <= expected_count, "Training trajectory count in " + name)
        tables[name] = fit.fit(data)
        require(tables[name] == expected, "Fit changed for "+name)
        print(name, data["episodes"], "trajectories", sum(r[0] for r in data["rows"]), "choices")
    require(tables["wolf"] == constant("RushPolicy"), "Wrong solo table")
    require(tables["entry"][32:] == constant("RushPolicy", "ENTRY"), "Wrong approach table")
    require(tables["counter"] == constant("RushCounter"), "Wrong recovery table")
    active = [tables[t] for t in study["formation"]]
    require(len(active) == 3 and all(len(t)==120 for t in active), "Expected three pack sizes")
    table = "".join(t[k*32:k*32+32] for k,t in enumerate(active))
    table += "".join(t[96+k*8:104+k*8] for k,t in enumerate(active))
    require(table == constant("RushFormation"), "Wrong group table")
    return tables


def check_artifacts(study):
    jar = ROOT / "releases/TrailFang-3.49.8.jar"
    kit = ROOT / "tools/duel/plugins/GuardLab-1.11.0.jar"
    for f in (jar,kit):
        require(hashlib.sha256(f.read_bytes()).hexdigest() == study[f.name], f"Modified {f.name}")
    with zipfile.ZipFile(jar) as z:
        for name in ("RushPolicy", "RushFormation", "RushCounter"):
            data = z.read(f"dev/trailfang/{name}.class")
            if name == "RushPolicy":
                require(constant(name, "ENTRY").encode("ascii") in data, "Missing opening table")
            require(b"experiment" not in data, "Exploration callback in "+name)
            require(constant(name).encode("ascii") in data, "Missing compiled table for "+name)
        require(not any(p.startswith("probe/") for p in z.namelist()), "Unexpected probe")


def check_pairs(study,tables):
    # Each scenario contributes one paired observation even with four wolves.
    wanted = {(test,n) for n in range(1,5) for test in ("script","rival","random")}
    wanted.update({("solo",n) for n in (2,3,4)})
    wanted.update({("combo",1),("pursuit",1)})
    seen = training_seeds(study)
    print(len(seen), "unique training encounters")
    total = 0
    for stem, record in sorted(study["pairs"].items()):
        test, wolves = record["test"], record["wolves"]
        require((test,wolves) in wanted, "Duplicate or unexpected check "+stem)
        wanted.remove((test,wolves))
        require(not any(record[k] for k in ("train", "wolf", "squad", "opponent", "partners", "counter")),
                "Exploration in " + stem)
        require(record["base"] == record["probe"] == study["TrailFang-3.49.8.jar"],
                "Unreleased candidate in "+stem)
        mode, ps = paired.read_pairs([RESULTS/"pairs"/(stem+".csv")])
        start, size = record["begin"], record["size"]
        require([a["seed"] for a,b in ps] == list(range(start,start+size)), "Seeds "+stem)
        require(not seen.intersection(range(start,start+size)), "Repeated training or evaluation seed")
        seen.update(range(start,start+size))
        require(start >= 200000 and 400 <= size <= 900, "Development or short batch "+stem)
        require(all(a.get("wolves",1)==wolves for a,b in ps), "Pack size "+stem)
        if test == "script":
            expect, rival = "script", None
        else:
            expect = "random" if test in ("random","pursuit") else "rival"
            rival = tables["pressure" if test in ("combo","pursuit") else
                           "opponent" if wolves==1 else "hunter"]
        require(mode==expect and record["rival"]==rival and
                record["combo"]==(test in ("combo","pursuit")) and
                record["solo"]==(test=="solo") and
                record["control"]==("random" if expect=="random" else None), "Wrong arms "+stem)
        a,b,d,e = paired.compare(mode,ps)
        require(not any(r["ports"] or r["falls"] for r in (a,b)), "Fall or teleport in "+stem)
        passed = paired.passed(mode,ps)
        print(f"{stem:16} n={size} {d:+.3f} +/- {e:.3f}  bites {a['bites']} -> {b['bites']}"
              f"  direct {a['direct']} -> {b['direct']}  first {a['first']:.1f} -> {b['first']:.1f}"
              f"  {'PASS' if passed else 'secondary comparison below gate'}")
        if test!="solo":
            require(passed,"Primary comparison missed threshold "+stem)
        total += size
    require(not wanted, f"Missing comparisons {wanted}")
    print(total, "paired seeds")
    # A separate diagnostic after freezing the build. Never count these
    # seeds toward the primary comparisons or use them to train the table.
    supplemental = study["support"]
    require(set(supplemental) == {"2","3","4"}, "Missing coverage study")
    for size, run_info in sorted(supplemental.items()):
        mode, pairs = support.validate(RESULTS/"support"/(size+".csv"))
        start = run_info["begin"]
        require(mode == "rival" and run_info["rival"] == tables["hunter"] and run_info["solo"]
                and not any(run_info[k] for k in ("combo","train","counter","control","opponent","partners"))
                and run_info["base"] == run_info["probe"] == study["TrailFang-3.49.8.jar"]
                and run_info["wolves"] == int(size) and run_info["size"] == len(pairs) == 600,
                "Wrong diagnostic comparison")
        seeds = range(start,start+len(pairs))
        require([a["seed"] for a,b in pairs] == list(seeds) and not seen.intersection(seeds),
                "Repeated coverage seed")
        seen.update(seeds)
        require(all(r["wolves"] == int(size) and not r["falls"] and not r["ports"]
                    for pair in pairs for r in pair), "Unexpected conditions in coverage diagnostic")
        print("coverage", size, len(pairs), "pairs")


def read_cases(rev, name, scenes, copies):
    allowed = ("base","rush","aiwk") if rev=="3.49.8" else ("base","rush")
    names = {s:copies for s in scenes.split(",") if s.startswith(allowed)}
    with (RESULTS/rev/(name+".csv")).open(encoding="utf8", newline="") as stream:
        rows = [{k:v if k=="scene" else int(v) for k,v in row.items()}
                for row in csv.DictReader(stream)]
    require(Counter(r["scene"] for r in rows)==names, f"Coverage in {name} {rev}")
    return rows


def check_safety():
    for version in ("3.49.7","3.49.8"):
        shaking = read_cases(version,"shake",run.SHAKE,10)
        rim = read_cases(version,"rim",run.RIM,8)
        empty = read_cases(version,"empty","baseempty,rushempty,aiwkempty",40)
        require(not any(r["ports"] or r["falls"] or r["down"] for r in empty),
                "Unsafe unblocked glass walkway")
        if version=="3.49.8":
            require(all(r["after"]>=0 for r in empty), "Stalled at the edge after a turn")
        for r in shaking:
            require(r["shaking"]>0 and 0<=r["moving"]<=r["fighting"]<=r["shaking"],
                    "Bad shake sample "+r["scene"])
            if r["scene"][4:]=="sit":
                require(not r["fighting"] and not r["moving"], "Seated guard joined combat")
            else:
                require(r["fighting"]>0, "No observed combat")
        require(not any(r["falls"] or r["ports"] for r in shaking), "Unsafe water trial")
        require(not any(r["ports"] for r in rim), "Teleport on lane")
        bank = [r for r in shaking if r["scene"].endswith("bank")]
        moved = sum(r["moving"]>0 for r in bank)
        turns = [r for r in shaking if r["scene"].endswith("turn")]
        returned = sum(r["first"]>=0 for r in turns)
        down = sum(r["falls"] for r in rim)
        reached = [r["after"] for r in rim if r["after"]>=0]
        print(version, "bank movement", moved, "/", len(bank), "turned", returned, "/", len(turns),
              "rim falls", down, "resumed", len(reached), "/", len(rim),
              "median", statistics.median(reached))
        if version=="3.49.8":
            require(moved==len(bank) and not any(r["exposed"] for r in bank), "Stationary or exposed bank")
            require(returned>=len(turns)*.95, "Did not resume after turn")
            require(not down and len(reached)>=len(rim)*.95, "Failed lane recovery")
    for name, size in (("rush",60),("rush-motion",96),("pressure",90),("recovery",72),("corners",46)):
        with (RESULTS/"3.49.8"/(name+".csv")).open(encoding="utf8",newline="") as stream:
            rows = list(csv.DictReader(stream))
        require(len(rows)==size and all(int(r["falls"])==int(r["ports"])==0 for r in rows),
                "Incomplete or unsafe regression run in "+name)
    # Additional real-clock probes use only a subset of the stress scenes.
    wet = read_cases("3.49.8", "shake-realtime",
                     "basebank,rushbank,aiwkbank,aiwkturn,baseclash,aiwkclash,basesit",2)
    edge = read_cases("3.49.8", "rim-realtime",
                      "baseedge4,rushedge4,aiwkedge4,aiwkpace4,aiwknear4,aiwkaxis4,aiwkwide,aiwkempty",1)
    require(not any(r["falls"] or r["ports"] for r in wet+edge), "Unsafe real-clock probe")
    require(all(r["after"]>=0 for r in edge), "Real-clock pursuit missed")
    require(all(r["shaking"]>0 and (r["moving"]>0)==(r["scene"]!="basesit") for r in wet),
            "Real-clock movement missed")
    with (RESULTS/"3.49.8/census.csv").open(encoding="ascii", newline="") as stream:
        counts = [tuple(int(row[k]) for k in ("tick","wolves","ringouts")) for row in csv.DictReader(stream)]
    require(counts == [(34,4,0),(52,3,1),(72,2,2),(94,1,3)], "Stale pack after ring-out")
    with (RESULTS/"3.49.8/kit.csv").open(encoding="utf8",newline="") as stream:
        rows = list(csv.DictReader(stream))
    require([int(r["wolves"]) for r in rows]==[1,1,1,2,3,4,4,1] and
            [r["learned"] for r in rows]==["false"]*2+["true"]*4+["false"]*2 and
            [r["rush"] for r in rows]==["false"]+["true"]*6+["false"], "Command isolation")


if __name__=="__main__":
    study = load(RESULTS/"study.json")
    check_artifacts(study)
    tables = check_models(study)
    check_pairs(study,tables)
    check_safety()
    print("Archived validation complete")
