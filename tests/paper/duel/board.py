"""Create an offline Korean comparison from the paired Paper measurements."""
import argparse
import json
from pathlib import Path

import paired

HERE = Path(__file__).resolve().parent
RESULTS = HERE.parents[2] / "tests/results/3.49.8"
OUTPUT = RESULTS / "report.html"


def aggregate(mode, pairs):
    a, b, delta, error = paired.compare(mode, pairs)
    if len(pairs) < 2:
        raise ValueError("Not enough observations")

    def values(group):
        return {k:round(v, 6) for k, v in group.items()}

    return [len(pairs), round(delta, 6), round(error, 6), values(a), values(b)]


def render(source=RESULTS):
    study = json.loads((source/"study.json").read_text(encoding="utf8"))
    output = {}
    for stem, item in sorted(study["pairs"].items()):
        n = item["wolves"]
        if stem != f"{item['test']}-{n}" or item["test"] not in (
                "rival", "script", "solo", "random", "combo", "pursuit") or not 1 <= n <= 4:
            raise ValueError("Unexpected set of encounters")
        mode, ps = paired.read_pairs([source/"pairs"/(stem+".csv")])
        if len(ps) != item["size"] or any(a.get("wolves",1)!=n for a,b in ps):
            raise ValueError(f"Unexpected size for {stem}")
        output[stem] = [aggregate(mode, ps)]
        for field, threshold in (("delay", 2), ("lag", 0)):
            for later in (False, True):
                group = [(a,b) for a,b in ps if (a[field] > threshold) == later]
                output[stem].append(aggregate(mode, group) if len(group) > 1 else None)
    if len(output) != 17:
        raise ValueError("Missing encounters")
    # Only aggregates go to the page. No local server or external assets.
    data = json.dumps(output, allow_nan=False, separators=(",",":")).replace("<", "\\u003c")
    template = (HERE/"board.template.html").read_text(encoding="utf8")
    if template.count("/*MEASUREMENTS*/") != 1:
        raise ValueError("Invalid template")
    return template.replace("/*MEASUREMENTS*/",data)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Fail if the saved report is out of date")
    args = parser.parse_args()
    page = render()
    if args.check:
        if OUTPUT.read_text(encoding="utf8") != page:
            raise SystemExit("Rebuild the saved report")
    else:
        OUTPUT.write_text(page, encoding="utf8", newline="\n")
    print("Verified" if args.check else "Created", OUTPUT.name)
