"""Compare experimental movement and assignment with the same guard encounter.

Never overwrite calibrated base/candidate archives. The repeat uses the
unmodified candidate and the same probe settings as all experimental builds.
"""
from argparse import ArgumentParser,Namespace
from collections import Counter,defaultdict
import json
from pathlib import Path
from study import HERE,META,rows,write,digest
from support import run,freeze
from skirmish import inputs,tag,verify,export
from meetings import window
from parity import coordinates
from paired import strata
from picket import LABELS
from contested import inspect

from turns import LABELS as TURN_LABELS
from backstop import LABELS as BACKUP
TRIALS=('repeat',*LABELS,*TURN_LABELS,*BACKUP)
SCORES=('ownerDead cleanWin deaths lostBy wipe escortDeaths both guardWolfHits escortWolfHits '
        'hitsPet petBy biteBy pet80 guard80 rapidPairsBy changedBiterBy bothMobile aimed '
        'countered teammate cover line lineCount').split()

def expected(label):
    if label in ('repeat','candidate','base'):
        return json.loads((HERE/'skirmish'/('candidate'if label=='repeat'else label)/'origin.json').read_text())['jar']
    stamp='backstop.sha256' if label in BACKUP else 'turns.sha256' if label in TURN_LABELS else 'picket.sha256'
    return {k:v for v,k in (r.split() for r in (HERE/stamp).read_text().splitlines())}[label]

def collect(cfg,label):
    assert label in TRIALS
    jar=cfg.repeat_jar if label=='repeat' else cfg.jars/('team-picket-'+label+'.jar')
    assert digest(jar)==expected(label)
    out=HERE/('camp-'+cfg.mode)/label
    raw=cfg.raw/cfg.mode/label
    args=Namespace(jar=jar,raw=raw,meeting=cfg.mode,label=label,screen_trial=True,
        paper=cfg.paper,worlds=cfg.worlds,jobs=cfg.jobs,rivals=True,defend=False,
        out=out,extra='',duo='',armor='',solo=None,pack=raw)
    if not out.exists():
        run(args)
        freeze(args)
    if not (HERE/('meet-'+cfg.mode)/label).exists():export(args)

def covered(r,orders,label):
    log=r['events']
    n=r['team']
    choices=[]
    for i,e in enumerate(log):
        v,w=int(e['victim']),int(e['source'])
        if (v==-2 or 0<=v<n) and w>=n and e['type']=='ENTITY_ATTACK':choices.append((i,e))
    assert len(choices)==len(orders)
    for (i,e),order in zip(choices,orders):
        assert all(e[x]==order[x]for x in ('tick','victim','source','seed','area','team'))
        mask=int(order['orderMask'])
        assert 0<=mask<1<<n
        assert mask.bit_count()<=(4 if label in ('staymark','closeguard')else 2)
        if e['victim']!='-2' or not mask:continue
        r['assign']+=1
        r['helpers']+=mask.bit_count()
        r['wide']+=int(mask.bit_count()>2)
        if int(e['tick'])+25>r['tick']:continue
        r['full']+=1
        for v in log[i+1:]:
            if int(v['tick'])>=int(e['tick'])+26:break
            who=int(v['source'])
            if 0<=who<n and mask&(1<<who)and v['victim']==e['source']:
                r['converted']+=1
                break
    assert r['converted']<=r['full']<=r['assign']<=r['hitsPet']

def read(mode,label):
    folder=HERE/('meet-'+mode)/label
    assert json.loads((folder/'origin.json').read_text())['jar']==expected(label)
    records=verify(folder)
    assert len(records)==248
    frames=defaultdict(Counter)
    for e in rows(folder/'tracks.csv.gz'):
        k=tag(e)
        if 0<=int(e['slot'])<records[k]['team']:frames[k][e['why']]+=1
    orders=defaultdict(list)
    if label in TRIALS:
        info=json.loads((HERE/('camp-'+mode)/label/'source.json').read_text())
        assert info['screenTrial']and info['cover']
        assert bool(info.get('turns'))==(label in TURN_LABELS)
        assert bool(info.get('gate'))==(label in BACKUP)
        for o in inputs(folder,'cover'):orders[tag(o)].append(o)
    for k,r in records.items():
        inspect(r,mode)
        for f in 'assign wide helpers full converted'.split():r[f]=0
        if label in TRIALS:covered(r,orders[k],label)
        r['bothMobile']=int(min(r['ownerWalk'],r['enemyWalk'])>1000 and min(r['ownerInput'],r['enemyInput'])>0)
        r['lineCount']=frames[k]['TRIAL_LINE']+frames[k]['TRIAL_GATE']
        r['line']=int(r['lineCount']>0)
        r['cover']=int(frames[k]['PET_SCREEN']>0)
        if label not in ('lineguard','closeguard','gate','relaygate'):assert not r['line']
        r['countered']=r['teammate']=0
        for i,e in enumerate(r['events']):
            w=int(e['source'])
            if e['victim']!='-2' or w<r['team'] or int(e['tick'])+25>r['tick']:continue
            countered=False
            for v in r['events'][i+1:]:
                if int(v['tick'])>=int(e['tick'])+26:break
                a,b=int(v['source']),int(v['victim'])
                if not countered and 0<=a<r['team'] and b==w:
                    r['countered']+=1
                    countered=True
                if countered and a>=r['team'] and a!=w and b==-2:
                    r['teammate']+=1
                    break
    print(mode,label,'lines',sum(r['lineCount']for r in records.values()),'wide',sum(r['wide']for r in records.values()))
    return records,coordinates(folder,records)

def compare(cfg):
    out=HERE/'screens'/cfg.mode
    out.mkdir(exist_ok=True,parents=True)
    origin=None
    mode=cfg.mode
    records={}
    details='assign helpers wide full converted'.split()
    for label in ['base','candidate',*cfg.labels]:
        if cfg.paper and label in TRIALS:collect(cfg,label)
        records[label],positions=read(mode,label)
        if origin is None:origin=positions
        assert origin==positions
        if label not in TRIALS:continue
        with write(out/(label+'-cases.csv.gz'))as table:
            table.writerow([*META,'escort',*SCORES,*details])
            for k,r in sorted(records[label].items()):
                x=window(r,r['tick'])
                table.writerow([*k,*(x[q]for q in SCORES+details)])
    for label in cfg.labels:
        refs=['base','candidate']+(['repeat'] if label!='repeat' and 'repeat'in records else [])
        for ref in refs:
            groups=defaultdict(list)
            for k,item in records[label].items():
                control=records[ref][k]
                t=min(control['tick'],item['tick'])
                pair=k[:2],window(control,t),window(item,t)
                for scope in ['all',k[-2]+'v'+k[-1],k[3]]:groups[scope].append(pair)
            keys=SCORES+(details if ref=='repeat'else [])
            with write(out/(ref+'-'+label+'.csv.gz'))as table:
                table.writerow('scope pairs sites metric a b up down delta lo hi'.split())
                for scope,group in sorted(groups.items()):
                    for row in strata(group,keys):
                        table.writerow([scope,*row])
                        if scope=='all'and row[2] in ('ownerDead','deaths','cleanWin'):
                            print(mode,ref,label,*row)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=['duel','engage','posts'])
    p.add_argument('labels',nargs='+',choices=TRIALS)
    for key in ('raw','paper','worlds','jars','repeat-jar'):p.add_argument('--'+key,type=Path)
    p.add_argument('--jobs',type=int,default=1)
    c=p.parse_args()
    if c.paper and not all((c.raw,c.worlds,c.jars,c.repeat_jar)):p.error('pass --raw, --worlds, --jars and --repeat-jar')
    if len(c.labels)!=len(set(c.labels)):p.error('repeated labels')
    compare(c)
