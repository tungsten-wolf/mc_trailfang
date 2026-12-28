"""A small offline index. Links go to exact ticks in the neighboring full report."""
from html import escape
from math import asin, degrees
from pathlib import Path
from urllib.parse import quote, urlencode

from collect import read

HERE=Path(__file__).resolve().parent
EXAMPLES=[
    ("up-fresh","PIGRUN","317539","오르막 · 금갑 피글린","다시 들기 8틱 전에 물었습니다",
     "양쪽 모두 329틱에 창을 내렸습니다. 진입을 끈 쪽은 다시 겨눈 틱에 처음 물고, 배포본은 333틱에 먼저 뭅니다."),
    ("up-fresh","RIDERPACK","317508","오르막 · 철갑 기마병","세 마리가 기마병을 상대합니다",
     "237틱에 창을 내립니다. 양쪽 모두 22틱 뒤에 다시 들었고, 진입을 켠 쪽에서 9틱 뒤에 물었습니다."),
    ("up-fresh","PIGSPEAR","317523","오르막 · 금갑 피글린","먼저 물어도 재조준에 늦을 수 있습니다",
     "진입을 켜면 1틱 먼저 물지만 상대도 7틱 빨리 다시 겨눕니다. 물기 시각과 재조준 순서를 함께 보세요."),
    ("up-fresh","PIGBUSY","317522","오르막 · 금갑 피글린과 허스크","가까이 붙었는데도 8 피해를 받았습니다",
     "318틱에 들어가 328틱에 물었습니다. 337틱에는 수평으로 1.07칸 떨어진 위치에서 아래로 기운 창에 맞았습니다."),
    ("flat-fresh","PIGRUN","317501","평지 · 금갑 피글린","주인 피격은 한참 뒤에 생겼습니다",
     "324틱에 들어간 늑대가 336틱에 물었습니다. 주인은 426틱과 437틱에 맞았습니다. 첫 12틱만 보면 놓치는 전투입니다."),
    ("down-long","PIGSCREEN","203728","내리막 · 금갑 피글린 · 가속","재조준 직후에 물고 다시 맞은 경우입니다",
     "315틱에 창을 내린 뒤 3틱 만에 다시 들었습니다. 325틱에 물었지만 404틱에는 늑대가 죽었습니다."),
]


def timeline(r,prefix,version):
    start=int(r["tick"])
    def number(k):
        return int(r[k]) if r[k]!="" else None
    raised=number(prefix+"NextRaise")
    bite=number(prefix+"FirstBite12")
    step=number("entry") if prefix=="on" else None
    cols=[]
    for i in range(12):
        after=raised is not None and i>=raised
        extra=""
        if i==bite:
            extra=" later" if after else " bite"
        elif i==raised:
            extra=" lifted"
        text="물기" if i==bite else "다시" if i==raised else "진입" if i==step else "내림" if i==0 else str(i)
        mark=" · ".join(s for event,s in [(0,"창 내림"),(step,"진입"),(raised,"재조준"),(bite,"물기")] if i==event)
        cols.append(f'<i class="{"amber" if after else "green"}{extra}" title="{start+i}틱 {mark}">{text}</i>')
    return f'<div class="sequence"><b>{version}</b><span>{"".join(cols)}</span></div>'


def fragment(folder,path):
    records={(r["group"],r["scene"],r["run"]):r for r in read(folder/"openings.csv")}
    cards=[]
    for n,(g,s,k,label,heading,note) in enumerate(EXAMPLES,1):
        r=records[g,s,k]
        q=urlencode(dict(group=g,scene=s+"-"+k,ref="off",tick=int(r["tick"])-4))
        cards.append(f'''<article>
<div class="meta"><b>{n:02d}</b>{label}<small>#{k}</small></div>
<h3><a href="{path}?{escape(q)}#movie">{heading}<span aria-hidden="true"> ↗</span></a></h3>
{timeline(r,"off","진입 끔")}{timeline(r,"on","3.84.5")}
<p>{note}</p></article>''')
    return "".join(cards)


def compare(folder,repeats):
    source=read(folder/"matched.csv")
    again=read(repeats/"summary.csv")
    def total(batch,*keys):
        return [sum(int(r[k]) for r in batch) for k in keys]
    def pair(a,b):
        return f"{a:,} → {b:,}"
    def row(name,data):
        n,*pairs=data
        return "<tr><th>"+name+"</th><td>"+f"{n:,}"+"</td>"+"".join(
            "<td>"+pair(a,b)+"</td>" for a,b in zip(pairs[::2],pairs[1::2]))+"</tr>"
    chunks=[]
    for mob,caption in (("ALL","전체"),("PIG","피글린"),("RIDER","기마병")):
        original=[r for r in source if r["rule"]=="complete" and r["mob"]==mob]
        repeated=[r for r in again if r["mob"]==mob]
        rows=[]
        for id,label in (("fresh","새 배치"),("live","기존 배치"),("long","가속 배치")):
            stats=total([r for r in original if r["group"].endswith("-"+id)],
                        "n","offBefore","fullBefore","offBites","fullBites","offWolves30","fullWolves30")
            rows.append(row(label,stats))
        four=[]
        for id,label in (("fresh","새 배치"),("long","가속 배치")):
            for run in ("1","2"):
                batch=[r for r in repeated if r["cohort"]=="shared" and r["trial"]==run and r["group"].endswith("-"+id)]
                stats=total(batch,"n","off_firstBite","on_firstBite","off_firstBite12","on_firstBite12",
                            "off_wolfHits30","on_wolfHits30")
                four.append(row(f"{label} · {run}회차",stats))
        def table(block):
            return (f'<div class="roll"><table aria-label="{caption}">' +
                    "<thead><tr><th>조건</th><th>짝 수</th><th>재조준 전 물기</th><th>12틱 내 물기</th><th>30틱 내 늑대 피격</th></tr></thead>" +
                    "<tbody>"+"".join(block)+"</tbody></table></div>")
        chunks.append(f'<section id="{mob}" class="results"'+(' hidden' if mob!="ALL" else '')+
                      f'><h3>첫 번째 시험 · {caption}</h3>'+table(rows)+
                      f'<h3>네 전투의 첫 빈틈이 모두 같았던 경우 · {caption}</h3>'+table(four)+"</section>")
    return "".join(chunks)


def render(folder,repeats,output,report):
    if report.resolve().parent!=output.resolve().parent or not report.is_file() or report.resolve()==output.resolve():
        raise ValueError("Create the full HTML report next to this guide first. Choose different file names.")
    path=quote(report.name)
    sample=[r for r in read(folder/"contacts30.csv") if r["job"].startswith("down-fresh-")
            and r["scene"]=="PIGSCREEN" and r["run"]=="317506" and r["serverTick"]=="350"]
    assert len(sample)==2 and {r["job"] for r in sample}=={"down-fresh-off","down-fresh-full"}
    for item in sample:
        assert round(float(item["horizontal"]),2)==.53 and float(item["damage"])==6
        assert round(degrees(asin(float(item["lookY"]))))==-40
        assert [round(float(item[k]),2) for k in ("back","min","front")]==[.7,1.,1.85]
    src=(HERE/"guide.html").read_text("utf8")
    for token,value in (("REPORT",path),("EXAMPLES",fragment(folder,path)),("TABLES",compare(folder,repeats))):
        assert "__"+token+"__" in src
        src=src.replace("__"+token+"__",value)
    output.write_text(src,"utf8",newline="\n")
