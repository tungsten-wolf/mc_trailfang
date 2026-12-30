"""Build the dry stair traversal variant in a fresh output file."""
from pathlib import Path
import argparse,hashlib,sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT
OPS['budget']=('Pack',r'  final Rotation rotation=new Rotation\(\);',r'''\g<0>
  long stepBudget;''')
OPS['probe']=('Pack',r' UUID foe; boolean controlling,flank;',r'''\g<0>
  long stepProbe,descent;''')
OPS['descend']=('DropRim',r'    static boolean guard\(',r'''    /** Try a natural staircase before turning away from the edge. */
    private static boolean descend(Companion c, Pack.State s, Player foe, Location a, Location b,
                                   Pathfinder nav, long now) {
        if (s.stepProbe>now || !Stride.inside(c, foe, b) || !Traversal.loaded(b)
                || c.wolf.getTarget()!=foe || !c.wolf.isOnGround() || c.wolf.isInWater()
                || c.motion.airborne() || foe.isGliding() || c.wolf.getHealth() < .42*c.maxHP()) return false;
        var pack=Pack.role(foe,c.ownerId);
        if (pack.stepBudget>now || !c.app.reservePath())return false;
        s.stepProbe=now+23;
        pack.stepBudget=now+3;
        var path=NavRange.find(c,nav,b);
        if(!Routes.usable(c,path,b,true))return false;
        var prev=a;
        double length=0;
        var nodes=PathNodes.steps(c,path);
        for(int i=Math.max(0,path.getNextPointIndex());i<nodes.size();i++){
            var q=nodes.get(i);
            double d=prev.distance(q);
            if(d<.16)continue;
            length+=d;
            if(length>24 || prev.getY()-q.getY()>2.15 || q.getY()-prev.getY()>1.25
                    || !Stride.inside(c,foe,q) || !q.getWorld().getWorldBorder().isInside(q)
                    || open(q,2) || falling(q.getBlock()) || c.hazardAt(q)
                    || GuardDuty.webbed(q,c.wolf.getWidth()*.5))return false;
            prev=q;
        }
        if(length<1.5||a.getY()-prev.getY()<2.35||!nav.moveTo(path,Math.min(Pace.WALK,c.app.cfg.chaseSpeed)))return false;
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.goal=PathNodes.end(c,path);
        s.failed=0;
        s.controlling=true;
        s.avoiding=s.flank=false;
        s.validateAt=now+2;
        s.next=now+3;
        s.descent=now+38;
        return s.motive.set(Motive.Why.BANK_RESCUE,now);
    }

\g<0>''')
OPS['use']=('DropRim',r'            if \(good\) return false;\s*}\s*Location home = c\.sitHome;',r'''            if (good) {
                if(s.descent>t && s.goal!=null && s.controlling)return s.motive.set(Motive.Why.BANK_RESCUE,t);
                return false;
            }
        }
        if(descend(c,s,p,a,b,nav,t))return true;
        Location home = c.sitHome;''')
COMBOS['shelf']=['budget','probe','descend','use']

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),'shelf',a.output)
    assert hashlib.sha256(a.output.read_bytes()).hexdigest()==(HERE/'routes.sha256').read_text().split()[0]
