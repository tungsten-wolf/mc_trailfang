"""Render a local browser report. No network, map files or logs required."""
from pathlib import Path
import argparse
import json
import re
from trials import HERE, suites
from verify import verify, read

FIELDS = ("ownerHits wolfHits ownerDeaths wolfDeaths ownerDamage wolfDamage cleared carrierKilled bites "
          "wolfTicks windows shake body head reverse ownerSpear wolfSpear firstOwnerHit firstBite "
          "ownerDiedAt afterOwner fallTicks ports steps unconfirmed").split()


def load(folder):
    entries={}
    losses={}
    for r in read(folder/"cases.csv"):
        key=r["scene"]+"-"+r["run"]
        entries.setdefault(r["job"],{})[key]=[float(r[x]) if "." in r[x] else int(r[x]) if r[x] else None for x in FIELDS]
        if r["wolvesLost"]:
            losses.setdefault(r["job"],{})[key]=r["wolvesLost"]
    win={}
    for r in read(folder/"releases.csv"):
        key=r["scene"]+"-"+r["run"]
        cols=["tick","nextRaise","moves","firstStep","firstBite","firstBite12","enemyHit12","complete"]
        win.setdefault(r["job"],{}).setdefault(key,[]).append([int(r[x]) if r[x] else None for x in cols])
    clips=json.loads((folder/"clips.json").read_text("utf8"))
    for clip in clips:
        assert clip["scene"]+"-"+str(clip["run"]) in entries[clip["group"]+"-full"]
        assert re.fullmatch(r"[a-zA-Z0-9+/]+=*",clip["tracks"])
    return dict(fields=FIELDS,groups={g.label:[g.modes,g.length,g.rate,g.armor,g.grade,g.wide] for g in suites()},
                rows=entries,losses=losses,windows=win,clips=clips,paired=read(folder/"matched.csv"),
                clocks={r["job"]:float(r["tps"]) for r in read(folder/"servers.csv")})


def render(data,output,versions=None,customize=None):
    value=json.dumps(data,ensure_ascii=False,separators=(",",":"),allow_nan=False).replace("<","\\u003c")
    html=(HERE/"report.template.html").read_text("utf8")
    assert html.count("__DATA__")==html.count("__LOGIC__")==1
    script="\n".join((HERE/file).read_text("utf8") for file in ("report.js","replay.js"))
    if versions is not None:
        # A later study can reuse this interface without changing the historical report.
        def labels(s):
            names = {"3.84.4":versions["full"], "3.84.3":versions["base"], "3.83.0":versions["old"]}
            s = re.sub(r"3\.84\.[34]|3\.83\.0",lambda match:names[match[0]],s)
            return s.replace("3.84.4과 비교", "3.84.4와 비교")
        html=labels(html)
        script=labels(script)
    if customize:
        html,script=customize(html,script)
    assert "</script" not in script.lower()
    output.write_text(html.replace("__LOGIC__",script).replace("__DATA__",value),encoding="utf8",newline="\n")
    print(len(data["clips"]),"illustrations,",sum(map(len,data["rows"].values())),"trials,",output.stat().st_size,"bytes")


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Keep assertions enabled")
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("output",type=Path)
    p.add_argument("--data",type=Path,default=HERE/"data")
    opts=p.parse_args()
    verify(opts.data)
    render(load(opts.data),opts.output)
