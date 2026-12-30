"""Run the isolated, scripted counter permission test. No performance scores come from these fixtures."""
import argparse,csv,hashlib,os,shutil,subprocess,sys,tempfile,zipfile
from pathlib import Path

HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent))
from lanes import PROPERTIES

def run(paper,jar,out):
    out=out.resolve()
    out.mkdir(parents=True,exist_ok=False)
    with tempfile.TemporaryDirectory(prefix='safety-',dir=out,ignore_cleanup_errors=True)as tmp:
        lab=Path(tmp)
        for lib in ('versions','cache','libraries'):shutil.copytree(paper/lib,lab/lib)
        for name in ('server.jar','eula.txt'):shutil.copyfile(paper/name,lab/name)
        (lab/'plugins').mkdir()
        (lab/'config').mkdir()
        (lab/'config/paper-global.yml').write_text('update-checker:\n  enabled: false\nspark:\n  enabled: false\n',encoding='ascii')
        shutil.copyfile(jar,lab/'plugins/TrailFang.jar')
        (lab/'server.properties').write_text(PROPERTIES.replace('max-players=1','max-players=8')+
            'online-mode=false\nenforce-secure-profile=false\nspawn-monsters=false\n',encoding='ascii')
        jars=[*lab.glob('versions/26.4/*.jar'),*lab.glob('libraries/**/*.jar')]
        (lab/'compile.args').write_text('-cp "'+os.pathsep.join(p.as_posix()for p in jars)+'"',encoding='utf8')
        subprocess.run(['javac','-encoding','UTF-8','--release','25','-proc:none','@compile.args','-d','classes',
                        HERE.parent/'raid/probe/Fake.java',HERE/'safe/CounterCheck.java'],cwd=lab,check=True)
        with zipfile.ZipFile(lab/'plugins/CounterCheck.jar','w')as dest:
            dest.writestr('paper-plugin.yml','name: CounterCheck\nmain: probe.CounterCheck\nversion: "1"\napi-version: "26.4"\n'
                'dependencies:\n  server:\n    TrailFang:\n      load: BEFORE\n      required: true\n      join-classpath: false\n')
            for f in (lab/'classes').rglob('*.class'):dest.write(f,f.relative_to(lab/'classes'))
        log=out/'server.log'
        with log.open('wb')as f:
            subprocess.run(['java','-Xms256m','-Xmx1600m','-XX:ActiveProcessorCount=2','-jar','server.jar','--nogui'],
                           cwd=lab,stdout=f,stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL,check=True,timeout=480)
        raw=log.read_text(encoding='utf8',errors='replace')
        if (lab/'checks.csv').is_file():shutil.copyfile(lab/'checks.csv',out/'checks.csv')
        if (lab/'shelter.csv').is_file():shutil.copyfile(lab/'shelter.csv',out/'shelter.csv')
        if 'COUNTER_OK' not in raw or 'ERROR]' in raw or 'COUNTER_FAIL' in raw:raise RuntimeError(log)
        (out/'jar.sha256').write_text(hashlib.sha256(jar.read_bytes()).hexdigest()+'\n',encoding='ascii')
        with (out/'checks.csv').open(newline='',encoding='ascii')as f:
            data=list(csv.DictReader(f))
            assert len(data)>=25 and all(r['expected']==r['actual'] and not int(r['innocent'])for r in data)
            assert len(data)==93 and len({(r['case'],r['offline']) for r in data})==len(data)
            print(len(data),'checks',sum(int(r['actual'])for r in data),'bites')
        with (out/'shelter.csv').open(newline='',encoding='ascii')as f:
            groups=list(csv.DictReader(f))
            assert len(groups)==11
            for row in groups:
                assert row['pup']==row['injured']=='1'
                n={'smaller':3,'woundedEnemy':4}.get(row['case'],0)
                assert int(row['returned'])==n and int(row['remainingGoal'])==int(row['remaining'])==6-n
            print(len(groups),'early return checks')

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for key in ('paper','jar','out'):p.add_argument(key,type=Path)
    args=p.parse_args()
    run(args.paper,args.jar,args.out)
