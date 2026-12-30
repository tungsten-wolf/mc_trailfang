"""Experimental fatigue relief only. Each JAR is built from a clean 3.90.1 tree.

The controls never edit the release sources. A reserve can free a wounded
sentry without changing a bite, player damage, reach, speed or collisions.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

KINDS=('peel','resetline','wing')
OPS['peelMeter']=('Motive',r'PACK_BITE, PACK_COVER,',r'TRIAL_PEEL, \g<0>')
# 1. Lift just the nearby dry-land veto; the remaining tests, destination
#    selection and timer in Handoff are identical to the candidate.
OPS['peelGate']=('Handoff',r'if \(home != null && gap < 18 \* 18 && role\.count >= 3 && !w\.isInWater\(\) && !p\.isInWater\(\) && !burned\) \{',r'''boolean spare=false;
        \g<0>''')
OPS['peelMate']=('Handoff',r'!Spill\.water\(pool\.at\(\)\)\)\s+return false;',r'''!Spill.water(pool.at())) {
                if (!risk && spent && role.count>=5 && now-h.direct<=80 && w.getHealth()<=.40*c.maxHP()
                        && role.siege.toll.escorts(now)>0 && c.app.cfg.squads && c.app.cfg.concert) {
                    for (var mate:Squad.of(c).members) {
                        if (ready(c,mate,p,b,20.25,.60)) { spare=true; break; }
                    }
                }
                if (!spare) return false;
            }''')
OPS['peelBit']=('Handoff',r'    private Location goal;',r'''\g<0>
    boolean observed;''')
OPS['peelStart']=('Handoff',r'        var w = c\.wolf;\n        if \(c\.sitHome',r'''        observed = false;
\g<0>''')
OPS['peelAllowed']=('Handoff',r'if \(!spare\) return false;',r'''\g<0>
                observed=true;''')
OPS['peelShow']=('Pack',r'&& s\.handoff\.leave\(c,s,role,p,here,center,pf,t,d,bite\)\)return true;',r'''&& s.handoff.leave(c,s,role,p,here,center,pf,t,d,bite)){
   if(s.handoff.observed)s.motive.set(Motive.Why.TRIAL_PEEL,t);
   return true;
  }''')
PAIR=r'''
    private static boolean ready(Companion c, Companion mate, Player p, Location b, double range, double hp) {
        var v=mate.wolf;
        if (mate==c || mate.sitHome==null || !mate.canFight() || v.isLeashed() || mate.restricted
                || v.getTarget()!=p || mate.exile!=null || mate.retreating || mate.returningHome
                || v.getWorld()!=b.getWorld() || v.getHealth()<hp*mate.maxHP() || v.isInLava()
                || v.getFireTicks()>0 || v.isUnderWater() || mate.diving.active || v.isSitting()) return false;
        Location m=v.getLocation();
        return m.distanceSquared(b)<=range && Math.abs(b.getY()-m.getY())<1.3 && v.hasLineOfSight(p);
    }
'''
OPS['peelHelper']=('Handoff',r'final class Handoff \{',r'\g<0>'+PAIR)
COMBOS['peel']=['peelMeter','peelBit','peelStart','peelGate','peelMate','peelAllowed','peelShow','peelHelper']
# 2. Delay immediate re-entry. 3. Also let the dog move behind a healthy
#    packmate on the same side of the player and react before the next swing.
# In both, first yield to emergencies and the imminent bite checks in leave().
CODE=r'''
    private long restUntil=-1, guided=-10;
    private Location exit;
    private boolean rest(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Location home,
            Pathfinder nav, long now, double d, boolean spent, boolean risk) {
        boolean wing=WING;
        var w=c.wolf;
        var h=s.enemy(p.getUniqueId());
        if (!spent || risk || home==null || !c.app.cfg.squads || !c.app.cfg.concert || role.count<5
                || w.getHealth()>.4*c.maxHP() || d>6.9 || w.isSitting() || !w.isInWater() && NarrowLane.unsafe(c,a))
            return false;
        if (now>restUntil && (d>5.6 || role.siege.toll.escorts(now)==0 || !wing && now-h.direct>80)) return false;
        // No crossing the blade to reach the reserve. It must be actively
        // fighting the same player within one short stride, on a usable level.
        Location cover=null;
        double best=Double.POSITIVE_INFINITY;
        for (var mate:Squad.of(c).members) {
            if (!ready(c,mate,p,b,wing?25:20.25,wing?.54:.60)) continue;
            Location m=mate.wolf.getLocation();
            double cost=m.distanceSquared(b)+.55*m.distanceSquared(a)+Math.max(0,mate.nextAttack-now)*.40;
            if (cost<best) { cover=m; best=cost; }
        }
        if (cover==null) return false;
        boolean fresh=now>restUntil;
        if (d>=5.15 && !w.isInWater() && !Rotation.approaching(role,a,b) && Landing.safeStep(a)) {
            if (fresh) return false;
            Pack.hold(s,nav);
            s.stride.reset();
            s.precision.fine.clearGuide();
            s.avoiding=s.flank=false;
            s.next=0;
            return s.motive.set(Motive.Why.TRIAL_PEEL,now);
        }
        if (d>6.25 && !w.isInWater()) return false;
        if (now-guided<5 && exit!=null && s.goal==exit && exit.distanceSquared(b)>d*d+.6
                && exit.distanceSquared(home)>1.5 && a.distanceSquared(exit)>.20 && send(c,s,p,a,exit,nav,now))
            return s.motive.set(Motive.Why.TRIAL_PEEL,now);
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),length=Math.hypot(x,z);
        if (length<.15) return false;
        x/=length;z/=length;
        double cx=cover.getX()-b.getX(),cz=cover.getZ()-b.getZ();
        double turn=wing ? Math.clamp(Math.atan2(x*cz-z*cx,x*cx+z*cz),-1.05,1.05) : 0;
        // Prefer a dry step. If all safe exits still have water, use the
        // same swim and collision checks that normally apply on this bank.
        int passes=w.isInWater()?2:1;
        for (int pass=0;pass<passes;pass++) {
            for(int i=0;i<8;i++){
                double t=turn+s.side*((i+1)/2)*(i%2==0?.46:-.46);
                if (Math.abs(t)>1.37) continue;
                double dx=x*Math.cos(t)-z*Math.sin(t),dz=z*Math.cos(t)+x*Math.sin(t);
                double step=i<4?2.31:1.48;
                Location q=a.clone().add(dx*step,0,dz*step);
                if(!Traversal.loaded(q) || !Stride.inside(c,p,q) || q.distanceSquared(home)<1.5
                        || DropRim.open(q.clone().add(dx,0,dz),2) || NarrowLane.unsafe(c,q)
                        || pass==0 && Spill.water(q) || pass==1 && !Spill.water(q)) continue;
                if (send(c,s,p,a,q,nav,now)) {
                    guided=now;
                    exit=goal;
                    if (fresh) restUntil=now+(wing?62:45);
                    return s.motive.set(Motive.Why.TRIAL_PEEL,now);
                }
            }
        }
        return false;
    }
'''
OPS['peelClear']=('Handoff',r'        last = -30;',r'''\g<0>
        exit=null;
        restUntil=-1;
        guided=-10;''')
OPS['peelRest']=('Handoff',r'        boolean burned =',r'''        if (rest(c,s,role,p,a,b,home,nav,now,d,spent,risk)) return true;
\g<0>''')
for name in ('resetline','wing'):
    OPS[name]=('Handoff',r'final class Handoff \{',r'\g<0>'+PAIR+CODE.replace('WING',str(name=='wing').lower()))
    COMBOS[name]=['peelMeter','peelClear','peelRest',name]

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('kind',choices=KINDS)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),a.kind,a.output)
    refs={name:sig for sig,name in (r.split() for r in (HERE/'handover.sha256').read_text().splitlines())}
    assert sha256(a.output.read_bytes()).hexdigest()==refs[a.kind]
