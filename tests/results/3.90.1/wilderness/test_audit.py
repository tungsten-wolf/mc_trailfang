"""Small deterministic checks for the reported combat metrics."""
from collections import Counter
from unittest import TestCase,main
import csv,gzip,json,io
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from study import rows,write,digest
import frames
from paired import endings
from absent import verify_escorts
from ceiling import capacity

def trial(n,missing,loss,confirmed):
    return dict(seed=1,area='demo',team=n,style='test',run=0,tick=20,empty=0,homeTicks=20,
                wolfTicks=n*20-missing,deaths=loss,guardLoss=confirmed,outcome='LIMIT')

def hit(t,v,a,d=4000):
    return {'tick':str(t),'source':str(a),'victim':str(v),'damage':str(d),'type':'ENTITY_ATTACK'}

def sample(t,hp=40000):return {'tick':str(t),'hp':str(hp)}

class Audit(TestCase):
    def test_coat_is_not_health(self):
        from health import compress
        def run(events):
            return compress(('duo',dict(area='a',tick=t,slot=0,hp=v))for t,v in events)
        streams,proof=run([(1,40000),(4,40000),(8,40000),(12,35000),(16,35000)])
        self.assertEqual(streams['duo','a',0],[16,[[1,40000],[12,35000]]])
        self.assertEqual(proof['rows'],5)
        self.assertNotEqual(proof['expanded'],run([(1,40000),(4,35000),(8,35000),(12,35000),(16,35000)])[1]['expanded'])
        with self.assertRaises(AssertionError):run([(1,40000),(8,40000)])

    def test_plated_loss_requires_death(self):
        from coat_audit import losses
        row=dict(trial(3,21,2,1),escort=1,escortDeaths=0,escortLoss=0)
        tracks={0:sample(12),1:sample(20),2:sample(4,20000),3:sample(20)}
        losses('test',row,{0:13},tracks)
        self.assertEqual((row['lethal'],row['deaths'],row['unobserved']),((13,),1,1))
        self.assertEqual(set(row['lastKnown']),{2})
        with self.assertRaises(AssertionError):losses('bad',row,{0:13,2:5},tracks)
        with self.assertRaises(AssertionError):losses('early',row,{0:7},tracks)

    def test_coat_wear_order(self):
        from coat_audit import armor_events
        def event(t,i,kind,v):
            return dict(tick=t,slot=i,event=kind,value=v,source=-3)
        initial=[event(1,0,'START',0),event(1,1,'START',-1)]
        record=[*initial,event(2,0,'WEAR',6),event(3,0,'WEAR',8),event(9,0,'BROKEN',-1)]
        def verify(events,policy='guard'):
            r=dict(team=1,escort=1,tick=12)
            with patch('coat_audit.rows',return_value=events):
                armor_events(Path('.'),policy,{1:r},{1:[]},lambda e:1)
            return r
        r=verify(record)
        self.assertEqual([r[k] for k in ('guardTouched','guardWear','guardBreaks','escortWear')],[1,8,1,0])
        for trial in (record[:1],[*record,event(11,0,'WEAR',1)],[*record[:3],event(2,0,'WEAR',4)]):
            with self.assertRaises(AssertionError):verify(trial)
        with self.assertRaises(AssertionError):verify(record,'both')

    def test_duration_pairs(self):
        from duration import matrix,summarize
        batches=list(matrix())
        self.assertEqual(len(batches),64)
        self.assertEqual(len({k for k,l,c in batches}),32)
        self.assertEqual(Counter(l for k,l,c in batches if c[-1]),Counter(base=16,candidate=16))
        for i in range(0,len(batches),2):
            key,a,plan=batches[i]
            k,b,other=batches[i+1]
            self.assertEqual((key,plan[:-1]),(k,other[:-1]))
            self.assertNotEqual(a,b)
        samples=[(i*1000000,i*100000)for i in range(31,51)]
        self.assertEqual(summarize(samples),[40.5,49.,50.,4.05,4.9,5.,1])

    def test_armored_interaction(self):
        from stability import factorial,groups
        self.assertEqual(factorial([1,0,1,0])[-1],(-1,-1))
        self.assertEqual(factorial([0,0,0,1])[-1],(0,1))
        self.assertEqual(factorial([3,2,1,1])[-1],(-1,0))
        f=dict(ownerDead=0,won=1,both=1,wipe=0,killedByWolf=0,deaths=2,lethal=(10,20))
        data={'long':{1:dict(f,tick=30)},'short':{1:dict(f,lethal=(5,10),tick=10)}}
        k,cut,r=next(groups(data))
        self.assertEqual((cut,r['long']['lostBy'],r['short']['lostBy']),(10,1,2))
        self.assertNotIn('lostBy',data['long'][1])

    def test_active_swords(self):
        from sparring import decision_stream
        def row(t,p,destination,front,kind):
            return dict(tick=t,actor=p,lead=int((t%2==0)==(p==-2)),target=destination,
                        turn=25000,charge=700 if kind=='WAIT'else 1000,decision=kind,front=front)
        r=dict(team=6,escort=6,hostOpens=1,tick=6,helperStrikes=1,petStrikes=1,
               blockedByPack=0,petBlocks=2,blocked=0,events=[hit(4,6,-2)])
        log=[]
        for t,action in enumerate(['HOLD','HOLD','ATTACK','WAIT'],2):
            a=row(t,-2,6,0 if action=='HOLD'else 6 if action=='ATTACK'else -3,action)
            b=row(t,-1,1,-3,'WAIT')
            log.extend([a,b]if a['lead']else[b,a])
        home=decision_stream(r,log)[-2]
        self.assertEqual([home[k]for k in ('holds','episodes','heldMax','retryHit')],[2,1,2,1])
        for index,key,value in [(0,'turn',26001),(4,'front',1),(3,'target',7),
                                (1,'actor',-2),(0,'lead',0),(4,'front',7)]:
            bad=[e.copy()for e in log]
            bad[index][key]=value
            with self.assertRaises(AssertionError):decision_stream(r,bad)
        with self.assertRaises(AssertionError):decision_stream(r,log[:-2])

    def test_single_verdict(self):
        from parity import finish
        alive=dict(won=0,killed=0,dead=0,wipe=0,stopped=1)
        lava=dict(alive,dead=1,stopped=0)
        strike=dict(lava,killed=1)
        mutual=dict(strike,won=1)
        self.assertEqual(finish(mutual,mutual),'mutual')
        self.assertEqual(finish(alive,lava),'terrainRight')
        self.assertEqual(finish(strike,dict(alive,won=1)),'right')
        self.assertEqual(finish(alive,alive),'time')
        with self.assertRaises(AssertionError):finish(strike,alive)

    def test_early_relay(self):
        from parity import early
        r=early([(10,0),(21,1),(33,2),(50,1),(61,0)],50)
        self.assertEqual((r['hits'],r['teeth'],r['rapid'],r['relay']),(4,3,1,1))
        self.assertEqual(early([(80,1),(90,2)],79)['anyHit'],0)

    def test_response_order(self):
        from signals import analyse
        owner=hit(12,-2,6)
        counter=hit(12,6,0)
        frames={8:{-2:(0,0,0,0,-3,'OWNER'),6:(1000,0,0,0,-2,'BITE')}}
        def count(*events):
            stats,details=analyse(dict(tick=23,team=6,events=events,ownerDead=0,killedByPet=0,hitsPet=1),frames)
            return stats['response'],stats['instant'],details[0][-1]
        self.assertEqual(count(counter,owner),(0,0,-1))
        self.assertEqual(count(owner,counter),(1,1,0))
        self.assertEqual(count(owner,hit(22,6,0)),(1,0,10))
        self.assertEqual(count(owner,hit(23,6,0)),(0,0,-1))

    def test_force_ratios(self):
        from support import plans,IRON,DUOS
        for phase in ('','fresh','limited'):
            total=list(plans(True,extra=phase))
            pieces=[k for duo in DUOS for k in plans(True,extra=phase,duo=duo)]
            self.assertCountEqual(total,pieces)
            self.assertEqual(len(pieces),24 if phase else 16)
        for mode in IRON:
            groups=list(plans(True,meeting=mode))
            self.assertEqual(len(groups),8)
            self.assertTrue(all(case[1]=='dry' and case[4]=='fight' for key,case in groups))

    def test_stationary_denominator(self):
        from risk import seconds
        k=('1','test','10','dry','12','12')
        def at(x,hp):return x,0,0,hp,0,-1,'STANCE',1
        frame={-1:at(0,20000),-2:at(7000,20000),0:at(3500,8000),1:at(3501,8000),2:at(3000,24000)}
        death={(k,0):dict(kind='blade',last=40)}
        with TemporaryDirectory()as f:
            dest=Path(f)
            seconds(dest,{(k,20):frame,(k,40):frame},{k:[]},{k:dict(old_common=59)},death)
            record={r['subset']:(r['fatal'],r['samples'])for r in rows(dest/'seconds.csv.gz')}
            self.assertEqual(record['all'],('1','3'))
            self.assertEqual(record['critical-near'],('1','1'))
            self.assertEqual(record['critical-far'],('0','1'))

    def test_hidden_out_of_view(self):
        row=trial(3,18,3,0)
        row['outcome']='PACK'
        self.assertEqual(endings(row,[],{i:sample(12)for i in range(3)}),())
        self.assertEqual((row['deaths'],row['unobserved'],row['wipe'],row['outcome']),(0,3,0,'UNOBSERVED'))

    def test_mixed(self):
        row=trial(3,17,2,1)
        hits=[hit(1,0,-1,32000),hit(10,0,-1,8000),hit(6,1,-1,24000)]
        self.assertEqual(endings(row,hits,{0:sample(8,8000),1:sample(12,16000),2:sample(20)}),(10,))
        self.assertEqual((row['deaths'],list(row['lastKnown'])),(1,[1]))

    def test_late_damage_and_healing(self):
        row=trial(2,8,1,1)
        hits=[hit(1,1,-1,35000),hit(2,1,-1,5000),hit(4,0,-1,36000),hit(12,0,3)]
        self.assertEqual(endings(row,hits,{0:sample(12,4000),1:sample(20,1000)}),(12,))

    def test_suspect_counts(self):
        with self.assertRaises(AssertionError):
            endings(trial(1,2,1,1),[],{0:sample(12)})
        with self.assertRaises(AssertionError):
            endings(trial(2,6,1,1),[],{0:sample(12),1:sample(20)})
        with self.assertRaises(ValueError):
            endings(trial(1,10,1,1),[hit(3,0,-1,40000)],{0:sample(1)})

    def test_zero_last_sample(self):
        # Health in the final visible frame can already have dropped to
        # zero. The death came before the census in the last tick.
        row=trial(2,1,1,1)
        self.assertEqual(endings(row,[hit(20,0,-1,40000)],{0:sample(20,0),1:sample(20)}),(20,))
        self.assertEqual(row['unobserved'],0)

    def test_compact_frames(self):
        with TemporaryDirectory()as name,patch.object(frames,'CHUNK',5):
            for i,columns in enumerate(frames.LAYOUTS):
                root=Path(name)/str(i)
                root.mkdir()
                source=root/'tracks.csv.gz'
                with write(source)as f:
                    f.writerow(columns)
                    for j in range(17):
                        r=[9840117,'s01','6','dry',12,4*(j//3+1),j%3-1,
                           -220014+j,64000-j%3,-122,40000-j*4,0,0,1,-3,'PACK_SWAP']
                        f.writerow([*r,*[1 if c=='feral'else 6 for c in columns[16:]]])
                (root/'origin.json').write_text(json.dumps({'tables':{'tracks':digest(source)}}))
                output=root/'store'
                entry=frames.compress(root,output)
                target=output/source.name
                self.assertEqual(list(rows(target)),list(rows(source)))
                data=io.BytesIO()
                self.assertEqual(frames.verify(output,data),(17,entry['csv']))
                self.assertEqual(data.getvalue(),gzip.decompress(source.read_bytes()))
                self.assertEqual(frames.compress(root,output),entry)

    def test_compact_order(self):
        # Two records claiming the same input line must never be silently
        # interpreted as an empty spot or a lost wolf.
        lines=[','.join(frames.compact_header(frames.BASE)),
          '0,1,s01,6,dry,12,0,0,4,1,2,3,40000,0,0,1,-3,CHASE',
          '0,1,s01,6,dry,12,1,0,4,4,5,6,40000,0,0,1,-3,CHASE']
        with self.assertRaises(ValueError):list(frames.flatten(csv.DictReader(lines)))

    def test_spaced_bites(self):
        ticks=[5,6,15,23,85,86,87,140,151]
        self.assertEqual(capacity(ticks,[5],10),3)
        self.assertEqual(capacity(ticks,[5],0),5)
        self.assertEqual(capacity(ticks,[5,140],10),5)

    def test_round_to_zero(self):
        row=dict(team=2,escort=1,escortDeaths=0,escortChecks=100,tick=100,escortMoving=50,
                 escortWolfTicks=0,escortOther=0,guardOnGuard=0,escortOnEscort=0,
                 guardBiters=0,escortBiters=1,firstCross=-1,firstRetaliation=81,
                 guardPlayerHits=1,bladeDamage=4000,friendly=0,guardWolfHits=0,
                 guardWolfDmg=0,escortWolfHits=1,escortWolfDmg=0,blocked=0)
        earlier=hit(1,-1,0)
        rounded=hit(81,0,2,0)
        for prior in [hit(81,0,-1),hit(72,0,-1)]:
            verify_escorts(1,row,[earlier,prior,rounded],Counter())
            self.assertEqual(row['roundedCross'],1)
        for invalid in [hit(81,1,-1),hit(71,0,-1)]:
            with self.assertRaises(AssertionError):
                verify_escorts(1,row,[earlier,invalid,rounded],Counter())

    def test_exact_target(self):
        # A guard damaged the visiting player. An escort may only answer
        # that exact guard, and the receipt must still be recent.
        row=dict(team=2,escort=1,escortDeaths=0,escortChecks=100,tick=100,escortMoving=50,
                 escortWolfTicks=0,escortOther=0,guardOnGuard=0,escortOnEscort=0,
                 guardBiters=0,escortBiters=1,firstCross=-1,firstRetaliation=81,
                 guardPlayerHits=0,bladeDamage=0,friendly=0,guardWolfHits=0,
                 guardWolfDmg=0,escortWolfHits=1,escortWolfDmg=4000,blocked=0)
        verify_escorts(1,row,[hit(1,-1,0),hit(81,0,2)],Counter())
        for event in [hit(81,1,2),hit(82,0,2),hit(81,1,0)]:
            with self.assertRaises(AssertionError):
                verify_escorts(1,row,[hit(1,-1,0),event],Counter())

    def test_counter_order(self):
        from turn_audit import confirm
        row=dict(tick=10,dog=6,first=3,chosen=2,options=2,weak=1,age=3,action='SWAP',cosFirst='-400',cosChosen='804')
        log=[(7,6,-2),(10,2,6),(18,7,-2),(25,6,-2)]
        def test(label,d):
            return next(confirm(label,6,6,36,log,[d]))[2]
        data=test('order',row)
        self.assertEqual([data[k]for k in 'multi swap changedHit next12 other12 incoming26 original26'.split()],
                         [1,1,1,1,1,2,1])
        self.assertEqual(test('observe',dict(row,action='WOULD'))['swap'],0)
        self.assertEqual(test('angle4',dict(row,action='HOLD',chosen=3,cosChosen='-400'))['delayed'],1)
        for edit in [dict(action='HOLD'),dict(age=0),dict(weak=0),dict(cosChosen='-100'),dict(chosen=6),dict(options=1)]:
            with self.assertRaises(AssertionError):test('order',dict(row,**edit))

    def test_counter_samples(self):
        from angles import bearing,scan
        home=(0,0,-3)
        foe=(1000,0,-2)
        self.assertEqual(bearing(home,(500,0),foe)[0],'away')
        self.assertEqual(bearing(home,(1600,0),foe)[0],'toward')
        self.assertEqual(bearing(home,(1100,0),foe)[0],'overlap')
        samples={4:{-2:home,0:(500,0,-3),6:foe,7:(0,2500,-2)},12:{-2:home,6:(1750,0,-2)}}
        logs=[(5,0,6),(5,6,-2),(6,0,6),(8,1,6),(18,7,-2),(32,6,-2)]
        before,=scan(6,31,logs,samples)
        self.assertEqual([before[k]for k in 'event counter before after shift window same swapped threats rapid'.split()],
                         [1,6,4,12,750,0,1,1,1,1])
        after,=scan(6,32,logs,samples)
        self.assertEqual((after['window'],after['hits']),(1,2))

    def test_swap_order(self):
        from exchanges import stats
        # Same tick, two directions. Only the later event counts as an answer.
        r=dict(n=6,m=6,dead=[1,0],stop=51,fallen={6:35},
               hits=[[1,-1,-2,4000],[1,-2,-1,1600],
                     [2,2,6,4000],[2,6,-2,1920],[2,0,6,4000],
                     [12,7,-2,1920],[23,7,-2,1920],[33,1,6,4000],
                     [35,3,6,4000],[36,3,-1,900],[50,9,-2,1920]])
        s,marks=stats(r,0)
        self.assertEqual([m[5]for m in marks],[4,-1,-1,-1])
        self.assertEqual([s[f]for f in ('actors','hits','changes','terminalNew','windows',
                         'repliedThenOther','anotherBeforeDeath','anotherAfterDeath')],[3,4,2,1,3,1,1,1])
        back,logs=stats(r,1)
        self.assertEqual((back['hits'],back['fatal'],logs[0][2]),(1,0,3))

    def test_second_assignment(self):
        from gate_audit import examine
        def mark(dog,guard,held=0):
            return dict(tick='30',attacker=8,nextDog=dog,guard=guard,retained=held,gap=4000,reach=3750)
        # A pair of orders for a single reception. Only one of the two
        # awards precedes the next wolf hit, the other is concurrent.
        events=[(30,8,-2),(30,3,9),(32,4,10),(33,9,-2),(33,3,9)]
        choices=[mark(9,3,1),mark(10,4)]
        def audit(rows,end=44):
            return list(examine('relaygate',8,6,end,events,rows,[(31,3),(35,3),(37,6)]))
        [(side,r)]=audit(choices)
        self.assertEqual(side,'us')
        self.assertEqual([r[k]for k in 'initiators orders held ready screen marked before14 aimed14 doubles'.split()],
                         [1,2,1,1,1,2,1,1,1])
        self.assertEqual(audit(choices[:1])[0][1]['before14'],0)
        self.assertEqual(audit(choices,43)[0][1]['aimed14'],0)
        with self.assertRaises(AssertionError):audit([mark(9,3),mark(9,4)])
        with self.assertRaises(AssertionError):audit([mark(8,2)])
        with self.assertRaises(AssertionError):audit([mark(7,1)])
        with self.assertRaises(AssertionError):audit([mark(10,3),mark(9,3)])

    def test_trailing_partial_reply(self):
        from exchanges import stats
        r=dict(n=12,m=6,dead=[0,0],stop=80,fallen={},
               hits=[[20,0,12,4000],[20,12,-2,1920],[46,1,12,4000],
                     [55,13,-2,1920],[56,0,13,4000],[68,13,-2,1920],
                     [68,1,13,4000],[80,14,-2,1920]])
        s,marks=stats(r,0)
        self.assertEqual((s['hits'],s['windows'],s['answer26'],s['immediate']),(4,2,1,2))
        self.assertEqual((s['other26'],s['same26'],s['repliedThenOther']),(0,1,0))
        self.assertEqual([m[4]for m in marks],[1,1,0,0])
        self.assertEqual(marks[0][5],-1)

if __name__=='__main__':main()
