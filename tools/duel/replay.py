"""Compile GuardLab observations for a standalone HTML file or a local live view."""
import csv
import json
import re
import sys
from datetime import datetime
from pathlib import Path

NAMES = ("P","RED","BLUE","YELLOW","GREEN")
LABELS = ("나","빨강","파랑","노랑","초록")
RAIDER = re.compile("R[1-9]")
REASONS = {"ENTITY_EXPLOSION":"폭발", "BLOCK_EXPLOSION":"블록 폭발", "FALL":"낙하",
           "FIRE_TICK":"화상", "FIRE":"불", "LAVA":"용암", "DROWNING":"익사",
           "THORNS":"가시 반사","CONTACT":"접촉","PROJECTILE":"투사체", "SUFFOCATION":"질식", "VOID":"공허"}
FLAGS = ("water","target","los","sitting","retreat","returning","post","path",
         "evading","escape","ground","submerged","blocking","lava","sprint","sneak")
TEMPLATE = Path(__file__).with_name("replay.template.html")


def fluid(value):
    if not value:
        return None
    kind,level,y,height,dx,dz,dy=value.split("|")
    return [kind,int(level),int(y),*[int(v)/1000 for v in (height,dx,dz,dy)]]


def vector(row, keys):
    return [round(float(row[k]),3) for k in keys] if row.get(keys[0]) else None


def number(row, k):
    return round(float(row[k]),2) if row.get(k) else None


def precise(row, key):
    return round(float(row[key]), 3) if row.get(key) else None


def coords(s):
    if not s:
        return None
    x, y, z = map(float,s.split("|"))
    return [round(x,2),round(z,2),round(y,2)]


def archived(stamp):
    # Published recordings have fixed-width ordinals in place of wall-clock IDs.
    return len(stamp)==13 and stamp.startswith("0000000") and stamp.isdecimal()


def recording_label(stamp):
    if archived(stamp):
        return f"제{int(stamp)}회"
    if re.fullmatch(r"\d{13}",stamp):
        return datetime.fromtimestamp(int(stamp)/1000).strftime("%m/%d %H:%M:%S")
    return ""


class Round:
    """Read only newline-terminated rows. The writer can be in mid-tick."""
    def __init__(self, path):
        self.path = path
        self.offset = self.map_offset = 0
        self.header = None
        self.tracks = {}
        self.events, self.hazards, self.blocks, self.actions = [], [], [], []
        self.mob_bites = []
        self.impacts = []
        self.primed = []
        self.outs = {}
        self.raiders, self.raids, self.gems = {}, [], set()
        self.cubes = []
        self.site = None
        self.result = self.version = self.mode = self.footwork = ""
        self.stamp = path.stem.removeprefix("round-")
        self.time = recording_label(self.stamp)
        self.lab = "GuardLab"

    def _record(self, row):
        if row["event"] == "end":
            self.result = row["cause"]
            return
        if row["event"] == "raider":
            if row.get("loadout")=="diamond":
                self.gems.add(row["actor"])
            seen=[int(row["tick"]),*vector(row,("x","z","y","hp")),number(row,"yaw"),
                  row.get("hand") or None,row.get("cause") or None,number(row,"charge")]
            while len(seen)>6 and seen[-1] is None:
                seen.pop()
            self.raiders.setdefault(row["actor"],[]).append(seen)
            return
        if row["event"] in ("damage", "mobBite") and row.get("targetGap") and float(row["damage"]) > 0:
            source = row["actor"] if row["event"] == "mobBite" else row["cause"].rsplit("-", 1)[-1]
            if source in NAMES[1:]:
                self.impacts.append([int(row["tick"]), NAMES.index(source), row.get("quarry") or None,
                                     precise(row,"targetGap"), precise(row,"biteReach"),
                                     {"true":True,"false":False}.get(row.get("targetSight")),
                                     number(row,"damage"), vector(row,("x","z","y")) if row.get("x") else None,
                                     coords(row.get("quarryPos"))])
        if row["event"] == "damage":
            # Blows from or on an attacker of the owner stay apart from the duel score.
            cause, attacker = row["cause"].rsplit("-",1)
            if RAIDER.fullmatch(row["actor"]) or RAIDER.fullmatch(attacker):
                side=[NAMES.index(k) if k in NAMES else k if RAIDER.fullmatch(k) else None for k in (attacker,row["actor"])]
                val=float(row["damage"])
                if val>0 and side[1] is not None:
                    self.raids.append([int(row["tick"]),*side,cause=="ENTITY_SWEEP_ATTACK",round(val,2),
                                       None if side[0] is not None else REASONS.get(cause,cause)])
                return
        t, actor = int(row["tick"]), NAMES.index(row["actor"])
        if row["event"] == "mobBite":
            if actor and float(row["damage"]) > 0:
                self.mob_bites.append([t, actor, row["cause"], number(row,"damage")])
            return
        if row["event"] == "ringout":
            if actor and row.get("cause")=="BELOW_ARENA":
                self.outs[actor]=t
            return
        if row["event"] == "damage":
            cause, attacker = row["cause"].rsplit("-", 1)
            val = float(row["damage"])
            if val <= 0:
                return
            if attacker in NAMES and cause in ("ENTITY_ATTACK","ENTITY_SWEEP_ATTACK"):
                self.events.append([t,NAMES.index(attacker),actor,cause=="ENTITY_SWEEP_ATTACK",round(val,2)])
            else:
                label=REASONS.get(cause,cause)
                if cause == "ENTITY_ATTACK" and attacker != "other" and attacker not in NAMES:
                    label = attacker
                if attacker=="SULFUR_CUBE":
                    label="유황 큐브 "+label
                self.hazards.append([t,actor,label,round(val,2)])
            return
        if row["event"] != "sample":
            return
        if not actor and row.get("mode") in ("DUEL","NEUTRAL","OWNER","WILD","RAID"):
            self.mode = row["mode"]
        if not actor and row.get("trialStart") in ("RESET","WATCH"):
            self.trial_start=row["trialStart"]
        if not actor and row.get("instrument") in ("1.9.3","1.9.4","1.9.5","1.9.6","1.9.7","1.9.8","1.9.9","1.10.0","1.11.0","1.12.0","1.13.0","1.14.0","1.15.0","1.16.0","1.17.0","1.18.0"):
            self.lab = "GuardLab "+row["instrument"]
        if actor and (row.get("loadout") or "").startswith("rush_"):
            self.footwork = "learn" if row["loadout"].startswith("rush_learn_") else "rush"
        if not actor and row.get("version"):
            self.version = row["version"]
        track = self.tracks.setdefault(actor, [])
        if actor and self.mode in ("WILD","RAID") and len(track) < t < len(self.tracks.get(0,())):
            # Reloads and late arrivals have no measured pose in the gap.
            track.extend([None] * (t-len(track)))
        if t != len(track):
            raise ValueError(f"Missing sample {actor} at {len(track)}")
        flags = sum((row.get(k) == "true") << i for i,k in enumerate(FLAGS))
        details = [number(row,"biteWait"),number(row,"rest"),
                   vector(row,("goalX","goalZ","goalY")),row.get("support") or None,
                   row.get("active") if row.get("active") != "-" else None,
                   [coords(c) for c in row["crystals"].split("~")] if row.get("crystals") else None,
                   number(row,"yaw"),number(row,"pitch"),row.get("hand") or None,row.get("intent") or None,
                   number(row,"fireTicks" if row.get("fireTicks") else "fire"),number(row,"armor"),coords(row.get("escapePos")),
                   coords(row.get("navPos")),number(row,"immune"),row.get("offhand") or None,
                   number(row,"oxygen"),row.get("feet") or None,number(row,"draw"),
                   coords(row.get("hook")),number(row,"speed"),row.get("hooked") or None,
                   row.get("blast") or None,number(row,"blastEnemy"),number(row,"blastSelf"),coords(row.get("blastAt")),
                   number(row,"bodyWidth"),number(row,"bodyHeight"),row.get("observed") or None,coords(row.get("observedAt")),
                   coords(row.get("bankExit")),fluid(row.get("fluid")),
                   {"true":True,"false":False}.get(row.get("seatOrder")),
                   number(row,"reputation"),row.get("response") or None,
                   coords(row.get("postAt")),number(row,"alertLeft"),
                   {"true":True,"false":False}.get(row.get("foe")),row.get("otherTarget") or None,
                   row.get("rule") or None,number(row,"ruleTicks"),row.get("pause") or None,number(row,"maxHp"),
                   row.get("quarry") or None,number(row,"biteReach"),number(row,"charge"),
                   row.get("combatState") or None,row.get("routeState") or None,
                   row.get("entryMove") or None,number(row,"entryAge"),
                   row.get("biteAction") or None,number(row,"biteAge"),precise(row,"targetGap"),
                   {"true":True,"false":False}.get(row.get("targetSight")),number(row,"targetHp"),
                   number(row,"targetImmune"),row.get("targetAim") or None,precise(row,"closingSpeed"),
                   number(row,"ownerGap"),coords(row.get("quarryPos")),
                   row.get("defenseMove") or None,number(row,"defenseAge"),
                   precise(row,"spearSpeed"),number(row,"spearBonus"),precise(row,"spearRoom"),
                   row.get("chargeAim") or None,row.get("chargeFocus") or None,
                   row.get("chargeType") or None,precise(row,"chargeAlignment")]
        while details and details[-1] is None:
            details.pop()
        track.append(vector(row,("x","z","y","hp")) + [flags] + details)

    @staticmethod
    def _chunk(path, offset):
        with path.open("rb") as f:
            f.seek(offset)
            raw = f.read()
        end = raw.rfind(b"\n")+1
        return offset+end, csv.reader(raw[:end].decode("utf-8-sig").splitlines())

    def read(self):
        offset, rows = self._chunk(self.path,self.offset)
        if not self.header:
            self.header = next(rows,None)
            if not self.header:
                return self
            if "trialStart" in self.header:
                self.lab = "GuardLab 1.9.2"
            elif "postAt" in self.header:
                self.lab = "GuardLab 1.9.1"
            elif "seatOrder" in self.header:
                self.lab = "GuardLab 1.9"
            elif "fluid" in self.header:
                self.lab = "GuardLab 1.8"
            elif "bankExit" in self.header:
                self.lab = "GuardLab 1.7"
            elif "bodyWidth" in self.header:
                self.lab = "GuardLab 1.6"
            elif "blast" in self.header:
                self.lab = "GuardLab 1.5"
            elif "hand" in self.header:
                self.lab = "GuardLab 1.4"
            elif "version" in self.header:
                self.lab = "GuardLab 1.3"
            elif "goalX" in self.header:
                self.lab = "GuardLab 1.2"
        for values in rows:
            self._record(dict(zip(self.header,values)))
        self.offset = offset
        terrain = self.path.with_suffix(".terrain")
        if terrain.is_file():
            offset, rows = self._chunk(terrain,self.map_offset)
            for t,k,x,y,z,what in rows:
                if k=="site":
                    # A piece of the wilderness instead of the flat arena: its middle and half its width.
                    self.site=[int(x),int(z),int(what.partition("@")[2])]
                    continue
                if k=="cube":
                    cid,source,item,fuse,width,height=what.split("|")
                    self.cubes.append([int(t),float(x),float(z),float(y),int(cid),source,item,int(fuse),float(width),float(height)])
                    continue
                if k=="primed":
                    number_id, fuse = what.split("|")
                    self.primed.append([int(t),float(x),float(z),float(y),int(number_id),int(fuse)])
                    continue
                item = [int(t),int(x),int(z),int(y),what]
                if k=="fluid":
                    material, level = what.split("@")
                    item[-1] = material
                    item.extend((None,int(level)))
                    self.blocks.append(item)
                    continue
                if k=="shape":
                    material, _, raw = what.partition("@")
                    item[-1] = material
                    item.append([[int(n)/10000 for n in box.split("|")] for box in raw.split("~") if box])
                    self.blocks.append(item)
                else:
                    (self.blocks if k=="block" else self.actions).append(item)
            self.map_offset = offset
        return self

    def payload(self, start=0):
        tracks = self.tracks
        if not tracks.get(0):
            return None
        clips,highlights = scenes(tracks,self.events,self.hazards)
        for k,t in self.outs.items():
            highlights.append([max(0,t-20),t,LABELS[k]+" 링아웃 · "+str(t)+"틱"])
        for k,seen in self.raiders.items():
            highlights.append([seen[0][0],seen[0][0]+60,"습격자 "+k[1:]+(" 등장 · 다이아" if k in self.gems else " 등장")])
            if self.result or seen[-1][0]<len(tracks[0])-2:
                highlights.append([max(0,seen[-1][0]-60),seen[-1][0],"습격자 "+k[1:]+" 마지막 모습"])
        if self.outs or self.raiders:highlights.sort(key=lambda h:h[0])
        # Replace the recent overlap on each refresh to include a late terrain flush.
        def tail(items):
            return [v for v in items if v[0]>=start] if start else items
        raid=dict(X={k:tail(v) for k,v in self.raiders.items()},Y=tail(self.raids)) if self.mode=="RAID" else {}
        return dict(raid,T={k:v[start:] for k,v in tracks.items()},E=tail(self.events),C=clips,
                    H=tail(self.hazards),M=tail(self.mob_bites),J=tail(self.impacts),A=highlights,outs=dict(self.outs),R=self.result,version=self.version,
                    B=tail(self.blocks),U=tail(self.actions),Q=tail(self.primed),S=tail(self.cubes),stamp=self.stamp,time=self.time,
                    lab=self.lab,mode=self.mode,site=self.site,footwork=self.footwork,trialStart=getattr(self,"trial_start",None),start=start,ground="ground" in self.header)


def scenes(tracks,events,hazards):
    # If a death ends a match before tick-end sampling, only show measured positions.
    clips = []
    for actor, track in tracks.items():
        if not actor:
            continue
        end = len(track)
        if end >= len(tracks[0]) or not any(t == end and dst == actor for t,_,dst,*_ in events):
            continue
        start = end
        while start and track[start-1] and track[start-1][4] & 1:
            start -= 1
        wet = start < end
        if not wet:
            start = max(0, end-200)
        hits = sum(start <= t <= end and src == 0 and dst == actor for t,src,dst,*_ in events)
        bites = sum(start <= t <= end and src == actor and dst == 0 for t,src,dst,*_ in events)
        clips.append([start,end,actor,wet,hits,bites])
    # Player damage can end the round before the last tick is sampled.
    # Keep damage timestamps and measured positions separate.
    highlights = []
    labels = LABELS
    for actor, track in tracks.items():
        if actor == 0:
            continue
        wet_since = None
        for t, point in enumerate(track):
            if point is None:
                wet_since = None
            elif point[4] & 1:
                if wet_since is None:
                    wet_since = t
            elif wet_since is not None:
                bites = sum(wet_since <= u < t and src == actor and dst == 0 for u,src,dst,*_ in events)
                if t-wet_since >= 40 and bites:
                    highlights.append([wet_since,t,f"{labels[actor]} 입수 후 물기 {bites}회 · 물 밖으로"])
                wet_since = None
    for t,actor,reason,amount in hazards:
        if (actor == 0 and t >= len(tracks[0])) or reason in ("폭발","블록 폭발","낙하") and amount >= 4:
            if not highlights or highlights[-1][1] != t:
                highlights.append([max(0,t-60),t,reason])
    if not clips and not highlights and events:
        highlights.append([max(0,events[-1][0]-100),events[-1][0],"교전"])
    for actor,track in tracks.items():
        if actor==0:
            continue
        for bit,label in ((8,'앉음'),(256,'위험 회피'),(8192,'용암 진입')):
            for t in range(10,len(track)):
                if track[t] and track[t-1] and track[t][4]&bit and not track[t-1][4]&bit and (bit!=256 or
                        t+10<len(track) and track[t+10] and track[t+10][4]&bit):
                    highlights.append([max(0,t-30),t+15,labels[actor]+" "+label])
                    break
    return sorted(clips),sorted(highlights)


def convert(source, output):
    view = Round(source).read().payload()
    if not view:
        raise ValueError("No player samples")
    payload = json.dumps(view,separators=(",",":"),allow_nan=False).replace("<",r"\u003c")
    template = TEMPLATE.read_text(encoding="utf8")
    output.write_text(template.replace("__DATA__", payload), encoding="utf8")
    return view["C"]


if __name__ == "__main__":
    print(convert(Path(sys.argv[1]), Path(sys.argv[2])))
