"""Build a two-guard relief trial; this file does not patch an installed plug-in.

Choose two visible, mobile guards after a quiet spell or a sword blow.
TRIAL_RELIEF is a diagnostic label in these experimental JARs alone.
"""
from pathlib import Path
from hashlib import sha256
import argparse,sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

# The windows are separated to be able to test pressure after a swing
# separately from searching for a way out of an extended stalemate.
KINDS={'replace':('swing','.55','14','26'),
       'reform':('stale','.55','17','30'),
       'reserve':('stale || swing','.43','17','28')}
OPS['swapInstrument']=('Motive',r'PACK_BITE, PACK_COVER,',r'TRIAL_RELIEF, \g<0>')
OPS['swapTest']=('Pack',r'  if\(!urgent && hazard==null && !bow && visible && s\.handoff\.leave\(',r'''  if(!urgent && hazard==null && !bow && visible && d>bite && d<7.5
       && role.rotation.replace(c,s,role,p,here,center,pf,t,d,front))return true;
\g<0>''')
CODE=r'''
    private record Next(UUID id, double price, double angle, double eta) {}
    private UUID firstIn, nextIn;
    private long since, release, lookForPair;

    private static boolean mobile(Companion c, Player p, Location a, Location b, long t) {
        var w = c.wolf;
        return c.sitHome != null && !c.restricted && !c.retreating && !c.returningHome && c.exile == null
                && w.getTarget() == p && w.isOnGround() && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
                && c.escape == null && !w.isLeashed() && !c.motion.airborne() && !c.reflex.leads(t) && !c.diving.active
                && w.getHealth() > MIN_HEALTH * c.maxHP() && Math.abs(a.getY() - b.getY()) < 1.1;
    }

    private void replacements(Companion c, Pack.Role role, Player p, Location b, long now, Vector front) {
        firstIn = nextIn = null;
        lookForPair = now + 4;
        Squad post = Squad.of(c);
        var blade = Might.held(p);
        List<Next> choices = new ArrayList<>();
        List<Might.Body> nearby = new ArrayList<>();
        boolean swing = false;
        long last = -9999;
        for (var entry : role.positions) {
            Companion m = c.app.pets.get(entry.id());
            if (m == null || m.sitHome == null || !post.members.contains(m) || m.wolf.getTarget() != p
                    || m.exile != null || !m.canFight() || !m.free() || m.returningHome || m.retreating) continue;
            var a = entry.at();
            var s = Pack.state(m);
            var history = s.enemy(p.getUniqueId());
            last = Math.max(last, history.ownBite);
            double d = a.distance(b);
            if (d > 8.2 || Math.abs(a.getY() - b.getY()) > 1.35 || !m.wolf.hasLineOfSight(p)) continue;
            if (now - history.direct <= 8) swing = true;
            if (Puddle.deep(m.wolf) || NarrowLane.unsafe(m, a)) continue;
            Might.Body body = Might.body(m);
            nearby.add(body);
            if (d <= 1.77 || d > 6.65 || now - history.direct < 11 || body.lasts(blade, null) < 1.95
                    || !mobile(m,p,a,b,now) || GuardDuty.webbed(a,m.wolf.getWidth()*.5)
                    || !Stride.inside(m,p,a)) continue;
            double eta = Math.max((d - 1.72) * 3.55, m.nextAttack - now);
            double x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
            double dot = (x * front.getX() + z * front.getZ()) / d;
            double price = eta + 10 * (1 - m.wolf.getHealth() / m.maxHP()) + Math.max(0, dot) * 5;
            choices.add(new Next(entry.id(),price,Math.atan2(z,x),eta));
        }
        boolean stale = now - last >= 38;
        if (!(CONDITION) || now - last < 10 || nearby.size() < 4 || choices.size() < 2) return;
        double hp = p.getHealth() + p.getAbsorptionAmount();
        double odds = Might.odds(nearby, Might.Foe.of(p, hp), blade, null);
        if (odds > 1.3 || odds > .94 && (!swing || hp > 14)) return;
        double best = Double.POSITIVE_INFINITY;
        for (int i=0; i<choices.size(); i++) {
            Next a = choices.get(i);
            for (int j=0; j<i; j++) {
                Next mate = choices.get(j);
                double gap = PvpTactics.angleDiff(a.angle, mate.angle);
                if (gap < .88 || Math.abs(a.eta - mate.eta) > 8) continue;
                double price = a.price + mate.price + Math.max(0,1.85-gap)*5;
                if (price < best) {
                    firstIn = a.id;
                    nextIn = mate.id;
                    best = price;
                }
            }
        }
        if (firstIn == null) return;
        since = now;
        release = now + DURATION;
        lookForPair = now + REST;
    }

    private static boolean readyMate(Companion c, Companion ally, Player p, Location b,long now) {
        if (ally==null || ally.sitHome==null || ally.exile!=null || !ally.free() || !ally.canFight()
                || ally.wolf.getTarget()!=p || ally.wolf.getWorld()!=b.getWorld() || !Squad.of(c).members.contains(ally)
                || !ally.wolf.hasLineOfSight(p)) return false;
        Location a = ally.wolf.getLocation();
        return a.distanceSquared(b)<7.6*7.6 && Math.abs(a.getY()-b.getY())<1.35;
    }

    boolean replace(Companion c,Pack.State s,Pack.Role role,Player p,Location a,Location b,
            Pathfinder nav,long now,double d,Vector front) {
        var cfg = c.app.cfg;
        if (c.sitHome == null || role.count < 4 || !cfg.squads || !cfg.concert || !cfg.guardSkirmish
                || cfg.wild || c.owner()!=null || now - s.started < 70 || !Concert.blade(p)
                || p.isInWater() || PvpTactics.holdingRanged(p) || !mobile(c,p,a,b,now)
                || !Stride.inside(c,p,a) || GuardDuty.webbed(a,c.wolf.getWidth()*.5)
                || NarrowLane.unsafe(c,a) || NarrowLane.unsafe(c,b)) return false;
        if (now >= lookForPair) replacements(c,role,p,b,now,front);
        UUID id = c.wolf.getUniqueId();
        if (now >= release || !id.equals(firstIn) && !id.equals(nextIn)) return false;
        var history=s.enemy(p.getUniqueId());
        if (history.direct>=since || history.ownBite>=since || c.nextAttack-now > 3.9*(d-1)+3) return false;
        var ally=c.app.pets.get(id.equals(firstIn)?nextIn:firstIn);
        if (!readyMate(c,ally,p,b,now)) return false;
        double lead=Math.clamp((d-1.5)*3.7,1.5,8), r=1.15/d;
        Location aim=new Location(a.getWorld(),
                b.getX() + (a.getX()-b.getX())*r + Math.clamp(role.drift.x*lead,-1.38,1.38),
                a.getY(),
                b.getZ() + (a.getZ()-b.getZ())*r + Math.clamp(role.drift.z*lead,-1.38,1.38));
        Location step=Cling.way(c,s,p,a,aim,now);
        if (step==null || !Bank.land(a,step) || NarrowLane.unsafe(c,step) || Spill.water(step)
                || DropRim.open(step,2) || c.hazardAt(step) || a.distanceSquared(step)<.06
                || !Precision.steer(c.wolf,step,Math.min(Pace.WALK,cfg.chaseSpeed))) return false;
        Pack.hold(s,nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.turns.track(s,step,now);
        s.avoiding=s.flank=false;
        s.next=0;
        return s.motive.set(Motive.Why.TRIAL_RELIEF,now);
    }
'''
for mode,(condition,hp,duration,rest)in KINDS.items():
    body=CODE.replace('CONDITION',condition).replace('MIN_HEALTH',hp).replace('DURATION',duration).replace('REST',rest)
    OPS[mode]=('Rotation',r'final class Rotation \{',r'\g<0>'+body)
    COMBOS[mode]=['swapInstrument','swapTest',mode]

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=KINDS)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),a.mode,a.output)
    hashes={k:v for v,k in (r.split()for r in (HERE/'replacement.sha256').read_text().splitlines())}
    assert sha256(a.output.read_bytes()).hexdigest()==hashes[a.mode]
