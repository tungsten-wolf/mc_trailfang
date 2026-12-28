"""Reproduce paired field battles on isolated Paper. Run once per build and terrain."""
from dataclasses import dataclass
from pathlib import Path
import argparse
import hashlib
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
FIELD = ROOT / "tests/paper/field"
_saved = sys.path[:]
try:
    sys.path.insert(0, str(FIELD))
    from retreat import trial
finally:
    # Field and archive both provide a collect.py with different responsibilities.
    sys.path[:] = _saved

SCENES = tuple(m + k for k in ("SPEAR", "RUN", "PACK", "SCREEN", "MATE", "BUSY")
               for m in ("PIG", "RIDER"))
VERSIONS = {"old":"3.83.0", "base":"3.84.3", "full":"3.84.4", "off":"3.84.4"}
OPENING_MODES = {"full"}
SUPPLEMENT = ()


@dataclass(frozen=True)
class Series:
    label: str
    lanes: int
    repeats: int
    offset: int
    rate: int
    length: int
    seed: int
    first: int
    stride: int
    sensor: int
    modes: tuple
    wide: bool = True
    armor: bool = False
    grade: str = "flat"
    owner: str = "normal"

    def args(self):
        options = f"--ambient-time 0 --sensor-seed {self.sensor} --owner-motion --owner-dodge {self.owner} --posture"
        if self.armor:
            options += " --spear-armor"
        if self.wide:
            options += " --spear-wide"
        if self.grade != "flat":
            options += " --spear-slope " + self.grade
        return trial(",".join(SCENES), self.lanes, self.repeats, self.offset, self.rate, self.length,
                     self.seed, self.first, self.stride, flags=options)

    def keys(self):
        return {(s, str(i)) for s in SCENES for i in range(self.offset,self.offset+self.lanes*self.repeats)}


def suites():
    # Real-time, previously unused placements. The same 12 scenes occur on each surface.
    for gear in (False, True):
        for grade in ("flat","up","down"):
            label = grade + ("-armor" if gear else "")
            yield Series(label,24,1,217700,20,321,1931,208,427,4867,("base","full"),
                         armor=gear,grade=grade)
    # Extended battles expose long charges. Keep identical sensor phases for the isolated control.
    for grade in ("flat","up","down"):
        yield Series(grade+"-long",16,2,203700,80,521,7311,229,411,5127,("base","off","full"),
                     armor=True,grade=grade)
    # Leave a new, lower-load real-time set aside for the final choice of tactics.
    for grade in ("flat","up","down"):
        yield Series(grade+"-live",12,1,231200,20,521,16267,331,463,7723,("base","off","full"),
                     armor=True,grade=grade)
    # Revisit the two primary owner profiles and the original arena at the original requested rate.
    for owner in ("normal","walk"):
        yield Series(owner,12,4,128500,85,321,8739,188,311,5597,("old","base","full"),
                     wide=False,owner=owner)
    yield from SUPPLEMENT


def jobs():
    for group in suites():
        for mode in group.modes:
            yield group.label+"-"+mode,group,mode


def digest(path):
    with Path(path).open("rb") as f:
        return hashlib.file_digest(f,"sha256").hexdigest()


def build_control(scratch):
    """Remove only authorization of the stride. Continue to observe the same hand, sight and duration."""
    scratch.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="opening-",dir=scratch) as temp:
        copy = Path(temp)
        for part in ("src/main","deps","scripts"):
            shutil.copytree(ROOT/part,copy/part)
        source = copy/"src/main/java/dev/trailfang/SpearPause.java"
        body = source.read_bytes()
        anchor = b"return id == opponent && spear != null"
        assert body.count(anchor) == 1
        source.write_bytes(body.replace(anchor,b"return false && id == opponent && spear != null"))
        subprocess.run([sys.executable,"-B","scripts/build.py"],cwd=copy,check=True)
        jar = copy/"releases"/release("full").name
        out = scratch/("no-opening-"+digest(jar)[:16]+".jar")
        if not out.exists():
            shutil.copyfile(jar,out)
        assert digest(out) == digest(jar)
        return out


def release(mode):
    return ROOT / ("releases/TrailFang-"+VERSIONS[mode]+".jar")


def run(paper,scratch,only):
    if not __debug__:
        raise RuntimeError("Run the assertions without -O")
    control = None
    scratch.mkdir(parents=True,exist_ok=True)
    for key,series,mode in jobs():
        if only and key not in only:
            continue
        if mode=="off" and control is None:
            control = build_control(scratch)
        jar = control if mode=="off" else release(mode)
        dest = scratch/key
        print(key,digest(jar),flush=True)
        if dest.exists():
            raise FileExistsError(f"Use a fresh output folder or --only. Already exists: {dest}")
        subprocess.run([sys.executable,"-B",FIELD/"run.py",paper,jar,dest,*series.args()],check=True)
        assert (dest/"jar.sha256").read_text().strip()==digest(jar)
        (dest/"launch.txt").write_text(" ".join(series.args())+"\n","ascii")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("paper",type=Path)
    p.add_argument("scratch",type=Path)
    p.add_argument("--only",nargs="+",choices=[j[0] for j in jobs()])
    opts=p.parse_args()
    run(opts.paper.resolve(),opts.scratch.resolve(),opts.only)
