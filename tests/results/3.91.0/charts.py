"""Save a separate map of the test lanes. Actual runs are never instrumented to obtain these shapes."""
from __future__ import annotations
import argparse
import csv
import gzip
import io
from pathlib import Path

from verify import AFTER, HERE, expected, sha

FOLDER = HERE / 'maps'
KINDS = set("WATER STONE BLUE_ICE STONE_SLAB STONE_STAIRS WHITE_CARPET OAK_FENCE OAK_TRAPDOOR END_ROD IRON_BARS".split())
DIRECTIONS = {('shore',0), ('banks',0), ('banks',2), ('cliff',0), ('cliff',2),
              ('ravine',0), ('ravine',2), ('rims',0), ('rims',4), ('climb',0), ('climb',4), ('perch',0), ('perch',4),
              ('shelf',0), ('shelf',4), ('crest',0), ('crest',4), ('skid',0), ('skid',4), ('cove',0)}


def parse(raw):
    src = csv.reader(io.StringIO(raw.decode('ascii')))
    assert next(src) == 'mode,test,repeat,kind,x0,x1,y0,y1,z0,z1'.split(',')
    by = {}
    for mode, test, rep, kind, *values in src:
        assert (mode, int(rep)) in DIRECTIONS
        assert test.islower() and test.isalpha() and kind in KINDS
        x, xx, y, yy, z, zz = map(int,values)
        assert -11000 <= x < xx <= 35000 and -16000 <= z < zz <= 20000
        assert 64000 <= y < yy <= 76000
        by.setdefault((mode,test,int(rep)), []).append([kind,x,xx,y,yy,z,zz])
    assert len(by) == len(DIRECTIONS)*16
    for mode,i in DIRECTIONS:
        assert sum(1 for k,n,j in by if (k,j) == (mode,i)) == 16
    return by


def label(mode, test, rep):
    if mode == 'shoal':
        mode = 'banks'
    variant = 0 if mode in ('shore','cove') else rep%8//4*4 if mode in ('rims','climb','perch','shelf','crest','skid') else rep%4//2*2
    return f'{mode}-{test}-{variant}'


def load(folder=FOLDER):
    file = folder/'survey.csv.gz'
    assert (folder/'survey.sha256').read_text().split() == [sha(file),expected(AFTER)]
    return {'-'.join(map(str,k)):v for k,v in parse(gzip.decompress(file.read_bytes())).items()}


def capture(source, folder=FOLDER):
    digest = expected(AFTER)
    assert (source/'jar.sha256').read_text().strip() == digest
    log = (source/'server.log').read_text(encoding='utf8',errors='replace')
    assert 'CHECKS_READY survey ' in log and 'CHECKS_OK survey' in log
    assert 'ERROR]' not in log and 'CHECKS_FAIL' not in log
    raw = (source/'check-survey.csv').read_bytes().replace(b'\r\n', b'\n')
    parse(raw)
    folder.mkdir(parents=True,exist_ok=False)
    file = folder/'survey.csv.gz'
    file.write_bytes(gzip.compress(raw,mtime=0))
    (folder/'survey.sha256').write_text(sha(file)+'\n'+digest+'\n', encoding='ascii')


if __name__ == '__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--capture', type=Path)
    p.add_argument('--out', type=Path, default=FOLDER)
    o = p.parse_args()
    if o.capture:capture(o.capture, o.out)
    shapes = load(o.out)
    print(len(shapes), 'maps,', sum(len(v) for v in shapes.values()), 'rectangles')
