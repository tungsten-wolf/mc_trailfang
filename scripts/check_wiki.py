"""Validate docs/wiki and optionally compare or export GitHub Wiki pages offline."""
from collections import Counter
from pathlib import Path
from urllib.parse import unquote, urlsplit
import argparse
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "src/main/resources"
REPO = "/tungsten-wolf/mc_trailfang/"
LINK = re.compile(r"\]\(([^)\s]+)\)")
ROW = re.compile(r"^\| `([^`]+)` \| `([^`]+)` \| [^|]+ \|$", re.M)


def config_keys(text):
    """Read the shipped config's indented maps and scalar or inline values."""
    parents = []
    keys = {}
    for i, line in enumerate(text.splitlines(), 1):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        m = re.fullmatch(r"( *)([\w-]+):(?: +(.+))?", line)
        if not m or len(m[1]) % 2 or len(m[1]) // 2 > len(parents):
            raise ValueError(f"Unsupported config structure at line {i}")
        parents = parents[:len(m[1]) // 2] + [m[2]]
        if m[3] is not None:
            key = ".".join(parents)
            if key in keys:
                raise ValueError(f"Duplicate config key {key}")
            keys[key] = m[3].strip()
    return keys


def publishable_pages():
    """Use relative links in the main repo and absolute links in GitHub Wiki."""
    def page_name(stem):
        return "Home" if stem == "README" else stem

    def wiki_link(match):
        target = match[1]
        page, mark, anchor = target.partition("#")
        if page.endswith(".md") and "/" not in page:
            slug = page_name(page[:-3])
            return f"](https://github.com{REPO}wiki/{slug}{mark}{anchor})"
        return match[0]

    pages = {}
    for src in sorted((ROOT / "docs/wiki").glob("*.md")):
        name = page_name(src.stem)
        if name in pages:
            raise ValueError(f"Duplicate wiki page {name}")
        pages[name] = LINK.sub(wiki_link, src.read_text(encoding="utf-8-sig"))
    return pages


def anchors(content):
    """The ids that GitHub gives to the headings of a page."""
    titles = re.findall(r"^#+ +(.+?)\s*$", re.sub(r"^```.*?^```", "", content, flags=re.M | re.S), re.M)
    return {re.sub(r"[^\w\- ]", "", t.lower()).replace(" ", "-") for t in titles}


def unlisted(keys, page):
    """Settings that the feature list names neither in full, nor by their last part or group."""
    names = set(re.findall(r"`([\w.-]+)(?:…)?`", page))
    groups = tuple(re.findall(r"`([\w.-]+)…`", page))
    return [key for key in keys if key != "settings-version"
            and not any(key == n or key.endswith("." + n) or key.startswith(n + ".") for n in names)
            and not key.startswith(groups) and not key.split(".")[-1].startswith(groups)]


def check(pages):
    needed = {"Home", "_Sidebar", "_Footer", "기능-목록", "설정-사전", "시작하기", "업데이트"}
    if missing := needed - pages.keys():
        raise ValueError(f"Missing pages {sorted(missing)} in docs/wiki")
    errors = []
    keys = config_keys((RES / "config.yml").read_text(encoding="utf-8"))
    rows = ROW.findall(pages["설정-사전"])
    actual = dict(rows)
    for key, count in Counter(key for key, value in rows).items():
        if count > 1:
            errors.append(f"Duplicate row {key}")
    for key in sorted(keys.keys() | actual.keys()):
        if keys.get(key) != actual.get(key):
            errors.append(f"{key}: config={keys.get(key)!r}, wiki={actual.get(key)!r}")
    for key in ("compatibility.hitbox-mesh-follow", "compatibility.hitbox-mesh-combat"):
        if f"`{key}`" not in pages["설정-사전"]:
            errors.append(f"Missing optional setting {key}")

    for key in unlisted(keys, pages["기능-목록"]):
        errors.append(f"기능-목록 does not mention {key}")

    meta = (RES / "paper-plugin.yml").read_text(encoding="utf-8")
    version = re.search(r"^version: '([^']+)'", meta, re.M)[1]
    for page in ("Home", "_Sidebar", "기능-목록", "시작하기", "설정-사전", "업데이트"):
        if version not in pages[page]:
            errors.append(f"{page} does not mention {version}")
    for page in ("Home", "시작하기"):
        if f"/releases/TrailFang-{version}.jar)" not in pages[page]:
            errors.append(f"{page} has no current download")
    texts = {p: pages[p] for p in ("Home", "업데이트")}
    texts.update({f: (ROOT / f).read_text(encoding="utf-8") for f in ("AGENTS.md", "README.md")})
    for name, content in texts.items():
        if not re.search(r"위키[^\n]*함께 업데이트", content):
            errors.append(f"Missing wiki update reminder in {name}")

    visible = {p for p in pages if not p.startswith("_")}
    checked = 0
    for name, content in pages.items():
        targets = set()
        if content.count("```") % 2:
            errors.append(f"{name}: unclosed code block")
        for raw in LINK.findall(content):
            url = urlsplit(raw)
            path = unquote(url.path)
            if not url.scheme and not path and unquote(url.fragment) not in anchors(content):
                errors.append(f"{name}: unknown heading {raw}")
            if url.hostname not in {"github.com", "raw.githubusercontent.com"} or not path.startswith(REPO):
                continue
            relative = path[len(REPO):]
            if relative.startswith("wiki/"):
                target = relative[5:].replace(" ", "-")
                if target not in visible:
                    errors.append(f"{name}: unknown wiki page {target}")
                elif url.fragment and unquote(url.fragment) not in anchors(pages[target]):
                    errors.append(f"{name}: unknown heading {target}#{unquote(url.fragment)}")
                targets.add(target)
                checked += 1
            elif m := re.fullmatch(r"(?:(?:tree|blob)/)?main/(.+)", relative):
                local = (ROOT / m[1]).resolve()
                if not local.is_relative_to(ROOT) or not local.exists():
                    errors.append(f"{name}: missing repository path {m[1]}")
                checked += 1
        if name in {"Home", "_Sidebar"}:
            for page in sorted(visible - targets - {"Home"}):
                errors.append(f"{name}: missing link to {page}")
    if errors:
        raise ValueError("\n".join(errors))
    print(f"TrailFang {version}: {len(visible)} pages, {len(keys)} defaults, 2 overrides, {checked} links OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("wiki", nargs="?", type=Path, help="Compare this local mc_trailfang.wiki.git clone")
    group.add_argument("--export", type=Path, help="Create a new folder with publishable pages")
    args = parser.parse_args()
    try:
        pages = publishable_pages()
        check(pages)
        if args.wiki:
            clone = {p.stem: p.read_text(encoding="utf-8-sig") for p in args.wiki.glob("*.md")}
            diff = sorted(k for k in pages.keys() | clone.keys() if pages.get(k) != clone.get(k))
            if diff:
                raise ValueError(f"Wiki differs from docs/wiki: {', '.join(diff)}")
            print("GitHub Wiki checkout matches the source.")
        if args.export:
            args.export.mkdir(parents=True, exist_ok=False)
            for name, data in pages.items():
                (args.export / (name + ".md")).write_text(data, encoding="utf-8", newline="\n")
            print(f"Exported {len(pages)} files to {args.export}")
    except (OSError, ValueError) as exc:
        sys.exit(str(exc))
