"""Add a tick-by-tick comparison to this release's copy of the offline report."""
from pathlib import Path
from collections import defaultdict

from collect import read
from verify import first, tag
from evidence import comparable


HERE = Path(__file__).resolve().parent


def include_changes(group,selection,releases):
    """Keep every gained/lost first bite and observed 30-tick counter in the strict comparison."""
    if "off" not in group.modes:
        return
    old,new=(first(releases[group.label+"-"+mode]) for mode in ("off","full"))
    for k in sorted(old.keys() & new.keys()):
        x,y=old[k],new[k]
        if not comparable(x,y) or not int(x["complete"]) or not int(y["complete"]):
            continue
        for field,title in (("firstBite","재조준 전 물기"),("firstBite12","12틱 내 물기")):
            if bool(x[field])!=bool(y[field]):
                selection[k].append("진입을 켜면 "+title+(" 성공" if y[field] else " 놓침"))
        if any(int(r[f]) for r in (x,y) for f in ("wolfHits30","ownerHits30")):
            selection[k].append("30틱 안에 반격")


def attach(data, folder):
    data["groupNames"]={grade+"-fresh":name+" · 추가 검증 · 갑옷 20 TPS"
                        for grade,name in (("flat","평지"),("up","오르막"),("down","내리막"))}
    candidates=defaultdict(list)
    for r in read(folder/"releases.csv"):
        candidates[r["job"]].append(r)
    by_job={name:first(items) for name,items in candidates.items()}
    counters=defaultdict(list)
    for r in read(folder/"contacts30.csv"):
        g,mode=r["job"].rsplit("-",1)
        counters[g,tag(r)].append([mode,int(r["serverTick"]),r["victim"],float(r["damage"]),
                                   float(r["horizontal"]),r["elapsed"],r["delay"]])
    available={(clip["group"],tag(clip)) for clip in data["clips"]}
    assert counters.keys()<=available
    assert all((r["group"],tag(r)) in available for r in read(folder/"openings.csv")
               if int(r["beforeChange"]) or bool(r["offFirstBite12"])!=bool(r["onFirstBite12"]))
    examples=[]
    for clip in data["clips"]:
        g=clip["group"]
        k=tag(clip)
        clip["counters"]=counters.get((g,k),[])
        events={mode:by_job.get(g+"-"+mode,{}).get(k) for mode in data["groups"][g][0]}
        current=events["full"]
        clip["same"]=[mode for mode,w in events.items() if mode!="full" and comparable(w,current)]
        clip["observed"]={mode:int(w["seenUntil"]) for mode,w in events.items() if w}
        if current and "off" in clip["same"] and int(current["complete"]) and int(events["off"]["complete"]):
            if (int(current["moves"]) and current["firstBite"]!="" and events["off"]["firstBite"]==""
                    and int(current["firstStep"])<=int(current["firstBite"])):
                rank=(not g.endswith("-fresh"),not k[0].startswith("PIG"),int(current["firstBite"]),k[1])
                examples.append((rank,g,k[0]+"-"+str(k[1]),int(current["tick"])))
    if examples:
        _,g,key,tick=min(examples)
        data["openingExample"]=dict(group=g,scene=key,ref="off",tick=tick)
        print("Default verified example",data["openingExample"])


def subset(data):
    names=set(data["groupNames"])
    data["groups"]={g:v for g,v in data["groups"].items() if g in names}
    assert data["groups"].keys()==names
    for key in ("rows","losses","windows","clocks"):
        data[key]={g:v for g,v in data[key].items() if g.rsplit("-",1)[0] in names}
    for key in ("clips","paired"):
        data[key]=[r for r in data[key] if r["group"] in names]
    if data.get("openingExample",{}).get("group") not in names:
        data.pop("openingExample",None)


def install(html,script):
    """The previous release and its original rendering stay independent."""
    def insert(text,old,new):
        assert text.count(old)==1,old
        return text.replace(old,new)
    html=insert(html,"</style>",(HERE/"timeline.css").read_text("utf8")+"\n</style>")
    events='<div class="twocol"><div id="leftEvents"'
    html=insert(html,events,'<div id="timing" hidden></div>\n'+events)
    html=insert(html,'<option value="samples">',
                '<option value="counter">첫 빈틈 뒤 30틱 피격 비교</option><option value="samples">')
    script=insert(script,'samples:c.sample!==undefined',
                  'counter:ref==="off"&&c.sample!==undefined&&data.clips[c.sample].counters.length>0,samples:c.sample!==undefined')
    script=insert(script,'ref=$("source").value;', '''ref=$("source").value;
  const counterOption=$("which").querySelector('[value="counter"]');
  counterOption.hidden=ref!=="off";
  if(counterOption.hidden&&$("which").value==="counter")$("which").value="all";''')
    script=insert(script,"const name=g=>","const name=g=>data.groupNames[g]||")
    script=insert(script,'draw("right",layers.full,right,scale);',
                  'draw("right",layers.full,right,scale);\n  paintTiming();')
    marker="const params=new URLSearchParams(location.search);"
    logic=(HERE/"timeline.js").read_text("utf8")
    script=insert(script,marker,logic+"\n"+marker+"""
if(!params.size&&data.openingExample){
  for(const [key,value] of Object.entries(data.openingExample))params.set(key,value);
}""")
    return html,script
