"""Recreate a disposable bank comparison from its original release source.

Only the planner files in bends.json differ. Offsets refer to zero-based
lines of the original source. No edits are made in the working tree.
"""
from argparse import ArgumentParser
from hashlib import sha256
import json
import os
from pathlib import Path
import sys
from tempfile import TemporaryDirectory

from bends import ARMS, HERE, hashes
from course_io import ROOT


def restore(arm,target,source):
    if target.exists():raise FileExistsError(target)
    target.parent.mkdir(parents=True,exist_ok=True)
    version=(source/'src/main/resources/paper-plugin.yml').read_text(encoding='utf8')
    if '3.91.1' not in version:raise ValueError('Use the original 3.91.1 sources')
    sys.path.insert(0,str(source/'scripts'))
    import build
    patches=json.loads((HERE/'bends.json').read_text(encoding='utf8'))
    assert set(patches) <= {f.stem for f in (build.SRC_DIR/'dev/trailfang').glob('*.java')}
    with TemporaryDirectory(dir=target.parent) as work:
        work=Path(work)
        build.BUILD_DIR=work
        build.CLASSES_DIR=work/'classes'
        src=[]
        for path in sorted(build.SRC_DIR.rglob('*.java')):
            choices=patches.get(path.stem,{})
            selected=[v for labels,v in choices.items() if arm in labels.split()]
            if not selected:
                src.append(path)
                continue
            assert len(selected)==1
            lines=path.read_text(encoding='utf8').splitlines()
            for start,count,values in reversed(selected[0]):
                assert 0<=start<=start+count<=len(lines)
                lines[start:start+count]=values
            copy=work/path.name
            copy.write_text(chr(10).join(lines)+chr(10),encoding='utf8',newline='\n')
            src.append(copy)
        build.run_javac(src,os.pathsep.join(str(f) for f in sorted(build.DEPS_DIR.glob('*.jar'))))
        test=work/'check.jar'
        build.package_jar(test)
        result=sha256(test.read_bytes()).hexdigest()
        if result!=hashes()[arm]:raise ValueError(f'{arm} did not reproduce the original JAR ({result})')
        test.rename(target)
        print(result,arm)


if __name__=='__main__':
    cli=ArgumentParser(description=__doc__)
    cli.add_argument('arm',choices=ARMS)
    cli.add_argument('jar',type=Path)
    cli.add_argument('--source',type=Path,default=ROOT)
    o=cli.parse_args()
    if not __debug__:cli.error('Keep assertions enabled')
    restore(o.arm,o.jar.resolve(),o.source.resolve())
