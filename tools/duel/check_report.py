"""Offline checks for the legacy and detailed CSV formats and the live viewer."""
import csv
import io
import json
import re
from pathlib import Path
from tempfile import TemporaryDirectory

import replay
import viewer
import watch

OLD = "tick,event,actor,x,y,z,hp,target,los,water,sitting,retreat,returning,post,path,damage,cause"
HEADER = (OLD+",active,blocking,ground,submerged,fire,biteWait,rest,goalX,goalY,goalZ,evading,escape,"
          "support,crystals,version,yaw,pitch,hand,intent,fireTicks,armor,escapePos,navPos,immune,"
          "offhand,oxygen,feet,draw,hook,speed,hooked,lava,sprint,sneak")


def line(t, actor, event="sample", **kw):
    data = dict(tick=t, actor=actor, event=event)
    if event == "sample":
        data.update(x=0,y=80,z=0,hp=20)
    buf = io.StringIO()
    csv.DictWriter(buf,HEADER.split(","),lineterminator="\n").writerow(dict(data,**kw))
    return buf.getvalue()


def legacy(folder):
    rows = [OLD,"0,sample,P,0,80,0,18,,,false,,,,,,,",
            "0,sample,RED,3,80,4,30,true,false,true,false,true,false,true,true,,",
            "0,damage,P,,,,,,,,,,,,,2.0,ENTITY_ATTACK-RED"]
    records = list(csv.DictReader(rows))
    assert all(None not in r.values() and None not in r for r in records)
    s = watch.report(records)
    assert "5.0m" in s and "물림 1" in s and "시야 단절" in s
    path = folder/"old.csv"
    path.write_text("\n".join(rows)+"\n",encoding="utf8")
    view = replay.Round(path).read().payload()
    assert view["lab"]=="GuardLab" and not view["ground"]
    assert view["T"][1][0][:3]==[3,4,80] and view["E"]==[[0,1,0,False,2.0]]
    assert not view["H"] and not view["B"]

    archive = folder/"archive"
    archive.mkdir()
    for ordinal in (1,488):
        (archive/f"round-{ordinal:013}.csv").write_bytes(path.read_bytes())
    (archive/"round-0000000000050.csv").write_text(OLD+"\n0,end,P\n",encoding="utf8")
    library = viewer.Library(archive)
    latest = library.load("live",0,"")
    assert latest["rounds"]==[["0000000000488","제488회"],["0000000000001","제1회"]]
    assert latest["archive"] and not latest["fresh"] and latest["view"]["time"]=="제488회"
    missing = library.load("0000000000050",0,"")
    assert missing["archive"] and "key" not in missing and missing["rounds"]==latest["rounds"]
    first = library.load("0000000000001",99,"","0000000000488")
    assert first["view"]["time"]=="제1회" and first["view"]["T"]==view["T"]
    assert replay.recording_label("old")==""
    assert not replay.archived("1700000000000") and ":" in replay.recording_label("1700000000000")


def check_http_galleries(folder):
    from http.client import HTTPConnection
    from threading import Thread
    with viewer.ThreadingHTTPServer(("127.0.0.1",0),viewer.Handler) as server:
        server.library=viewer.Library(folder)
        worker=Thread(target=server.serve_forever,kwargs=dict(poll_interval=.05),daemon=True)
        worker.start()
        try:
            def request(target,code,**headers):
                client=HTTPConnection(*server.server_address,timeout=5)
                try:
                    client.request('GET',target,headers=headers)
                    response=client.getresponse()
                    data=response.read().decode()
                    assert response.status==code,(target,response.status)
                    return data
                finally:
                    client.close()
            home=request("/",200)
            for url in ("/compare","/owner","/house","/tnt","/impact","/escape","/steps","/edges"):
                assert 'href="'+url+'"' in home
                assert request(url+"?case=escapeBluePop10&tick=32",200)==viewer.page(url)
            request("/edges.html",404)
            request("/edges/../run.py",404)
            request("/steps.html",404)
            request("/steps/../run.py",404)
            request("/escape.html",404)
            request("/escape/../run.py",404)
            request("/run.py",404)
            request("/escape",403,Origin="http://example.invalid")
            assert isinstance(json.loads(request("/view?round=live",200))["rounds"],list)
        finally:
            server.shutdown()
            worker.join(3)
            assert not worker.is_alive()


def details(folder):
    stamp = "1700000001000"
    path = folder/f"round-{stamp}.csv"
    terrain = path.with_suffix(".terrain")
    old_impact,old_escape,old_steps,old_edges=viewer.IMPACT,viewer.ESCAPE,viewer.STEPS,viewer.EDGES
    old_comparison,old_owner,old_wild,old_fuse=viewer.COMPARISON,viewer.OWNER,viewer.WILD,viewer.FUSE
    try:
        viewer.COMPARISON=folder/"comparison.html"
        viewer.OWNER=folder/"owner.html"
        viewer.WILD=folder/"house.html"
        viewer.EDGES=folder/"edges.html"
        assert viewer.page("/edges") is None and 'href="/edges"' not in viewer.page("/")
        viewer.EDGES.write_text('<h1>대나무</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/edges"' in viewer.page("/") and "실시간 관측실" in viewer.page("/edges")
        assert viewer.page("/edges.html") is None and viewer.page("/edges/../run.py") is None
        viewer.STEPS=folder/"steps.html"
        assert viewer.page("/steps") is None and 'href="/steps"' not in viewer.page("/")
        viewer.STEPS.write_text('<h1>좁은 길</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/steps"' in viewer.page("/") and "실시간 관측실" in viewer.page("/steps")
        assert viewer.page("/steps.html") is None and viewer.page("/steps/../run.py") is None
        viewer.ESCAPE=folder/"escape.html"
        assert viewer.page("/escape") is None and 'href="/escape"' not in viewer.page("/")
        viewer.ESCAPE.write_text('<h1>회피</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/escape"' in viewer.page("/") and "실시간 관측실" in viewer.page("/escape")
        assert viewer.page("/escape.html") is None and viewer.page("/escape/../run.py") is None
        viewer.IMPACT=folder/"impact.html"
        assert viewer.page("/impact") is None and 'href="/impact"' not in viewer.page("/")
        viewer.IMPACT.write_text('<h1>폭발</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/impact"' in viewer.page("/") and "실시간 관측실" in viewer.page("/impact")
        assert viewer.page("/impact.html") is None and viewer.page("/impact/../run.py") is None
        viewer.FUSE=folder/"fuse.html"
        assert viewer.page("/tnt") is None and 'href="/tnt"' not in viewer.page("/")
        viewer.FUSE.write_text('<h1>TNT</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/tnt"' in viewer.page("/") and "실시간 관측실" in viewer.page("/tnt")
        assert "직접 공격" in viewer.page("/") and "TNT 반입" in viewer.page("/")
        assert viewer.page("/tnt.html") is None and viewer.page("/tnt/../run.py") is None
        assert viewer.page("/house") is None and 'href="/house"' not in viewer.page("/")
        viewer.WILD.write_text('<h1>야생집</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/house"' in viewer.page("/") and "실시간 관측실" in viewer.page("/house")
        assert viewer.page("/house.html") is None and viewer.page("/house/../run.py") is None
        assert viewer.page("/owner") is None and 'href="/owner"' not in viewer.page("/")
        viewer.OWNER.write_text('<h1>주인</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/owner"' in viewer.page("/") and "실시간 관측실" in viewer.page("/owner")
        assert viewer.page("/owner.html") is None and viewer.page("/owner/../run.py") is None
        assert viewer.page("/compare") is None and 'href="/compare"' not in viewer.page("/")
        viewer.COMPARISON.write_text('<h1>대조</h1><a id="scene"></a>',encoding="utf8")
        assert 'href="/compare"' in viewer.page("/") and '__DATA__' not in viewer.page("/")
        assert '실시간 관측실' in viewer.page("/compare") and '대조' in viewer.page("/compare")
        assert viewer.page("/comparison.html") is None and viewer.page("/compare/../run.py") is None
        check_http_galleries(folder)
    finally:
        viewer.IMPACT,viewer.ESCAPE,viewer.STEPS,viewer.EDGES=old_impact,old_escape,old_steps,old_edges
        viewer.COMPARISON,viewer.OWNER,viewer.WILD,viewer.FUSE=old_comparison,old_owner,old_wild,old_fuse
    lib = viewer.Library(folder)
    assert lib.load("live",0,"")=={"rounds":[]}
    path.write_bytes((HEADER+"\n").encode())
    assert lib.load("live",0,"")["view"] is None
    p = line(0,"P",version="3.35.2",active="SHIELD",blocking="true",
             hand="FISHING_ROD",offhand="SHIELD",oxygen=298,crystals="3|81|4~-6|80|2",
             hook="0.5|81|3",hooked="RED",sprint="true")
    w = line(0,"RED",x=3,z=4,hp=40,armor=7,water="true",los="true",feet="WATER",
             ground="false",evading="true",escape="true",path="false",biteWait=12,
             rest=2,fireTicks=7,escapePos="5.5|80|-2.5",navPos="5.0|80|-2.0")
    with path.open("ab") as dst:
        dst.write((p+w[:-1]).encode())
    terrain.write_bytes("0,block,1,79,2,FROSTED_ICE\n0,action,1,80,2,설치 사암".encode())
    first = lib.load("live",0,"")
    assert first["key"]==stamp and first["view"]["B"]==[[0,1,2,79,"FROSTED_ICE"]]
    assert not first["view"]["U"] and list(first["view"]["T"])==[0]
    with terrain.open("ab") as dst:
        dst.write(b"\n1,block,1,79,2,WATER\n")
    with path.open("ab") as dst:
        dst.write(("\n"+line(0,"P","damage",damage=0,cause="ENTITY_ATTACK-RED")+
                   line(0,"RED","damage",damage=2.1,cause="ENTITY_SWEEP_ATTACK-P")+
                   line(1,"P",version="3.35.2",hand="</script>")+
                   line(1,"RED","damage",damage=6,cause="ENTITY_ATTACK-P")+
                   line(2,"P","damage",damage=4.2,cause="LAVA-other")+
                   line(2,"P","end",cause="패배")).encode())
    second = lib.load("live",0,first["size"],stamp)
    view = second["view"]
    assert view["lab"]=="GuardLab 1.4" and view["R"]=="패배" and len(view["T"][0])==2
    player,wolf = view["T"][0][0],view["T"][1][0]
    assert player[4]==4096+16384 and player[10]==[[3,4,81],[-6,2,80]]
    assert player[13]=="FISHING_ROD" and player[20:22]==["SHIELD",298]
    assert player[24]==[.5,3,81] and player[26]=="RED"
    assert wolf[4]==1+4+256+512 and wolf[5:7]==[12,2] and wolf[15:17]==[7,7]
    assert wolf[17:19]==[[5.5,-2.5,80],[5,-2,80]]
    assert view["C"]==[[0,1,1,True,2,0]]
    assert view["E"]==[[0,0,1,True,2.1],[1,0,1,False,6.0]]
    assert view["H"]==[[2,0,"용암",4.2]] and [0,2,"용암"] in view["A"]
    assert view["U"]==[[0,1,2,80,"설치 사암"]] and len(view["B"])==2
    assert "view" not in lib.load(stamp,0,second["size"],stamp)
    partial = lib.load(stamp,1,first["size"],stamp)["view"]
    assert partial["start"]==1 and partial["T"][1]==[] and len(partial["T"][0])==1
    assert partial["B"]==[[1,1,2,79,"WATER"]] and not partial["U"]
    s = watch.report(list(csv.DictReader([HEADER,p,w])))
    for phrase in ["엔드 수정 2개","낚싯바늘 RED","갑옷 7","발화","경로 없음","물기 대기 12틱"]:
        assert phrase in s,phrase
    dest = folder/"replay.html"
    replay.convert(path,dest)
    html = dest.read_text(encoding="utf8")
    assert "__DATA__" not in html and html.count("</script>")==1
    raw = html.split("const initial=",1)[1].split(";\n",1)[0]
    assert json.loads(raw)["T"]["0"][1][13]=="</script>"
    for part in ('id="layer"','id="scene"','id="seek"','id="map"','id="side"',"reachAt(",
                 "직접 이동 중","가두기 회피","숨 쉴 곳","참나무 울타리 문","몸 너비","빈손"):
        assert part in html
    # Current per-wolf decision from a 1.5 observer. Earlier recordings
    # cannot supply an estimate and must stay readable.
    rich=folder/"detailed.csv"
    extended=HEADER+",blast,blastEnemy,blastSelf,blastAt"
    rich.write_text(extended+"\n"+p.rstrip()+",,,,\n"+
                    w.rstrip()+",PASS,65.166667,20.153,4.5|80|-2.5\n",encoding="utf8")
    more=replay.Round(rich).read().payload()
    assert more["lab"]=="GuardLab 1.5" and more["T"][1][0][27:]==["PASS",65.17,20.15,[4.5,-2.5,80]]
    with rich.open(encoding="utf8") as stream:
        details=watch.report(list(csv.DictReader(stream)))
    assert "폭발 접근 허용" in details and "늑대 20.2" in details
    state=folder/"state.csv"
    state.write_text(extended+",bodyWidth,bodyHeight,observed,observedAt\n"+
            p.rstrip()+",,,,,0.6,1.8,,\n"+w.rstrip()+",,,,,0.6,0.85,SPACE,1.5|80|0.5\n",encoding="utf8")
    state.with_suffix(".terrain").write_text(
            "0,shape,1,80,-1,OAK_FENCE_GATE@0|3750|0|10000|6250|15000\n"+
            "1,shape,1,80,-1,OAK_FENCE_GATE@\n2,block,1,80,-1,AIR\n",encoding="utf8")
    frame=replay.Round(state).read().payload()
    assert frame["lab"]=="GuardLab 1.6" and frame["T"][1][0][31:]==[.6,.85,"SPACE",[1.5,.5,80]]
    assert frame["B"][0][5]==[[0,.375,0,1,.625,1.5]] and frame["B"][1][5]==[] and len(frame["B"][2])==5
    assert not frame["U"]
    with state.open(encoding="utf8") as stream:
        trace=list(csv.DictReader(stream))
        assert "가두기 회피" in watch.report(trace)
        trace[-1]["sitting"]="true"
        assert "가두기 회피 종료" in watch.report(trace)
    assert "flankDepth(w)" in html and "한 틱 수평 이동" in html and "겹침 약" in html
    assert "바닐라 경로 없음" in html and "틈 너비" in html and "발밑 블록 파괴" in html
    assert "다시 앉음" in html and "일어난 지 " in html
    bank=folder/"bank.csv"
    with state.open(encoding="utf8") as stream:
        base=list(csv.reader(stream))
    with bank.open("w",encoding="utf8",newline="") as stream:
        csv.writer(stream).writerows([base[0]+["bankExit"],base[1]+[""],
            base[2][:-2]+["BEND","1.5|80|0.5","5.5|80.5|15.5"]])
    frame=replay.Round(bank).read().payload()
    assert frame["lab"]=="GuardLab 1.7" and frame["T"][1][0][33:]==["BEND",[1.5,.5,80],[5.5,15.5,80.5]]
    with bank.open(encoding="utf8") as stream:
        assert "수면 우회" in watch.report(list(csv.DictReader(stream)))
    water=folder/"current.csv"
    with bank.open(encoding="utf8") as stream:
        rows=list(csv.reader(stream))
    with water.open("w",encoding="utf8",newline="") as stream:
        csv.writer(stream).writerows([rows[0]+["fluid"],rows[1]+[""],rows[2]+["WATER|3|79|556|0|-1000|0"]])
    water.with_suffix(".terrain").write_text(
        "0,fluid,1,79,-2,WATER@3\n1,fluid,1,79,-2,WATER@0\n"
        "1,primed,2.125,80.0,-1.5,11|60\n1,primed,1.5,80.2,-1.206,15|10\n"
        "1,action,1,80,-1,회복 RED 16.0 EATING\n2,block,1,79,-2,AIR\n",encoding="utf8")
    recorded=replay.Round(water).read()
    frame=recorded.payload()
    assert frame["lab"]=="GuardLab 1.8" and frame["T"][1][0][36]==["WATER",3,79,.556,0,-1,0]
    assert frame["Q"]==[[1,2.125,-1.5,80,11,60],[1,1.5,-1.206,80.2,15,10]]
    assert frame["B"]==[[0,1,-2,79,"WATER",None,3],[1,1,-2,79,"WATER",None,0],[2,1,-2,79,"AIR"]]
    assert len(frame["U"])==1 and not frame["E"] and not frame["H"]
    assert not recorded.payload(2)["Q"] and not recorded.payload(2)["U"]
    assert "fluidName" in html and "점화된 TNT" in html and "회복 요청" in html
    with water.open(encoding="utf8") as stream:
        trace=list(csv.DictReader(stream))
    assert "표면 Y 79.56" in watch.report(trace) and "흐름 XYZ" in watch.report(trace)
    assert watch.fluid({"fluid":"BAD|0"})=="" and watch.fluid({})==""
    assert frame["mode"]=="" and len(frame["T"][1][0])==37
    owner=folder/"owned.csv"
    with water.open(encoding="utf8") as stream:
        header,me,dog=list(csv.reader(stream))
    with owner.open("w",encoding="utf8",newline="") as stream:
        out=csv.writer(stream)
        out.writerow(header+["mode","seatOrder"])
        for t,flag in enumerate(["true","false",""]):
            out.writerow([t]+me[1:]+["OWNER",""])
            out.writerow([t]+dog[1:]+["",flag])
    clip=replay.Round(owner).read()
    sample=clip.payload()
    assert sample["lab"]=="GuardLab 1.9" and sample["mode"]=="OWNER"
    assert sample["T"][1][0][37] is True and sample["T"][1][1][37] is False
    assert len(sample["T"][1][2])==37 and clip.payload(1)["mode"]=="OWNER"
    with owner.open(encoding="utf8") as stream:
        owned=list(csv.DictReader(stream))
    assert "주인 관찰" in watch.report(owned) and "앉기 지시" not in watch.report(owned)
    assert "앉기 지시 켜짐" in watch.report(owned[:2]) and "앉기 지시 꺼짐" in watch.report(owned[:4])
    assert "실제 자세" in html and "앉기 지시" in html
    wild=folder/"wild.csv"
    with wild.open("w",encoding="utf8",newline="") as stream:
        writer=csv.DictWriter(stream,[*owned[0],"reputation","response"])
        writer.writeheader()
        for row in owned:
            if row["actor"]=="P":row=dict(row,mode="WILD",reputation="-4",response="NUDGE_OPEN")
            writer.writerow(row)
    wild.with_suffix(".terrain").write_text("0,cube,26.25,67,11.5,99|EXISTING|TNT|4|1.25|1.01\n",encoding="utf8")
    sample=replay.Round(wild).read().payload()
    assert sample["mode"]=="WILD" and sample["T"][0][0][38:]==[-4,"NUDGE_OPEN"]
    assert sample["S"]==[[0,26.25,11.5,67.0,99,"EXISTING","TNT",4,1.25,1.01]]
    with wild.open(encoding="utf8") as stream:
        assert "평판 -4" in watch.report(list(csv.DictReader(stream)))
    assert "야생집" in html and "유황 큐브" in html
    # A resident missing at the start or in unloaded chunks has no pose in
    # those frames. Never interpolate it or report a death without an event.
    gap=folder/"gap.csv"
    with gap.open("w",encoding="utf8",newline="") as stream:
        writer=csv.DictWriter(stream,[*owned[0],"reputation","response","postAt","alertLeft","foe","otherTarget","trialStart"])
        writer.writeheader()
        for t in range(36):
            writer.writerow(dict(owned[0],tick=t,mode="WILD",reputation=0,response="CALM",trialStart="RESET"))
            if t in (2,3,4,14,24,28,35):
                writer.writerow(dict(owned[1],tick=t,postAt="25.5|67|12.5",alertLeft=10,foe="false",otherTarget="ZOMBIE"))
    result=replay.Round(gap).read()
    view=result.payload()
    assert view["lab"]=="GuardLab 1.9.2" and view["trialStart"]=="RESET" and len(view["T"][1])==36
    assert view["T"][1][:2]==[None,None] and view["T"][1][5:14]==[None]*9
    assert view["T"][1][14][40:]==[[25.5,12.5,67],10,False,"ZOMBIE"] and result.payload(12)["T"][1][2]==view["T"][1][14]
    assert not view["E"] and not view["C"] and not view["A"]
    for code,label in (("SHELF","얕은 물 탈출"),("HEAT","용암 옆 이탈"),("GAP","좁은 틈 통과"),("EDGE","턱 안쪽 복귀")):
        step=folder/(code+".csv")
        trace[-1].update(observed=code,observedAt="2.5|79|3.5",
                         bankExit="2.5|79|3.5" if code=="SHELF" else "")
        with step.open("w",encoding="utf8",newline="") as stream:
            writer=csv.DictWriter(stream,trace[0].keys())
            writer.writeheader()
            writer.writerows(trace)
        data=replay.Round(step).read().payload()
        assert data["T"][1][0][33:35]==[code,[2.5,3.5,79]]
        assert label in html and label in watch.report(trace) and "2.50 / 79.00 / 3.50" in watch.report(trace)
    with path.with_suffix(".terrain").open("a",encoding="utf8") as part:
        part.write("1,primed,4.5,80.0,2.5,197|37\n")
    late=lib.load(stamp,0,second["size"],stamp)
    assert late["view"]["Q"][-1]==[1,4.5,2.5,80,197,37]
    newer = folder/"round-1700000002000.csv"
    newer.write_bytes(path.read_bytes())
    switch = lib.load("live",1,second["size"],stamp)
    assert switch["key"]=="1700000002000" and switch["view"]["start"]==0
    assert len(switch["rounds"])==2 and not switch["view"]["B"]
    # Change from a pre-grass round to a diamond round while following live.
    # Air, dive control and the moment the head goes underwater are distinct.
    import jumps
    import pressure
    kit=folder/"round-1700000003000.csv"
    fields=[*owned[0],"reputation","response","postAt","alertLeft","foe","otherTarget",
            "trialStart","instrument","loadout","diveActive"]
    with kit.open("w",encoding="utf8",newline="") as stream:
        writer=csv.DictWriter(stream,fields)
        writer.writeheader()
        for t in range(3):
            writer.writerow(dict(owned[0],tick=t,mode="DUEL",version="3.35.19",instrument="1.9.7"))
            if t==0:
                writer.writerow(dict(tick=t,event="jump",actor="RED",cause="JUMP",x=3,y=80,z=4))
            writer.writerow(dict(owned[1],tick=t,loadout="diamond_bite",diveActive=str(t>0).lower(),
                                 water=str(t>0).lower(),submerged=str(t==2).lower(),oxygen=300-t,
                                 support="GRASS_BLOCK" if t==0 else "WATER"))
            if t:
                cause="THORNS-RED" if t==1 else "ENTITY_ATTACK-RED"
                writer.writerow(dict(tick=t,event="damage",actor="P",cause=cause,damage=2))
    live=lib.load("live",1,switch["size"],switch["key"])
    data=live["view"]
    assert data["start"]==0 and data["version"]=="3.35.19" and data["lab"]=="GuardLab 1.9.7"
    red=data["T"][1]
    assert red[0][8]=="GRASS_BLOCK" and red[2][21]==298
    assert [r[4] & 2049 for r in red]==[0,1,2049]
    assert data["E"]==[[2,1,0,False,2]] and data["H"]==[[1,0,"가시 반사",2]]
    rows=list(pressure.complete(kit))
    swimming=next(r for r in rows if r["actor"]=="RED" and r["tick"]=="1" and r["event"]=="sample")
    assert swimming["loadout"]=="diamond_bite" and swimming["diveActive"]=="true"
    assert "물림 1" in watch.report(rows) and pressure.analyse(kit)["wolves"]["RED"]["bites"]==1
    instrument, flights=jumps.read(rows)
    assert instrument=="1.9.7" and len(flights)==1 and flights[0]["state"]=="fluid"
    updated=folder/"round-1700000004000.csv"
    updated.write_text(kit.read_text(encoding="utf8").replace("1.9.7","1.9.8").replace("3.35.19","3.35.20"),
                       encoding="utf8")
    current=lib.load("live",0,"")["view"]
    assert current["lab"]=="GuardLab 1.9.8" and current["version"]=="3.35.20"
    assert current["E"]==data["E"] and current["H"]==data["H"]
    w=pressure.analyse(updated)["wolves"]["RED"]
    assert w["bites"]==w["thorns"]==1
    latest=folder/"round-1700000005000.csv"
    latest.write_text(updated.read_text(encoding="utf8").replace("1.9.8","1.10.0").replace("3.35.20","3.49.7"),
                      encoding="utf8")
    fresh=lib.load("live",0,"")["view"]
    assert fresh["lab"]=="GuardLab 1.10.0" and fresh["version"]=="3.49.7"
    assert fresh["E"]==data["E"] and fresh["H"]==data["H"]
    learned=folder/"round-1700000006000.csv"
    learned.write_text(latest.read_text(encoding="utf8").replace("1.10.0","1.11.0")
                       .replace("3.49.7","3.50.0").replace("diamond_bite","rush_learn_diamond_bite"),
                       encoding="utf8")
    with learned.open(encoding="utf8",newline="") as f:
        samples=list(csv.DictReader(f))
    fields=list(dict.fromkeys([*samples[0],"bodyWidth","bodyHeight","yaw","los"]))
    with learned.open("w",encoding="utf8",newline="") as f:
        w=csv.DictWriter(f,fields)
        w.writeheader()
        for sample in samples:
            if sample["event"]=="sample":
                sample.update(bodyWidth=".6",bodyHeight="1.8" if sample["actor"]=="P" else ".85",
                              yaw="0",los="true")
            w.writerow(sample)
    final=lib.load("live",0,"")["view"]
    assert final["lab"]=="GuardLab 1.11.0" and final["version"]=="3.50.0"
    assert final["E"]==data["E"] and final["H"]==data["H"]
    assert final["footwork"]=="learn" and fresh["footwork"]==""
    single=pressure.analyse(learned)
    assert single["wolves"]["RED"]["rush"]["learned"] and "formation" not in single
    group=folder/"group-test.csv"
    fields=list(dict.fromkeys([*fields, "mode", "sitting", "target", "coatWet", "shaking"]))
    with group.open("w", encoding="utf8",newline="") as f:
        w=csv.DictWriter(f,fields)
        w.writeheader()
        common=dict(event="sample",x=0,y=80,z=0,yaw=0,bodyWidth=.6,los="true",mode="DUEL")
        # One crowd of three, then a split, an uncovered tick, a covered
        # tick, a missing teammate and a packet with no matching player.
        for tick,coords in enumerate([[.3,.4,.7],[-1,1],[2.1,6.0],[2.1,-1.2],[2.2]]):
            w.writerow(dict(common,tick=tick,actor="P",bodyHeight=1.8))
            for name,z in zip(["RED","BLUE","GREEN"],coords):
                w.writerow(dict(common,tick=tick,actor=name,z=z,bodyHeight=.85,
                                loadout="rush_learn_normal",target="true",sitting="false",
                                coatWet="true",shaking="true" if tick!=2 else "false"))
        w.writerow(dict(common,tick=6,actor="BLUE",z=.8,bodyHeight=.85))
    observed=pressure.analyse(group)
    assert observed["formation"]==dict(ticks=4,opposite=1,pairs=3,crowded=1,
                                       supported=1,uncovered=1), observed
    assert "앞뒤 동시 접촉 1틱" in pressure.show(observed)
    assert observed["wolves"]["RED"]["shake"]==dict(ticks=4,intervals=2,moving=2,
                                                     travel=1.4,longest=0)
    assert "formation" not in pressure.analyse(group,lo=4)
    assert pressure.analyse(group,hi=1)["formation"]["ticks"]==2
    raid=folder/"round-1700000007000.csv"
    fields=["tick","event","actor","x","y","z","hp","damage","cause","yaw","mode","instrument","version","loadout"]
    def rows(ticks,at=0):
        for tick in range(at,ticks):
            for name in ("P","RED"):
                yield dict(tick=tick,event="sample",actor=name,x=0,y=80,z=0,hp=20,mode="RAID" if name=="P" else "",
                           instrument="1.13.0" if name=="P" else "",version="3.61.0")
            if 2<=tick<6:
                yield dict(tick=tick,event="raider",actor="R1",x=9-tick,y=80,z=1,hp=20-tick,yaw=90,version="3.61.0",loadout="diamond")
            if tick==4:
                for actor,cause in (("R1","ENTITY_ATTACK-RED"),("P","ENTITY_ATTACK-R1"),("R1","FALL-other"),("R1","ENTITY_ATTACK-P")):
                    yield dict(tick=tick,event="damage",actor=actor,damage=2,cause=cause)
    with raid.open("w",encoding="utf8",newline="") as f:
        w=csv.DictWriter(f,fields)
        w.writeheader()
        w.writerows(rows(5))
    raid.with_suffix(".terrain").write_text("0,site,320,51,0,NATURE@31\n0,block,320,63,0,GRASS_BLOCK\n",encoding="utf8")
    seen=lib.load("live",0,"")
    live=seen["view"]
    assert live["site"]==[320,0,31] and live["B"]==[[0,320,0,63,"GRASS_BLOCK"]]
    assert live["mode"]=="RAID" and live["lab"]=="GuardLab 1.13.0" and not live["E"] and not live["H"]
    assert live["X"]["R1"][0]==[2,7,1,80,18,90] and len(live["X"]["R1"])==3
    assert live["Y"]==[[4,1,"R1",False,2,None],[4,"R1",0,False,2,None],[4,None,"R1",False,2,"낙하"],[4,0,"R1",False,2,None]]
    with raid.open("a",encoding="utf8",newline="") as f:
        csv.DictWriter(f,fields).writerows(rows(20,5))
    later=lib.load("live",5,seen["size"],seen["key"])["view"]
    assert later["start"]==5 and later["X"]=={"R1":[[5,4,1,80,15,90]]} and not later["Y"]
    assert later["site"]==[320,0,31] and any(h[2]=="습격자 1 등장 · 다이아" for h in later["A"]) and any(h[2]=="습격자 1 마지막 모습" for h in later["A"])
    page=Path(__file__).with_name("replay.template.html").read_text(encoding="utf8")
    assert "'GuardLab 1.15.0'].includes(rec.lab)" in page and "rec.mode==='WILD'||rec.site)return;" in page and "rec.footwork==='learn'" in page

    # Every rule that TrailFang can name needs a Korean name and a reason in the page.
    source=Path(__file__).resolve().parents[2]/"src/main/java/dev/trailfang/Motive.java"
    if source.exists():
        body=re.sub(r"//.*","",source.read_text(encoding="utf8").split("enum Why {",1)[1].split("}",1)[0])
        named=set(re.findall(r"[A-Z_]+",body))
        table,waits=(page.split(f"const {k}={{",1)[1].split("};",1)[0] for k in ("rules","pauses"))
        shown=set(re.findall(r"\b([A-Z_]+):\[",table+waits))
        assert named==shown, named^shown
    decided=folder/"round-1700000008000.csv"
    fields=[*fields,"hand","rule","ruleTicks","pause","maxHp","quarry","biteReach","charge"]
    with decided.open("w",encoding="utf8",newline="") as f:
        w=csv.DictWriter(f,fields)
        w.writeheader()
        common=dict(tick=0,x=0,y=80,z=0,hp=20,version="3.64.0")
        w.writerow(dict(common,event="sample",actor="P",mode="RAID",instrument="1.14.0",maxHp=20,charge=.5))
        w.writerow(dict(common,event="sample",actor="RED",rule="WARD",ruleTicks=7,pause="ANGLE",maxHp=40,quarry="R1",biteReach=1.9))
        w.writerow(dict(common,event="raider",actor="R1",hand="IRON_AXE",cause="PUSH-OWNER",charge=.25,yaw=0))
    view=lib.load("live",0,"")["view"]
    assert view["lab"]=="GuardLab 1.14.0" and len(view["T"][0][0])==51 and view["T"][0][0][50]==.5
    assert view["T"][1][0][44:]==["WARD",7,"ANGLE",40,"R1",1.9]
    assert view["X"]["R1"]==[[0,0,0,80,20,0,"IRON_AXE","PUSH-OWNER",.25]]

    # Optional tail columns must not change offsets in existing recordings.
    expanded=folder/"round-1700000009000.csv"
    fields += "combatState,routeState,entryMove,entryAge,biteAction,biteAge,targetGap,targetSight,targetHp,targetImmune,targetAim,closingSpeed,ownerGap,quarryPos,defenseMove,defenseAge,spearSpeed,spearBonus,spearRoom,chargeAim,chargeFocus,chargeType,chargeAlignment".split(",")
    with expanded.open("w",encoding="utf8",newline="") as f:
        writer=csv.DictWriter(f,fields)
        writer.writeheader()
        common=dict(tick=0,x=0,y=80,z=0,hp=20,version="3.82.0",event="sample")
        writer.writerow(dict(common,actor="P",mode="OWNER",instrument="1.15.0",maxHp=20,charge=.75))
        sight=dict(common,actor="RED",maxHp=40,quarry="HUSK",biteReach=1.9,combatState="URGENT",
                   routeState="PATH",entryMove="CONTACT",entryAge=1,biteAction="PASS",biteAge=0,targetGap=1.701,
                   targetSight="false",targetHp=12,targetImmune=0,targetAim="OWNER",closingSpeed=-.183,ownerGap=4,
                   quarryPos="1.7|80|-0.04",defenseMove="RETURNING",defenseAge=2)
        writer.writerow(sight)
        spear=dict(sight,tick=1,quarry="PIGLIN",defenseMove="INSIDE",defenseAge=0,
                   spearSpeed="7.52",spearBonus="5",spearRoom=".11")
        writer.writerow(spear)
        writer.writerow(dict(common, actor="RED", event="mobBite", damage=3.936, cause="HUSK", quarry="HUSK",
                             targetGap=1.8598, biteReach=1.9, targetSight="true", quarryPos="1.8598|80|0"))
    snapshot=lib.load("live",0,"")["view"]
    assert snapshot["M"] == [[0, 1, "HUSK", 3.94]]
    assert snapshot["J"] == [[0, 1, "HUSK", 1.86, 1.9, True, 3.94, [0,0,80], [1.86,0,80]]]
    assert snapshot["lab"]=="GuardLab 1.15.0" and snapshot["T"][0][0][50:]==[.75]
    assert snapshot["T"][1][0][51:]==["URGENT","PATH","CONTACT",1,"PASS",0,1.701,False,12,0,"OWNER",-.183,4,[1.7,-.04,80],"RETURNING",2]
    note=watch.decision(sight)
    assert "표적 시야 막힘" in note and "공격권 양보" in note and "거리 1.70 / 1.90칸" in note
    assert "이전 상대 경계(2틱 전)" in note
    for code, label in watch.PACK_RULES.items():
        assert code + ":[" in page and label in page
        for row in (dict(sight, rule=code, ruleTicks="8"), dict(rule=code, ruleTicks="8")):
            summary = watch.decision(row)
            assert code in summary and label in summary and "8틱 경과" in summary
    assert "FUTURE_ORDER" in watch.decision(dict(sight, rule="FUTURE_ORDER"))
    assert snapshot["T"][1][1][65:]==["INSIDE",0,7.52,5,.11]
    matching = watch.decision(dict(spear,defenseMove="RUN_WITH",chargeAim="PACK",chargeFocus="OTHER"))
    assert "돌진 표적 동료" in matching and "다른 상대와 교전 중" in matching
    note=watch.decision(spear)
    for code,label in (("FLANK","창 옆으로 접근"),("PRESS","물러나는 피글린에 붙기"),
                       ("RUN_WITH","창과 나란히 달리기"),("DROP","낙하하는 창 피하기"),
                       ("OPENING","창을 내린 틈에 옆으로 붙기")):
        assert label in watch.decision(dict(spear,defenseMove=code))
        assert code in page and label in page
    assert "창끝 안쪽 유지" in note and "7.5칸/초" in note and "예상 추가 피해 5" in note and "안쪽 약 0.11칸" in note
    assert not watch.decision(common)
    assert 'id="intelKind"' in page and 'id="intelChart"' in page
    if source.exists():
        observation=source.with_name("CombatObservation.java").read_text(encoding="utf8")
        for enum in ("Move", "Bite", "Defense"):
            body=observation.split("enum "+enum+" {",1)[1].split(";",1)[0]
            for key in re.findall(r'\b([A-Z_]+)\("',body):
                assert key+":" in page, key


if __name__=="__main__":
    with TemporaryDirectory() as tmp:
        legacy(Path(tmp))
        details(Path(tmp))
    print("GuardLab PASS: legacy, partial frames, gear, flags, terrain, action, damage, movement, fluid, primed TNT, healing, owner order and pose, house reputation, house link, TNT comparison, missing residents, reset mode, raiders, nature arena, cube tracking, playback, late terrain, round switch, diamond, thorns, submersion")
