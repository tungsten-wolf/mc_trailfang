"""Rebuild the offline field notebook and linked reports from the checked-in archives.

The default builds all pages. --index-only uses any reports already in the
output directory, and --check checks the existing set in a local browser.
No JARs are executed. Keep the two release files available for verification.
"""
from argparse import ArgumentParser
from pathlib import Path
import sys
import subprocess
from review import HERE,ASSETS,PREFIX

SCENES={
    'wilderness':(),
    'wilderness-unseen':('--unseen',),
    'wilderness-limited':('--limited',),
    'teams':('--active','--defend'),
    'camps':('--active','--meetings','--engage'),
    'parity':('--active','--parity','--walk'),
    'spar':('--active','--parity','--walk','--spar'),
}
for phase in ('first','fresh','limited'):
    suffix='' if phase=='first' else '-'+phase
    if suffix:SCENES['teams'+suffix]=('--active','--extra',phase)
    SCENES['logout'+suffix]=('--offline',phase)
    SCENES['rivals'+suffix]=('--offline',phase,'--rivals')
REPORTS={
    'pvp':('pvp/viewer.py',),
    'armor':('wilderness/coats.py',),
    'contact':('team/lava_view.py',),
    'bastion':('bastion/view.py',),
    'diagnosis':('wilderness/diagnosis.py',),
    'd09':('wilderness/slope.py',),
    'exchanges':('wilderness/exchanges.py','--links'),
    'retaliation':('wilderness/retaliation.py','--links'),
    'atlas':('wilderness/pack_atlas.py','--check-links'),
}
assert not SCENES.keys() & REPORTS.keys()
assert SCENES.keys() | REPORTS.keys()==set(ASSETS)

def run(src,*args):
    subprocess.run([sys.executable,'-Bu',HERE/src,*args],check=True)

def page(folder,key):
    return folder/(PREFIX+key+'.html')

def build(folder,index_only):
    folder.mkdir(parents=True,exist_ok=True)
    if not index_only:
        for key,opts in SCENES.items():
            run('wilderness/view.py',page(folder,key),*opts)
        for key,(src,*opts) in REPORTS.items():
            run(src,page(folder,key),*opts)
    run('review.py',page(folder,'review'),*(['--available'] if index_only else []))
    print('Open',page(folder,'review'))

def check(folder,quick):
    missing=[key for key in (*ASSETS,'review') if not page(folder,key).is_file()]
    if missing:raise FileNotFoundError(', '.join(missing))
    run('check_review.py',page(folder,'review'))
    run('check_reports.py',folder)
    run('wilderness/check_coats.py',page(folder,'armor'))
    run('wilderness/check_atlas.py',page(folder,'atlas'))
    run('wilderness/check_exchanges.py',page(folder,'exchanges'))
    run('wilderness/check_replay.py',*(page(folder,key)for key in SCENES),
        *(['--quick'] if quick else []))

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('folder',type=Path)
    group=p.add_mutually_exclusive_group()
    group.add_argument('--index-only',action='store_true',help='only rebuild the notebook')
    group.add_argument('--check',action='store_true',help='check existing pages using Python Playwright')
    p.add_argument('--quick',action='store_true',help='with --check, skip exhaustive wilderness track decoding')
    a=p.parse_args()
    if not __debug__:p.error('Keep assertions enabled')
    if a.quick and not a.check:p.error('use --quick with --check')
    if a.check:check(a.folder.resolve(),a.quick)
    else:build(a.folder.resolve(),a.index_only)
