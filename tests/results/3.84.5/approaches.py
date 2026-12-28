"""Look back at injured wolves after observing a repeated loss. Do not infer a policy effect."""
import csv
import gzip
from pathlib import Path

from collect import read
from evidence import comparable
from verify import tag


def outcomes(here):
    for r in read(here/"data/openings.csv"):
        if r["entry"]=="" or not r["scene"].startswith("PIG"):
            continue
        yield ("3.84.5",r["group"],*tag(r)), (int(r["tick"])+int(r["entry"]),
               int(r["beforeChange"]),int(bool(r["onFirstBite12"]))-int(bool(r["offFirstBite12"])),
               int(r["onWolfHits30"])-int(r["offWolfHits30"]),int(r["addedWolvesLost"])-int(r["savedWolves"]),
               int(r["ownerHitsChange"]),int(r["ownerDeathsChange"]))
    with gzip.open(here.parent/"3.84.4/timing/timing.csv.gz","rt",encoding="ascii") as f:
        rows={(r["mode"],r["grade"],*tag(r)):r for r in csv.DictReader(f)}
    for (mode,grade,scene,run),y in rows.items():
        if mode!="full" or y["firstStep"]=="":
            continue
        x=rows["off",grade,scene,run]
        if not comparable(x,y) or x["complete"]!="1" or y["complete"]!="1":
            continue
        yield ("3.84.4",grade,scene,run), (int(y["tick"])+int(y["firstStep"]),
               *(int(bool(y[k]))-int(bool(x[k])) for k in ("firstBite","firstBite12")),
               *(int(y[k])-int(x[k]) for k in ("wolfHits30","wolfDeaths","ownerHits","ownerDeaths")))


def check(here):
    index=dict(outcomes(here))
    entries=read(here/"first-steps.csv")
    assert len(index)==len(entries)==209
    for r in entries:
        assert 20<float(r["hp"])<=40 and .85<=float(r["gap"])<=6 and float(r["home"])>=0
        result=index.pop((r["version"],r["group"],*tag(r)))
        assert result==tuple(int(r[k]) for k in ("tick","before","by12","hit30","lost","owner","died"))
    assert not index
    for version in ("3.84.4","3.84.5"):
        subset=[r for r in entries if r["version"]==version and float(r["hp"])<=28
                and float(r["home"])>9 and float(r["gap"])>4]
        print("Exploratory only",version,len(subset),"entries, changes in early bites, 12-tick bites, losses",
              *(sum(int(r[k]) for r in subset) for k in ("before","by12","lost")))
