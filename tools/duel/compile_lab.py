#!/usr/bin/env python3
"""Build the local GuardLab plugin from sources and the pinned compile dependencies."""
from pathlib import Path
import hashlib,os,re,subprocess,tempfile,zipfile

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
def main():
    src=HERE/'guardlab'
    desc=(src/'plugin.yml').read_bytes()
    version=re.search(r"^version: '([0-9.]+)'$",desc.decode().replace('\r',''),re.M)[1]
    out=ROOT/'build'/f'GuardLab-{version}.jar'
    out.parent.mkdir(exist_ok=True)
    deps=sorted((ROOT/'deps').glob('*.jar'))
    if not deps:
        raise SystemExit('Compile in a TrailFang checkout after fetching deps (see README).')
    cp=os.pathsep.join(str(p) for p in deps)
    with tempfile.TemporaryDirectory(dir=out.parent,prefix="guard-build-") as folder:
        classes=Path(folder)
        subprocess.run(['javac','--release','25','-encoding','UTF-8','-proc:none','-cp',cp,'-d',classes,
                        *sorted(src.glob('GuardLab*.java'))],check=True)
        files={'plugin.yml':desc}
        if (src/'wild-ground.dat.gz').is_file():files['wild-ground.dat.gz']=(src/'wild-ground.dat.gz').read_bytes()
        for c in sorted((classes/'lab').glob('GuardLab*.class')):
            files[c.relative_to(classes).as_posix()]=c.read_bytes()
        assert 'lab/GuardLab.class' in files
        tmp=classes/out.name
        with zipfile.ZipFile(tmp,'w') as archive:
            for key,data in files.items():
                info=zipfile.ZipInfo(key,(2026,1,1,0,0,0))
                info.create_system=0
                archive.writestr(info,data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
        with zipfile.ZipFile(tmp) as archive:
            assert archive.testzip() is None and all(archive.read(k)==v for k,v in files.items())
        tmp.replace(out)
    print(out.name,len(files),'entries',hashlib.sha256(out.read_bytes()).hexdigest())
if __name__=='__main__':
    main()
