"""Extract only test measurements, never worlds, console logs or player files."""
import argparse
import csv
import gzip
import hashlib
import io
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tests/paper/field"))
from integration import DUEL, jobs


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def rows(file):
    with (gzip.open if file.suffix == ".gz" else open)(file, "rt", encoding="utf-8-sig") as stream:
        return list(csv.DictReader(stream))


def write(file, data):
    keys = dict.fromkeys(k for row in data for k in row)
    text = io.StringIO()
    writer = csv.DictWriter(text, fieldnames=keys, lineterminator="\n")
    writer.writeheader()
    writer.writerows(data)
    body = text.getvalue().encode("utf-8")
    file.write_bytes(gzip.compress(body, mtime=0) if file.suffix == ".gz" else body)


def log(path, version="3.83.0"):
    data = path.read_bytes()
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        text = data.decode("cp949")
    expected = f"Enabling TrailFang v{version}" if version else None
    if (expected and expected not in text) or (not expected and "Enabling TrailFang" in text):
        raise ValueError(f"Wrong plugin in {path.name}")
    if "ERROR]" in text or "PROBE FAIL" in text or "Stopping server" not in text:
        raise ValueError(f"Check {path}")
    return text


def collect(paper, watch, armor, out):
    servers, trials, starts, hits = [], [], [], []
    extras = {"guard": [], "body": [], "defense": [], "mobs": []}
    for name, version, flags in jobs():
        job = paper / name
        plugin = f"3.{version}.0"
        jar = ROOT / f"releases/TrailFang-{plugin}.jar"
        sha = digest(jar)
        if (job / "jar.sha256").read_text(encoding="ascii").strip() != sha:
            raise ValueError(f"JAR mismatch for {name}")
        text = log(job / "server.log", plugin)
        build = re.search(r"Loading Paper (\S+)", text)[1]
        raw = job / ("results.csv" if name in DUEL else "trials.csv")
        table = rows(raw)
        output = extras["mobs"] if name.startswith("group") else extras.get(name, trials)
        output.extend(dict(job=name, **row) for row in table)
        if output is trials:
            for key, dest in (("hits", hits), ("starts", starts)):
                dest.extend(dict(job=name, **row) for row in rows(job / f"{key}.csv.gz"))
        servers.append(dict(job=name, version=plugin, paper=build, jar=sha, count=len(table),
                            args=" ".join(flags), rawSHA=digest(raw)))

    current = digest(ROOT / "releases/TrailFang-3.83.0.jar")
    if (watch / "jar.sha256").read_text(encoding="ascii").strip() != current:
        raise ValueError("Watch JAR mismatch")
    checks = rows(watch / "watch.csv")
    for name in {row["probe"] for row in checks}:
        if "PROBE done" not in log(watch / (name + ".log")):
            raise ValueError(f"Incomplete probe {name}")

    if (armor / "jar.sha256").read_text(encoding="ascii").strip() != current:
        raise ValueError("Armor JAR mismatch")
    armor_rows = []
    for stage in (1, 2, 3):
        text = log(armor / f"stage{stage}.log")
        observations = re.findall(r"PROBE ok +(.+)", text)
        if f"PROBE done: {len(observations)} ok, 0 failed" not in text:
            raise ValueError(f"Incomplete armor stage {stage}")
        armor_rows.extend(dict(stage=stage, check=label.strip()) for label in observations)

    if "Enabling GuardLab v1.15.0" not in log(paper / "kit/server.log"):
        raise ValueError("Wrong GuardLab version")
    spar = []
    for name in ("spar", "standalone"):
        text = log(paper / name / "server.log", None if name == "standalone" else "3.83.0")
        if "Enabling TrailSpar v1.0.0" not in text:
            raise ValueError("Wrong TrailSpar version")
        spar.extend(dict(job=name, **r) for r in rows(paper / name / "results.csv"))

    out.mkdir(parents=True, exist_ok=False)
    for name, table in (("servers.csv", servers), ("trials.csv.gz", trials), ("starts.csv.gz", starts),
                        ("hits.csv.gz", hits), ("watch.csv", checks), ("armor.csv", armor_rows),
                        ("kit.csv", rows(paper / "kit/results.csv")), ("spar.csv", spar)):
        write(out / name, table)
    for name, table in extras.items():
        write(out / (name + ".csv"), table)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("paper", "watch", "armor", "out"):
        parser.add_argument(name, type=Path)
    collect(**vars(parser.parse_args()))
