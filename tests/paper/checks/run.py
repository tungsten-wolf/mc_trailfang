"""Exercise the 3.91 changes on a clean loopback Paper with the real TrailFang plugin."""
import argparse,hashlib,json,os,shutil,subprocess,sys,tempfile,zipfile
from pathlib import Path
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent))
from lanes import PROPERTIES

def digest(f):
    return hashlib.sha256(f.read_bytes()).hexdigest()

def probe(work):
    libs=[*work.glob('versions/26.4/*.jar'),*work.glob('libraries/**/*.jar')]
    (work/'args').write_text('-cp "'+os.pathsep.join(f.as_posix()for f in libs)+'"',encoding='utf8')
    sources=[HERE.parent/'raid/probe/Fake.java',*sorted(HERE.glob('*.java'))]
    subprocess.run(['javac','-J-Dfile.encoding=UTF-8','-encoding','UTF-8','--release','25',
                    '-proc:none','@args','-d','classes',*sources],cwd=work,check=True)
    with zipfile.ZipFile(work/'plugins/TrailChecks.jar','w')as z:
        z.writestr('paper-plugin.yml',"""name: TrailChecks
main: probe.TrailChecks
api-version: '26.4'
version: '1'
dependencies:
  server:
    TrailFang:
      load: BEFORE
      required: true
      join-classpath: false
""")
        for f in sorted((work/'classes').rglob('*.class')):z.write(f,f.relative_to(work/'classes'))

def test(cfg,mode):
    src=cfg.paper.resolve()
    dest=cfg.out.resolve()/mode
    dest.mkdir(exist_ok=False,parents=True)
    with tempfile.TemporaryDirectory(prefix='paper-',dir=dest,ignore_cleanup_errors=True)as name:
        work=Path(name)
        for folder in ('cache','libraries','versions'):shutil.copytree(src/folder,work/folder)
        for name in ('eula.txt','server.jar'):shutil.copyfile(src/name,work/name)
        (work/'plugins').mkdir()
        (work/'config').mkdir()
        (work/'config/paper-global.yml').write_text("update-checker:\n  enabled: false\nspark:\n  enabled: false\n",encoding='ascii')
        prop=PROPERTIES.replace('max-players=1','max-players=128').replace('simulation-distance=4','simulation-distance=5').replace('view-distance=4','view-distance=5')
        if mode=='field':
            import csv
            with cfg.layout.open(encoding='ascii',newline='')as srcfile:
                seeds={str(int(r['seed']))for r in csv.DictReader(srcfile)}
            if seeds!={(cfg.world/'seed.txt').read_text(encoding='ascii').strip()}:
                raise ValueError('World and routes must be from the same survey')
            prop='\n'.join(s for s in prop.splitlines() if not s.startswith('generator-settings='))+'\n'
            prop=prop.replace('minecraft:flat','minecraft:normal').replace('generate-structures=false','generate-structures=true')
            prop=prop.replace('level-seed=78540','level-seed='+next(iter(seeds)))
            prop=prop.replace('simulation-distance=5','simulation-distance=3').replace('view-distance=5','view-distance=3')
            shutil.copytree(cfg.world/'worlds/practice',work/'practice')
            shutil.copyfile(cfg.layout,work/'route.csv')
            (dest/'layout.sha256').write_text(digest(work/'route.csv')+'\n',encoding='ascii')
        (work/'server.properties').write_text(prop+'online-mode=false\nenforce-secure-profile=false\n',encoding='ascii')
        probe(work)
        if mode=='restart':
            shutil.copyfile(cfg.seed,work/'plugins/TrailFang.jar')
            (dest/'origin.sha256').write_text(digest(work/'plugins/TrailFang.jar')+'\n',encoding='ascii')
            server(cfg,work,dest,'archive',True)
            assert (work/'plugins/TrailFang/wolves.txt').is_file()
        shutil.copyfile(cfg.jar,work/'plugins/TrailFang.jar')
        (dest/'jar.sha256').write_text(digest(work/'plugins/TrailFang.jar')+'\n',encoding='ascii')
        if cfg.disable:
            with zipfile.ZipFile(cfg.jar)as z:settings=z.read('config.yml').decode()
            on='  mineral-armor-enabled: true'
            assert settings.count(on)==1
            target=work/'plugins/TrailFang'
            target.mkdir()
            (target/'config.yml').write_text(settings.replace(on,on.replace('true','false')),encoding='utf8')
        if mode=='origin':
            server(cfg,work,dest,'place',True)
            server(cfg,work,dest,'origin',True)
            return
        if mode!='restart':
            server(cfg,work,dest,mode)
            return
        file=work/'plugins/TrailFang/config.yml'
        settings=file.read_text(encoding='utf8')
        prev='    max-loaded-chunks: 25'
        if settings.count(prev)!=1:raise ValueError('Expected default chunk setting')
        for step,limit in [('disabled',0),('restore',2)]:
            file.write_text(settings.replace(prev,prev[:-2]+str(limit)),encoding='utf8')
            server(cfg,work,dest,step,True)
        print('ok restart',digest(cfg.jar)[:12],flush=True)


def server(cfg,work,dest,mode,saved=False):
    args=['java','-Xms280m','-Xmx2650m','-XX:ActiveProcessorCount=2','-Dchecks.mode='+mode,
          '-Dchecks.count='+str(cfg.count),'-Dchecks.offset='+str(cfg.offset),'-Dchecks.rate='+str(cfg.rate),
          '-Dchecks.exits='+str(cfg.exits).lower(),'-Dchecks.plans='+str(cfg.plans).lower(),'-Dchecks.warm='+str(cfg.warm),'-Dchecks.hold='+str(cfg.hold),'-Dchecks.routes='+str(cfg.routes).lower(),'-Dchecks.span='+str(cfg.span),'-Dchecks.disabled='+str(cfg.disable).lower(),'-Dchecks.settle='+str(cfg.settle),'-jar','server.jar','--nogui']
    log=dest/('server.log' if not saved else mode+'.log')
    with log.open('wb')as stream:
        process=subprocess.run(args,cwd=work,stdin=subprocess.DEVNULL,stdout=stream,stderr=subprocess.STDOUT,
                               timeout=2700,creationflags=getattr(subprocess,'BELOW_NORMAL_PRIORITY_CLASS',0))
    for path in work.glob('check-*.csv'):
        if not saved or path.name in ('check-restore.csv','check-origin.csv'):shutil.copyfile(path,dest/path.name)
    data=log.read_text(encoding='utf8',errors='replace')
    if process.returncode or 'CHECKS_OK '+mode not in data or 'ERROR]'in data or 'CHECKS_FAIL'in data:
        raise RuntimeError('See '+str(log))
    if mode not in ('recall','archive','disabled','restore') and 'CHECKS_READY '+mode+' ' not in data:
        raise RuntimeError('Chunks not ready')
    stamp = dict(mode=mode, disabled=cfg.disable, count=cfg.count, offset=cfg.offset,
                 rate=cfg.rate, sha256=digest(work/'plugins/TrailFang.jar'))
    if cfg.exits:
        assert 'CHECKS_EXITS ' in data and (work/'check-exits.csv').is_file()
    if cfg.plans:
        assert 'CHECKS_PLANS ' in data and (work/'check-plans.csv').is_file()
    if cfg.warm:
        assert 'CHECKS_WARM 220' in data
        stamp['warm']=220
    if mode=='restore' and cfg.hold:
        assert 'CHECKS_FREED '+str(cfg.hold) in data
        stamp['hold']=cfg.hold
    if mode=='field' and cfg.span!=320:stamp['span']=cfg.span
    if mode=='field' and cfg.settle!=240:stamp['settle']=cfg.settle
    (dest/(mode+'.json')).write_text(json.dumps(stamp,sort_keys=True)+'\n',encoding='ascii')
    print('ok',mode,stamp['sha256'][:12],flush=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for k in ('paper','jar','out'):parser.add_argument(k,type=Path)
    parser.add_argument('modes',nargs='+',choices=['armor','trial','recall','shore','cliff','banks','ravine','rims','climb','perch','shelf','crest','cove','cape','ford','skid','shoal','post','survey','restart','field','impact','origin'])
    parser.add_argument('--count',type=int,default=1)
    parser.add_argument('--span',type=int,choices=(320,960),default=320)
    parser.add_argument('--offset',type=int,default=0)
    parser.add_argument('--rate',type=int,default=20)
    parser.add_argument('--exits',action='store_true',help='Record active WaterExit pads during field checks (3.91.0 and later)')
    parser.add_argument('--plans',action='store_true',help='Also count cancelled planner jobs in cape trials')
    parser.add_argument('--warm',action='store_true',help='Leave the assembled cape or ford untouched for 220 ticks before each round')
    parser.add_argument('--routes',action='store_true',help='Include the route planner queue for cove or cape')
    parser.add_argument('--hold',type=int,choices=(0,220,660),default=0,help='Occupy both chunk tickets after requesting the archived seats')
    parser.add_argument('--disable',action='store_true')
    parser.add_argument('--seed',type=Path,help='Previous JAR used to save the original roster for restart')
    parser.add_argument('--layout',type=Path,help='Route CSV from select_fields.py')
    parser.add_argument('--settle',type=int,default=240,choices=(240,1200,2400),
                        help='Field only. Wait this many ticks for scheduled fluids before the map and first walk.')
    parser.add_argument('--world',type=Path,help='Surveyed test server folder with seed.txt and worlds/practice')
    c=parser.parse_args()
    if c.exits and c.modes!=['field']:parser.error('--exits needs field')
    if c.plans and (not c.routes or c.modes!=['cape']):parser.error('--plans needs cape with --routes')
    if c.warm and not set(c.modes)<={'cape','ford'}:parser.error('--warm is for cape or ford only')
    if c.hold and c.modes!=['restart']:parser.error('--hold is for restart only')
    if c.routes and not {'cove','cape'}.intersection(c.modes):parser.error('--routes is for cove or cape')
    if 'field' in c.modes:
        if c.modes!=['field'] or not c.layout or not c.world or c.count!=1 or c.offset!=0:
            parser.error('Use field on its own with --layout and --world and default count and offset')
    elif c.layout or c.world or c.settle!=240 or c.span!=320:parser.error('--layout, --world, --settle and --span are for field')
    if ('restart' in c.modes)!=(c.seed is not None):parser.error('Use --seed with restart')
    if not 1<=c.count<=24 or not 20<=c.rate<=150 or not 0<=c.offset<=48:parser.error('invalid rate, offset or count')
    if c.disable and c.modes!=['armor']:parser.error('--disable is for the armor check')
    # Pin one artifact across scenarios even if another build finishes meanwhile.
    with tempfile.TemporaryDirectory(prefix='trailchecks-') as tmp:
        jar=Path(tmp)/'Trial.jar'
        shutil.copyfile(c.jar,jar)
        c.jar=jar
        if c.seed:
            seed=Path(tmp)/'Previous.jar'
            shutil.copyfile(c.seed,seed)
            c.seed=seed
        for item in c.modes:test(c,item)
