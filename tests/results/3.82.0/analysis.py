"""Build the offline Korean analysis, chart and two viewers from this release folder.

No packages or network are needed. The report text and findings describe the published
3.82.0 runs. New measurements should have their own analysis and template.
"""
import argparse
import base64
import csv
import gzip
import html
import json
from pathlib import Path
import re

HERE = Path(__file__).resolve().parent
DESTINATIONS = {"index.html": "replay", "guardlab.html": "lab",
                "METHODS.md": "methods", "README.md": "analysis"}
SCENES = (
    ("CHASE", "일반 추격"), ("RUSH", "짧은 돌진"), ("CLOSE", "적이 코앞일 때"),
    ("BACK", "적 뒤에서 접근"), ("WALK", "주인이 걸어갈 때"), ("WALL", "벽이 있는 통로"),
    ("PATROL", "근처를 돌던 적"), ("SPRINT", "주인이 달려갈 때"), ("CROSS", "늑대를 노린 적"),
)
PIN = re.compile(r"[a-z]+-[A-Z0-9]+/\d{1,8}/\d{1,5}/W\d*")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def text(name):
    return (HERE / name).read_text(encoding="utf-8")


def encode(data):
    return base64.b64encode(data).decode("ascii")


def link(match):
    label, target = match.groups()
    leaf, _, mark = target.partition("#")
    if re.fullmatch(r"[a-z0-9-]+\.csv", leaf):
        # Help desktop spreadsheet applications identify Korean UTF-8 text.
        data = encode(b"\xef\xbb\xbf" + (HERE / leaf).read_bytes())
        return f'<a class="csv" download="{leaf}" href="data:text/csv;base64,{data}">{label} ↓</a>'
    require(leaf in DESTINATIONS and (not mark or PIN.fullmatch(mark)), target)
    fragment = DESTINATIONS[leaf] + ("/" + mark if mark else "")
    return f'<a href="#{fragment}">{label}</a>'


def inline(value):
    value = html.escape(value)
    value = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", value)
    value = re.sub(r"\x60([^\x60]+)\x60", r"<code>\1</code>", value)
    return re.sub(r"\[([^\]]+)\]\(([^()]+)\)", link, value)


def table(lines):
    require(len(lines) >= 3 and set(lines[1]) <= set(" -:|"), lines[0])
    parts = ['<div class="wide" tabindex="0"><table>']
    width = lines[0].count("|")
    for i, line in enumerate(lines):
        if i == 1:
            continue
        require(line.startswith("|") and line.endswith("|") and line.count("|") == width, line)
        if i == 0:
            parts.append("<thead>")
        elif i == 2:
            parts.append("<tbody>")
        parts.append("<tr>")
        for j, cell in enumerate(line[1:-1].split("|")):
            name = inline(cell.strip())
            if i == 0:
                parts.append(f'<th scope="col">{name}</th>')
            elif j == 0:
                parts.append(f'<th scope="row">{name}</th>')
            else:
                parts.append(f"<td>{name}</td>")
        parts.append("</tr>")
        if i == 0:
            parts.append("</thead>")
    return "".join(parts) + "</tbody></table></div>"


def article(name):
    """Render the small set of Markdown blocks in the two bundled notes."""
    nav, parts = [], []
    kind = DESTINATIONS[name]
    for block in text(name).strip().split("\n\n"):
        block = block.strip()
        lines = block.splitlines()
        if not block or block.startswith(("# ", "[두 버전 동시 재생]", "[결과와 해석]")):
            continue
        if block.startswith("### "):
            parts.append("<h3>" + inline(block[4:]) + "</h3>")
        elif block.startswith("## "):
            number = len(nav) + 1
            key = f"{kind}-{number}"
            title = f"<span>{number:02d}</span>" + html.escape(block[3:])
            nav.append(f'<a href="#{key}">{title}</a>')
            parts.append(f'<h2 id="{key}">{title}</h2>')
        elif block.startswith("```"):
            require(lines[-1] == "```", lines[0])
            parts.append("<pre><code>" + html.escape("\n".join(lines[1:-1])) + "</code></pre>")
        elif block.startswith("|"):
            parts.append(table(lines))
        elif block.startswith(("- ", "1. ")):
            tag = "ul" if block.startswith("- ") else "ol"
            require(all(re.match(r"^(?:-|\d+\.) ", line) for line in lines), block)
            items = "".join("<li>" + inline(line.split(" ", 1)[1]) + "</li>" for line in lines)
            parts.append(f"<{tag}>{items}</{tag}>")
        else:
            parts.append("<p>" + inline(block) + "</p>")
    return ('<aside aria-label="목차"><strong>목차</strong>' + "".join(nav)
            + "</aside><article>" + "".join(parts) + "</article>")


def values():
    rows = {}
    with (HERE / "summary.csv").open(encoding="utf-8", newline="") as stream:
        for r in csv.DictReader(stream):
            if r["job"] in ("paired81", "paired82"):
                rows[r["scene"], r["job"]] = r

    def both(scene):
        pair = [rows[scene, job] for job in ("paired81", "paired82")]
        require(all(int(r["n"]) == (1296 if scene == "ALL" else 144) for r in pair), scene)
        return [[float(r[k]) for k in ("bite", "w", "p", "clear")] for r in pair]

    require(both("ALL") == [[21, 5662, 109, 1187], [16, 638, 80, 1287]], "Review release text")
    return [both("HUSK" + key) for key, _ in SCENES]


def packed(name):
    return encode(gzip.compress((HERE / name).read_bytes(), compresslevel=9, mtime=0))


def render():
    result = text("analysis.template.html")
    content = {
        "REPORT": article("README.md"),
        "METHODS": article("METHODS.md"),
        "VALUES": json.dumps(values()),
        "LABELS": json.dumps([label for _, label in SCENES], ensure_ascii=False),
        "REPLAY": packed("index.html"),
        "LAB": packed("guardlab.html"),
    }
    for key, value in content.items():
        token = "@@" + key + "@@"
        require(result.count(token) == 1, token)
        result = result.replace(token, value)
    require("@@" not in result, "Unexpanded field")
    return result.encode("utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--output", type=Path, help="Create a new standalone HTML file")
    action.add_argument("--check", type=Path, help="Compare an existing export from the same environment")
    args = parser.parse_args()
    data = render()
    if args.output:
        with args.output.open("xb") as stream:
            stream.write(data)
    else:
        require(args.check.read_bytes() == data, "Analysis does not match the bundled data")
    print(f"Offline analysis OK, {len(data):,} bytes")


if __name__ == "__main__":
    main()
