"""Move towards the next visible wolf after an actual bite. Optionally keep
one unspent, immediately relevant counter instead of overwriting it. No branch
creates an attack, modifies reach, transfers a grudge or renews a timer.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from picket import configure as setup,OPS,COMBOS,build_control,ROOT,HERE
LABELS=('gate','reservebite','relaygate')

def configure():
    setup()
    OPS['backstop']=('PackRelations',r'    static Wolf threat\(Companion c, Player foe, long now\) \{',r'''    private record Record(UUID owner,UUID target,long expires) {}
    private static final boolean RETAIN=false;
    private static final boolean GUARD=false;
    private static final Map<Companion,Record> standby=new WeakHashMap<>();
    private static final Map<Wolf,Long> seenBite=new WeakHashMap<>();
    private static java.util.function.Consumer<Object[]> gateObserver=x->{};

    // Read the same per-wolf incident that counter() will check. No copying
    // another guard's ticket and no restoration of a spent response.
    private static boolean relevant(Companion c,Wolf next,long now) {
        Hit prior=fights.get(c);
        return prior!=null && prior.pet.equals(next.getUniqueId()) && prior.end>now
                && c.nextAttack<=now+9 && opponent(c,next);
    }

    private static boolean coming(Wolf next,Player owner,Player foe) {
        return next.isValid() && !next.isDead() && next.isTamed() && next.getTarget()==owner
                && foe.getUniqueId().equals(next.getOwnerUniqueId()) && owner.canSee(next)
                && owner.getWorld()==next.getWorld() && next.getLocation().distanceSquared(owner.getLocation())<20.25;
    }

    // Elected only by a real, visible bite on the handler. The first
    // attacker has to recover, while other wolves may be running in.
    private void assignNext(Wolf first,Player owner,Player foe,long now) {
        if (!exposed(owner,foe) || !app.cfg.concert || !app.cfg.guardSkirmish) return;
        Location home=owner.getLocation(), danger=first.getLocation();
        Map<Squad,List<Companion>> present=new java.util.LinkedHashMap<>();
        for (Companion c:app.pets.values()) {
            Wolf w=c.wolf;
            if (!c.ownerId.equals(owner.getUniqueId()) || c.sitHome==null || w.getTarget()!=foe
                    || !ready(c) || !enemy(c,foe) || !separate(c,first,foe.getUniqueId())) continue;
            standby.remove(c);
            if (!w.hasLineOfSight(first) || w.getLocation().distanceSquared(danger)>=64
                    || w.getHealth()<c.maxHP()*.28 || !w.isOnGround() && !w.isInWater()
                    || w.isUnderWater() || w.isInLava() || w.getFireTicks()>0) continue;
            present.computeIfAbsent(Squad.of(c),k->new ArrayList<>()).add(c);
        }
        if (present.isEmpty()) return;
        List<Wolf> coming=new ArrayList<>();
        for (Entity e:owner.getNearbyEntities(4.5,2,4.5))
            if (e instanceof Wolf next && next!=first && coming(next,owner,foe)) coming.add(next);
        coming.sort(java.util.Comparator.comparingDouble(w->{
            Location a=w.getLocation();
            if (a.getWorld()!=home.getWorld()) return 999;
            double wait=Math.max(0,seenBite.getOrDefault(w,now-99)+app.cfg.attackTicks-now);
            double d=a.distance(home);
            Vector u=home.toVector().subtract(a.toVector()).multiply(1.0/Math.max(.5,d));
            return d + wait*.13 - Math.clamp(u.dot(w.getVelocity()),-.2,.2)*2;
        }));
        for (List<Companion> group:present.values()) {
            int n=group.size()>=7?2:group.size()>=3?1:0;
            for (Wolf next:coming) {
                if (n==0) break;
                double best=Double.POSITIVE_INFINITY;
                Companion chosen=null;
                for (Companion c:group) {
                    Wolf w=c.wolf;
                    if (standby.containsKey(c) || !w.hasLineOfSight(next) || !separate(c,next,foe.getUniqueId())
                            || !GUARD && !relevant(c,next,now)) continue;
                    Location a=next.getLocation(),p=w.getLocation();
                    double d=p.distance(a);
                    if (d>4.8 || Math.abs(a.getY()-p.getY())>1.15) continue;
                    double score=d+(RETAIN && relevant(c,next,now)?-1.8:0)
                            +(Tactics.touches(w,foe) && !CombatRules.waitHit(c,foe)?2.2:0)
                            +(p.distanceSquared(home)>a.distanceSquared(home)?1.1:0);
                    if (score<best){best=score;chosen=c;}
                }
                if (chosen==null) continue;
                standby.put(chosen,new Record(foe.getUniqueId(),next.getUniqueId(),now+14));
                gateObserver.accept(new Object[]{first,next,chosen.wolf,RETAIN && relevant(chosen,next,now),
                        next.getLocation().distance(home),chosen.wolf.getLocation().distance(next.getLocation())});
                n--;
            }
        }
    }

    private static boolean keepPrior(Companion pet,Hit prior,UUID foe,long now) {
        if (!RETAIN || prior==null || !prior.owner.equals(foe)) return false;
        Record r=standby.get(pet);
        return r!=null && r.expires==now+14 && prior.pet.equals(r.target)
                && Bukkit.getEntity(r.target) instanceof Wolf w && relevant(pet,w,now);
    }

    static Wolf backup(Companion c,Player foe,long now) {
        if (!GUARD) return null;
        Record r=standby.get(c);
        if (r==null || r.expires<=now || !r.owner.equals(foe.getUniqueId())
                || !ready(c) || !enemy(c,foe)) return null;
        Player owner=c.owner();
        return owner!=null && Bukkit.getEntity(r.target) instanceof Wolf next && coming(next,owner,foe)
                && separate(c,next,foe.getUniqueId()) && c.wolf.hasLineOfSight(next) ? next:null;
    }

\g<0>''')
    OPS['waveCall']=('PackRelations',r'        List<Companion> witnesses = assist .+?;',r'''        if (direct && attacker instanceof Wolf w) seenBite.put(w,app.time);
        if (assist) assignNext((Wolf)attacker,(Player)event.getEntity(),player,app.time);
\g<0>''')
    OPS['keepPrior']=('PackRelations',r'            Hit prior = fights.get\(pet\);',r'''\g<0>
            if (assist && keepPrior(pet,prior,id,app.time)) continue;''')
    OPS['spareNext']=('PackRelations',r'            if \(assist && pet.sitHome != null && pet.wolf.getTarget\(\) == player',r'''            if (assist && !(standby.containsKey(pet) && standby.get(pet).expires==app.time+14
                    && standby.get(pet).owner.equals(id)) && pet.sitHome != null && pet.wolf.getTarget() == player''')
    OPS['guardNext']=('PackRelations',r'boolean GUARD=false;',r'boolean GUARD=true;')
    OPS['stayReady']=('PackRelations',r'boolean RETAIN=false;',r'boolean RETAIN=true;')
    OPS['backUp']=('PackCover',r'        Wolf rival = PackRelations\.threat\(c, foe, now\);',r'''\g<0>
        boolean second=rival==null;
        if (second) rival=PackRelations.backup(c,foe,now);''')
    OPS['blockRun']=('PackCover',r'        Location to = Cling\.way\(c, s, foe, here, q, now\);',r'''        if (second) {
            if (d<.85) return false;
            double step=Math.clamp(d-.62,.82,2.1), offset=side<0?-.17:.17;
            q=home.clone().add((-x*step-z*offset)/d,0,(-z*step+x*offset)/d);
            q.setY(here.getY());
            if ((here.getX()-home.getX())*(q.getX()-home.getX())
                    +(here.getZ()-home.getZ())*(q.getZ()-home.getZ())<-.28) return false;
        }
\g<0>''')
    OPS['tagNext']=('Motive',r'PACK_SWAP, PET_SCREEN,',r'\g<0> TRIAL_GATE,')
    OPS['markNext']=('PackCover',r'return s\.motive\.set\(Motive\.Why\.PET_SCREEN, now\);',
                     r'return s.motive.set(second?Motive.Why.TRIAL_GATE:Motive.Why.PET_SCREEN, now);')
    same=['lessProtected','backstop','waveCall','keepPrior','spareNext','backUp','blockRun','tagNext','markNext']
    COMBOS['gate']=[*same,'guardNext']
    COMBOS['reservebite']=[*same,'stayReady']
    COMBOS['relaygate']=[*same,'guardNext','stayReady']

if __name__=='__main__':
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('variant',choices=LABELS)
    parser.add_argument('output',type=Path)
    parser.add_argument('--source',type=Path,default=ROOT)
    parser.add_argument('--builder',type=Path,default=ROOT)
    cfg=parser.parse_args()
    configure()
    build_control(cfg.source.resolve(),cfg.builder.resolve(),cfg.variant,cfg.output)
    stamp=HERE/'backstop.sha256'
    if stamp.is_file():
        mapping={k:v for v,k in (line.split()for line in stamp.read_text(encoding='ascii').splitlines())}
        assert sha256(cfg.output.read_bytes()).hexdigest()==mapping[cfg.variant]
