"""Run the existing Paper regression suites against a pinned release."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

PAPER = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PAPER / 'watch'))
import checks as watch

ATLAS = """LADDER LADDERDOWN VINES TOWER HOUSE MAZE BIGMAZE GAP3 PIERS3 DROPGAP
DIVE LIFT BUBBLE SWITCHBACKS RAVINE CAVE TRAPDOOR SHALLOWDIVE LADDERCUT
LADDERHUNT CAVEPACK MINE PLAINFAR SEALED"""
ROUTE = """FLATROAD BACKTRACK FORKPAD SIDELIP ROOFLIP DOGLEG RISER TURNPIER
SIDEWALK TRENCH SWITCHBANK STONEPASS WINDING BARRICADE UNDERPASS BLINDEND BURNPIT
RETURNING NOBRIDGE WIDEFIRE WIDELAVA WIDEBREAK WIDECLOSE WIDEFLARE WIDEPOUR
WIDESPARK WIDEDRIP WIDECINDER WIDESTREAM WIDEIGNITE WIDEBUCKET FLOORCUT FLOORFIRE
FLOORLAVA EDGESHORT EDGEDEEP EDGESIDE EDGELOW RIMUP RIMSHIFT RIMFIRE RIMLAVA
RIMROOF RIMWIDE RIMBREAK RIMIGNITE RIMPOUR RIVERBED RIDGES FORKCHASE HUNTPIER
WALKFORK FORKRETURN AIRRETURN MOVEBRIDGE PACKPIERS PACKTREK CURVEDBANK LOWGATE TIPTOE
ALPINE QUARRY LAVAARCH FOUNDRY SPIRALHILL BURIED LOSTLIP CRUMBLE CLIFFTRAIL LANDSLIDE
CANOPY LOWARCH OVERGAP LIPSTAIR BRANCHCUT SHIFTROOF SPLITRAMP NARROWLAVA TRAPPIER
WALKAROUND NEWBRIDGE DOWSE UNSEAL LATEPIER HOTSWAP CARPET TWINLEVEL EAVES DEEPROOF
RAISEDCOVER LIPWALL HIGHBANK LOWBANK BANKTURN SHORTBANK FIERYBANK CLOSEDBANK"""
HOME = """NETHERHOME ENDHOME WINGHOME LATEHOME SITHOME NOAIHOME RETRYHOME
TOHELLHOME TOENDHOME TOFARHOME MIXHOME"""
WATCH = dict(EdgeProbe=2, SeatProbe=11, ShellProbe=9, WearProbe=29,
             RescueProbe=20, GearProbe=8, PushProbe=9)
# The field probe requires every lane in a JVM to have an identical CSV schema.
CORNER = 'WIDESPARK WIDEDRIP WIDECINDER WIDESTREAM'.split()
PLAIN = [s for s in ROUTE.split() if not s.startswith(('WIDE','EDGE','FLOOR','RIM'))]
FIELD = {
    'atlas': ATLAS.split(), 'home': HOME.split(), 'archive': ['ARCHIVEHOME'],
    'discover': ['DISCOVERHOME'], 'rough': 'ROUGH CRAGS RIDGE NARROW'.split(),
    'wide': [s for s in ROUTE.split() if s.startswith('WIDE') and s not in CORNER],
    'corner': CORNER,
    **{pre.lower():[s for s in ROUTE.split() if s.startswith(pre)] for pre in ('FLOOR','EDGE','RIM')},
    **{'paths'+str(i//24+1): PLAIN[i:i+24] for i in range(0,len(PLAIN),24)}
}
ALL = [*FIELD, 'pace', 'swim', *WATCH]


def sha(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def run(paper, source, base, modes, preload=False):
    base.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='tf-check-') as temp:
        jar = Path(temp) / 'TrailFang.jar'
        shutil.copyfile(source, jar)
        digest = sha(jar)
        for m in modes:
            out = base / m
            marker = out / 'finished.sha256'
            if marker.is_file() and marker.read_text().strip() == digest:
                print('reuse', m, digest[:12], flush=True)
                continue
            if out.exists():
                raise FileExistsError(f'Use an empty output directory for {m}')
            print('start', m, digest[:12], flush=True)
            if m in WATCH:
                watch.run(paper, jar, out, cases={m: WATCH[m]})
            else:
                if m in FIELD:
                    tool = PAPER / 'field' / 'run.py'
                    args = [','.join(FIELD[m]), '--rate', '88', '--repeat', '4']
                    if m == 'rough':
                        args.append('--adventure')
                else:
                    tool = PAPER / 'duel' / 'run.py'
                    args = ['--'+m, '--repeat', '3']
                    if preload:args.append('--preload-arena')
                subprocess.run([sys.executable,'-B',tool,paper,jar,out,*args],
                               check=True, creationflags=getattr(subprocess,'BELOW_NORMAL_PRIORITY_CLASS',0))
            file = out / ('tested.sha256' if m in ('pace','swim') else 'jar.sha256')
            if file.read_text().strip() != digest:
                raise RuntimeError(m+' changed artifacts')
            marker.write_text(digest+'\n',encoding='ascii')
            print('ok', m, digest[:12], flush=True)


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper', type=Path)
    p.add_argument('jar', type=Path)
    p.add_argument('out', type=Path)
    p.add_argument('modes', nargs='+', choices=ALL)
    p.add_argument('--preload-arena', action='store_true', help='Prepare DuelChecks chunks asynchronously')
    o = p.parse_args()
    run(o.paper.resolve(), o.jar.resolve(), o.out.resolve(), o.modes, o.preload_arena)
