"""Observe when a seated defender actually joins. Never assume every wolf
was already sent to attack at tick six. These data are recorded by RidgeLab
only for the logout experiments with one or both packs wearing coats.
"""
from argparse import ArgumentParser
from collections import defaultdict
from statistics import median
from study import HERE,META,rows,write

COLS='startPost seated6 guard6 contact6 openingVictims freeWaiting firstPost160 lock160 direct2 opening'.split()


def check(folder, armor, games, hits, tag):
    logs=defaultdict(lambda:defaultdict(dict))
    for row in rows(folder/'posture.csv.gz'):
        k=tag(row)
        result=games[k]
        t,i=map(int,(row['tick'],row['slot']))
        item=tuple(int(row[n])for n in ('seated','post','foe'))
        assert 1<=t<=min(160,result['tick']) and 0<=i<result['team']
        assert set(item)<={0,1}
        store=logs[k][i]
        if store:
            prev=next(reversed(store))
            assert prev<t and (t==6 or store[prev]!=item)
        store[t]=item
    assert logs.keys()==games.keys()
    for k,slots in logs.items():
        v=games[k]
        assert slots.keys()==set(range(v['team']))
        direct=[]
        touched=set()
        for hit in hits[k]:
            if int(hit['source'])!=-1 or not 0<=int(hit['victim'])<v['team']:continue
            if int(hit['tick'])==1:touched.add(int(hit['victim']))
            if hit['type']=='ENTITY_ATTACK':
                direct.append((int(hit['tick']),int(hit['damage'])))
        assert direct and direct[0][0]==1 and 0 in touched
        first=set()
        on_duty=set()
        resting=set()
        engaged=set()
        lock=[]
        posts=set()
        for i,stream in slots.items():
            assert 1 in stream and 6 in stream, (k,i)
            if stream[1][1]:first.add(i)
            sit,post,focus=stream[6]
            if post:on_duty.add(i)
            else:
                assert armor in ('guard','both') and sit and not focus,(k,i)
                resting.add(i)
            if focus:engaged.add(i)
            for t,(_,duty,enemy)in stream.items():
                if enemy:lock.append(t)
                if duty:posts.add(i)
        got=min(lock,default=-1)
        assert got==(v['firstLock'] if v['firstLock']<=160 else -1)
        assert len(on_duty)+len(resting)==v['team']
        v.update(startPost=len(first), seated6=len(resting), guard6=len(on_duty),
                 contact6=len(engaged), openingVictims=len(touched),
                 freeWaiting=len(resting-touched), firstPost160=len(posts),
                 lock160=got, direct2=direct[1][0] if len(direct)>1 else -1, opening=direct[0][1])


def overview(label, data):
    def field(key):return [v[key]for v in data.values()]
    def typical(key):
        times=[t for t in field(key) if t>0]
        return median(times) if times else '-'
    print(label,'battles',len(data),'slots',sum(field('team')),'post6',sum(field('guard6')),
          'waiting6',sum(field('seated6')),'not hit on t1',sum(field('freeWaiting')),
          'target6',sum(field('contact6')),'opening',sorted(set(field('opening'))),
          'lock',sum(t>0 for t in field('firstLock')),'median',typical('firstLock'),
          'median second sword',typical('direct2'),
          'locked within 1t of second hit',sum(v['direct2']>0 and v['direct2']<=v['firstLock']<=v['direct2']+1 for v in data.values()))


def export(suite,labels):
    from armored import HOME,read
    dst=HOME/suite
    dst.mkdir(parents=True,exist_ok=True)
    with write(dst/'readiness.csv.gz')as out:
        out.writerow([*META,'feral','escort','arm',*COLS,'firstLock','firstBite','end'])
        for label in labels:
            data=read(suite,label)
            overview(label,data)
            for k,v in sorted(data.items()):
                out.writerow([*k,label,*[v[f]for f in COLS],v['firstLock'],v['firstBite'],v['tick']])


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=('first','fresh','limited'),default='first')
    p.add_argument('--labels',nargs='+',default=['guard','escort','both'])
    opt=p.parse_args()
    export(opt.suite,opt.labels)
