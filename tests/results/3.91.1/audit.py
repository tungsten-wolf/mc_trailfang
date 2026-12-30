"""Verify stored Paper observations and optionally build the bank replay.

No Minecraft world or network is required. Start with the light checks and
verify the more expensive courses in separate processes for bounded memory.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from subprocess import run
import sys

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]


def artifacts():
    result={}
    for version in ('3.90.1','3.91.0','3.91.1'):
        path=ROOT/'releases'/f'TrailFang-{version}.jar'
        digest=sha256(path.read_bytes()).hexdigest()
        assert path.with_name(path.name+'.sha256').read_text().split()==[digest,path.name],version
        result[version]=digest
    assert len(set(result.values()))==len(result)
    return result


def verify():
    p=ArgumentParser(description=__doc__)
    p.add_argument('--reference',type=Path,default=HERE.parent/'3.91.0')
    p.add_argument('--html',type=Path,help='Also render the replay in this folder')
    p.add_argument('--browser',action='store_true',help='Exercise the replay in Playwright Chromium')
    p.add_argument('--detail',action='store_true')
    o=p.parse_args()
    if not __debug__:p.error('Keep all checks enabled')
    if o.browser and not o.html:p.error('--browser needs --html')
    release=artifacts()
    print(release,flush=True)
    def check(script,*args):
        print('\n--',script,*args,flush=True)
        run([sys.executable,'-Bu',HERE/(script+'.py'),*args],check=True)
    extra=['--detail']if o.detail else []
    ref=o.reference.resolve()
    check('ticketwait')
    check('continuity','--reference',ref,*extra)
    for tool in ('swimming','sparks','cape','ford'):
        check(tool,*extra)
    check('cape','--warm',*extra)
    check('repeat','--reference',ref,*extra)
    for tool in ('banks','redips'):
        check(tool,'--reference',ref/'natural',*extra)
    check('bends')
    check('exits',*(['--details']if o.detail else []))
    if o.html:
        dst=o.html.resolve()/'TrailFang-3.91.1-river.html'
        check('bank_view',dst,'--reference',ref/'natural')
        if o.browser:check('check_river',dst)
    assert artifacts()==release
    print('All published records match their release files.')


if __name__=='__main__':
    verify()
