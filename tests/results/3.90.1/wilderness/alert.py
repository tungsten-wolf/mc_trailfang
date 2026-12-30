"""First-swing controls for unattended sentries. No worlds or logs are exported."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile
from study import HERE, PAPER, digest, rows

sys.path.insert(0,str(PAPER.parent))
from lanes import PROPERTIES

SETTINGS=('normal','off','lenient')
LABELS=('both','watchstrike','dutystrike')
CASES='armor bare light hand turned veto ally online trust sweep aid'.split()


def artifact(label):
    if label=='both':return json.loads((HERE/'rivals/first/candidate/origin.json').read_text())['jar']
    return {k:v for v,k in (s.split()for s in (HERE/'plating.sha256').read_text().splitlines())}[label]


def compile_probe(work,field):
    libs=[*work.glob("versions/26.4/*.jar"),*work.glob("libraries/**/*.jar")]
    (work/'compile.args').write_text('-cp "'+os.pathsep.join(p.as_posix()for p in libs)+'"',encoding='utf8')
    cmd=['javac','-J-Dfile.encoding=UTF-8','-encoding','UTF-8','--release','25','-proc:none','@compile.args','-d','classes',
         PAPER.parent/'raid/probe/Fake.java',field/'probe/GuardRead.java',PAPER/'alert/AlertLab.java']
    subprocess.run(cmd,cwd=work,check=True)
    with zipfile.ZipFile(work/'plugins/AlertLab.jar','w')as z:
        z.writestr('paper-plugin.yml',"""name: AlertLab
main: probe.AlertLab
version: '1'
api-version: '26.4'
dependencies:
  server:
    TrailFang:
      load: BEFORE
      required: true
      join-classpath: false
""")
        for item in (work/'classes').rglob('*.class'):z.write(item,item.relative_to(work/'classes'))


def probe(src,jar,out,label,setting,field):
    assert digest(jar)==artifact(label)
    out.mkdir(parents=True,exist_ok=False)
    with tempfile.TemporaryDirectory(prefix='paper-',dir=out.resolve(),ignore_cleanup_errors=True)as name:
        work=Path(name)
        for k in ('versions','cache','libraries'):shutil.copytree(src/k,work/k)
        for k in ('server.jar','eula.txt'):shutil.copyfile(src/k,work/k)
        (work/'config').mkdir()
        (work/'config/paper-global.yml').write_text("update-checker:\n  enabled: false\nspark:\n  enabled: false\n",encoding='ascii')
        props=PROPERTIES.replace('max-players=1','max-players=64')
        (work/'server.properties').write_text(props+'online-mode=false\nenforce-secure-profile=false\n',encoding='ascii')
        plugin=work/'plugins/TrailFang'
        plugin.mkdir(parents=True)
        shutil.copyfile(jar,work/'plugins/TrailFang.jar')
        with zipfile.ZipFile(jar)as z:rules=z.read('config.yml').decode('utf8')
        assert rules.count('first-blow: true')==rules.count('temperament: normal')==1
        if setting=='off':rules=rules.replace('first-blow: true','first-blow: false')
        if setting=='lenient':rules=rules.replace('temperament: normal','temperament: lenient')
        (plugin/'config.yml').write_text(rules,encoding='utf8')
        compile_probe(work,field.resolve())
        log=out/'server.log'
        with log.open('wb')as sink:
            run=subprocess.run(['java','-Xms240m','-Xmx2400m','-XX:ActiveProcessorCount=2','-jar','server.jar','--nogui'],
                               stdin=subprocess.DEVNULL,stdout=sink,stderr=subprocess.STDOUT,cwd=work,timeout=800,
                               creationflags=getattr(subprocess,'BELOW_NORMAL_PRIORITY_CLASS',0))
        if (work/'warning.csv').exists():shutil.copyfile(work/'warning.csv',out/'warning.csv')
        data=log.read_text(encoding='utf8',errors='replace')
        if run.returncode or 'ALERT_OK' not in data or 'ALERT_FAILED' in data or 'ERROR]' in data:raise RuntimeError(log)
        journal=dict(sha256=digest(work/'plugins/TrailFang.jar'),label=label,setting=setting,table=digest(out/'warning.csv'))
        (out/'source.json').write_text(json.dumps(journal,sort_keys=True,indent=2)+'\n',encoding='ascii')


def inspect(folder,label,setting):
    entry=json.loads((folder/'source.json').read_text(encoding='ascii'))
    file=folder/'warning.csv'
    assert entry==dict(sha256=artifact(label),label=label,setting=setting,table=digest(file))
    data=list(rows(file))
    assert [r['test']for r in data]==CASES
    for row in data:
        t=row['test']
        assert row['owner']==str(t=='online').lower(),row
        assert row['coat']==str(t!='bare').lower(),row
        assert row['sittingBefore']==row['orderBefore']=='true' and row['postBefore']=='false'
        if t=='sweep':assert row['cause']=='ENTITY_SWEEP_ATTACK',row
        elif t!='ally':assert row['cause']=='ENTITY_ATTACK',row
        if t=='veto':assert row['cancelled']=='true'
        if t in ('armor','bare','trust','aid','online','turned'):
            assert int(row['raw'])==8000,row
            assert int(row['applied'])==(8000 if t=='bare' else 5760),row
        if t in ('armor','bare','trust','aid','online'):assert row['aim']=='true'
        if t in ('turned','sweep'):assert row['aim']=='false'
        if t in ('veto','ally','light','hand','trust','turned','sweep','aid','online'):
            assert row['foeAfter']=='false' and row['hostile']==row['locked']=='0',row
        if t=='armor' and setting!='normal':
            assert row['foeAfter']=='false' and row['hostile']==row['locked']=='0',row
    record={r['test']:r for r in data}
    print(label,setting,'lock',{k:r['locked']for k,r in record.items() if int(r['locked'])},flush=True)
    return record


def run(args):
    for label in args.labels:
        jar=args.jar if label=='both' else args.jars/('team-plating-'+label+'.jar')
        for setting in args.settings:
            dst=args.out/label/setting
            if args.paper and not (dst/'source.json').exists():probe(args.paper,jar,dst,label,setting,args.field)
            inspect(dst,label,setting)


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--labels',nargs='+',choices=LABELS,default=LABELS)
    p.add_argument('--settings',nargs='+',choices=SETTINGS,default=SETTINGS)
    p.add_argument('--paper',type=Path)
    p.add_argument('--jar',type=Path,default=HERE.parents[3]/'releases/TrailFang-3.90.1.jar')
    p.add_argument('--field',type=Path,default=PAPER.parent/'field')
    p.add_argument('--jars',type=Path,default=Path('.'))
    p.add_argument('--out',type=Path,default=HERE/'alerts')
    run(p.parse_args())
