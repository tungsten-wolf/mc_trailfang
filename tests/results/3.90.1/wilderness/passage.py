"""Build test JARs for wolves trying to leave a chase on real terrain."""
from pathlib import Path
from hashlib import sha256
import argparse,sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

# Use Paper for one-block ledges and turns a straight 2.55-block step cannot
# make. Give most of the search budget to ordinary navigation. No changes to
# deciding *whether* to flee, new opponents or combat.
OPS['escapeLane']=('FlightPath',r'    private Location goal;',r'''\g<0>
    private Location stop, lastDry;
    private long check, visiting, watched, checked;
    private int misses;
    private double turnBias;

    private boolean safeLeg(Companion c, Player p, Location from, Location end, Pathfinder.PathResult path) {
        if (!Routes.usable(c, path, end, true)) return false;
        Location prev = from;
        double length = 0;
        var nodes = PathNodes.steps(c, path);
        Location foe = p.getLocation();
        for (int i = Math.max(0, path.getNextPointIndex()); i < nodes.size(); ++i) {
            Location a = nodes.get(i);
            double d = a.distance(prev);
            if (d < .12) continue;
            length += d;
            if (length > 8 || Math.abs(a.getY() - prev.getY()) > 1.16
                    || !a.getWorld().getWorldBorder().isInside(a) || c.hazardAt(a)
                    || !Landing.safeStep(a) || DropRim.open(a, 2)
                    || !c.motion.safePath(prev, a) || GuardDuty.webbed(a, c.wolf.getWidth() * .5))
                return false;
            // The first node can just be the centre of our own block.
            boolean own = i == path.getNextPointIndex() && a.getBlockX() == from.getBlockX()
                    && a.getBlockZ() == from.getBlockZ() && d <= .72;
            if (!own && !Stride.clear(c, p, prev, a)) return false;
            prev = a;
        }
        return length >= .72 && prev.distanceSquared(foe) > from.distanceSquared(foe) + 1;
    }

    private boolean continuing(Companion c, Player p, Location from, Pathfinder nav, long t) {
        if (stop == null) return false;
        boolean recent = t <= visiting && nav.hasPath() && stop.getWorld() == from.getWorld()
                && from.distanceSquared(stop) > .65;
        if (recent && safeLeg(c, p, from, stop, nav.getCurrentPath())) return true;
        if (recent) nav.stopPathfinding();
        stop = null;
        return false;
    }

    private boolean pinned(Location at, long t) {
        if (lastDry == null || lastDry.getWorld() != at.getWorld() || t - watched > 6
                || lastDry.distanceSquared(at) > 1.21) {
            lastDry = at;
            checked = t;
        }
        watched = t;
        return t - checked >= 10;
    }

    private boolean leaveTurn(Companion c, Player p, Location from, Location shelter, Pathfinder nav, long t) {
        if (t < check || c.paused || c.restricted || c.diving.active || !c.free()
                || c.escape != null || c.wolf.getTarget() != null || !c.wolf.isOnGround()
                || !Traversal.loaded(from) || c.wolf.isInWater() || c.wolf.getFireTicks() > 0)
            return false;
        Location foe = p.getLocation();
        double x = from.getX() - foe.getX(), z = from.getZ() - foe.getZ();
        double d = Math.hypot(x, z);
        if (d < .15 || d > 8.75 || Math.abs(from.getY() - foe.getY()) > 3) return false;
        check = t + 7;
        x /= d;
        z /= d;
        double sx = shelter.getX() - from.getX(), sz = shelter.getZ() - from.getZ();
        double length = Math.max(1, Math.hypot(sx, sz));
        double side = turnBias == 0 ? Math.copySign(1, x * sz - z * sx) : turnBias;
        if (misses % 2 != 0) side = -side;
        Location chosen = null;
        double best = -999, sign = 0;
        double span = misses % 4 < 2 ? 3.7 : 2.45;
        for (int i = 0; i < 9; ++i) {
            double angle = side * ((i + 1) / 2) * (i % 2 == 0 ? -1 : 1) * Math.PI / 8;
            double ux = x * Math.cos(angle) - z * Math.sin(angle);
            double uz = z * Math.cos(angle) + x * Math.sin(angle);
            Location at = from.clone().add(ux * span, 0, uz * span).toBlockLocation().add(.5, 0, .5);
            if (!Traversal.loaded(at)) continue;
            double score = Math.cos(angle) * 2 + (ux * sx + uz * sz) / length
                    + (dx * ux + dz * uz) * .75 + (Math.signum(angle) == side ? .4 : 0);
            if (misses > 0 && Math.abs(angle) < Math.PI / 4) score -= 2;
            if (score <= best) continue;
            Location q = null;
            for (int offset : new int[]{0, 1, -1, 2}) {
                Location a = at.clone().add(0, offset, 0);
                if (Landing.platform(a) && !c.wolf.collidesAt(a) && !c.hazardAt(a)
                        && !NarrowLane.unsafe(c, a) && !DropRim.open(a, 2)) {
                    q = a;
                    break;
                }
            }
            if (q == null || q.distanceSquared(foe) < from.distanceSquared(foe) + 2) continue;
            best = score;
            sign = Math.signum(angle);
            chosen = q;
        }
        if (chosen == null || !c.app.reservePath()) return false;
        // Only one search. Keep the native result intact, including its jump.
        var path = nav.findPath(chosen);
        if (!safeLeg(c, p, from, chosen, path) || !nav.moveTo(path, Pace.WALK)) {
            ++misses;
            return false;
        }
        misses = 0;
        turnBias = sign;
        stop = chosen;
        goal = null;
        sent = -2;
        visiting = t + 16;
        checked = t;
        return true;
    }
''')
OPS['locate']=('FlightPath',r'        if \(now < next && goal != null',r'''        if (continuing(c, p, at, nav, now)) return true;
        if (pinned(at, now) && leaveTurn(c, p, at, shelter, nav, now)) return true;
\g<0>''')
OPS['whenBoxed']=('FlightPath',r'if \(goal == null \|\| !steer\(c, at, goal, nav\)\) return false;',r'''if (goal == null || !steer(c, at, goal, nav)) return leaveTurn(c, p, at, shelter, nav, now);''')

# Escape along the surface of an already flooded bed. Never enter the water
# from dry land. No encouragement to dive or cross a deep river.
OPS['outflow']=('FlightPath',r'    private double dx, dz;',r'''\g<0>
    private Location bank;
    private long poured = -15, aimed = -15;
    private boolean wade(Companion c, Player p, Location a, Pathfinder nav, long now) {
        var w = c.wolf;
        if (c.exile == null || w.getTarget() != null || c.restricted || c.paused || c.motion.airborne()
                || c.escape != null || !c.free() || w.isInLava() || w.isUnderWater() || !w.isInWater()
                || c.diving.active || w.getRemainingAir() < 150 || c.app.cfg.swimSpeed <= 0
                || w.getFireTicks() > 0 || Puddle.deep(w)) return false;
        Location foe = p.getLocation();
        double x = a.getX() - foe.getX(), z = a.getZ() - foe.getZ(), d = Math.hypot(x, z);
        if (d < .15 || d > 8.5 || Math.abs(a.getY() - foe.getY()) > 2.5) return false;
        x /= d;
        z /= d;
        if (bank == null || bank.getWorld() != a.getWorld() || now - aimed > 4 || a.distanceSquared(bank) < .14
                || bank.distanceSquared(foe) <= a.distanceSquared(foe)
                || !Bank.flooded(c, p, a, bank) || !Stride.clear(c, p, a, bank)) {
            bank = null;
            if (now - aimed < 3) return false;
            aimed = now;
            double best = -999;
            for (int i = 0; i < 9; i++) {
                double turn = ((i + 1) / 2) * (i % 2 == 0 ? 1 : -1) * Math.PI / 8;
                double ux = x * Math.cos(turn) - z * Math.sin(turn), uz = z * Math.cos(turn) + x * Math.sin(turn);
                Location q = a.clone().add(ux * 1.76, 0, uz * 1.76);
                if (!Traversal.loaded(q) || !q.getWorld().getWorldBorder().isInside(q)
                        || !Bank.flooded(c, p, a, q) || !Stride.clear(c, p, a, q) || c.hazardAt(q)) continue;
                boolean dry = !Spill.water(q);
                if (dry && (DropRim.open(q, 2) || NarrowLane.unsafe(c, q))) continue;
                double score = 2.4 * Math.cos(turn) + .80 * (dx * ux + dz * uz) + (dry ? 2.7 : 0);
                if (score > best) {
                    best = score;
                    bank = q;
                }
            }
        }
        if (bank == null || !Precision.steer(w, bank, Pace.WALK * Math.min(1, c.app.cfg.swimSpeed))) return false;
        if (nav.hasPath()) nav.stopPathfinding();
        goal = null;
        sent = -2;
        poured = now;
        return true;
    }
''')
OPS['flood']=('FlightPath',r'        if \(p == null \|\| c\.exile == null',r'''        if (p != null && w.isInWater()) return poured == now || wade(c, p, at, nav, now);
\g<0>''')
OPS['followWater']=('FlightPath',r'    void carry\(Companion c, long now\) \{',r'''\g<0>
        if (poured + 1 == now && c.wolf.isInWater()) {
            Player chase = c.app.wild.exile.pursuer(c);
            if (chase != null) wade(c, chase, c.wolf.getLocation(), c.wolf.getPathfinder(), now);
            return;
        }''')

COMBOS['turn']=['escapeLane','locate','whenBoxed']
COMBOS['drain']=['outflow','flood','followWater']
COMBOS['exit']=COMBOS['turn']+COMBOS['drain']

# The bucket trial still requires a shallow floor. This separate arm starts
# only if pushed or drawn into water deeper than one block while in exile.
# No dry chase or attack can call it. Keep existing speed, sight, air, actual
# motion, block and damage checks. Sample positions; do not replace velocity.
SURFACE=r'''
    private Location paddle;
    private long chooseWet, retryWet, paddled = -10;
    private boolean towardLand;
    private double lastX, lastZ;

    private static int waterCell(Companion c, Location q) {
        if (!Traversal.loaded(q) || q.getY()<q.getWorld().getMinHeight()+2 || !q.getWorld().getWorldBorder().isInside(q)
                || !q.getBlock().isPassable() || q.getBlock().isLiquid()
                || !Landing.safeStep(q) || GuardDuty.webbed(q, c.wolf.getWidth()*.5) || c.hazardAt(q)) return -1;
        var floor = q.getBlock().getRelative(0,-1,0);
        var bed = floor.getRelative(0,-1,0);
        if (floor.getType() == org.bukkit.Material.WATER) {
            if (floor.getBlockData() instanceof org.bukkit.block.data.Levelled l && l.getLevel() >= 8) return -1;
            Location feet = q.clone().subtract(0,.55,0);
            if (c.hazardAt(feet) || !Landing.safeStep(feet) || c.wolf.collidesAt(feet)) return -1;
            if (bed.getType() == org.bukkit.Material.WATER) return 0;
            if (bed.isPassable() || bed.isLiquid() || Landing.danger(bed.getType())) return -1;
            return 1;
        }
        if (floor.isPassable() || floor.isLiquid() || Footing.hot(floor.getType())) return -1;
        Location pad = Traversal.pad(c,q);
        return pad != null && Math.abs(pad.getY()-q.getY()) < .01 && !NarrowLane.unsafe(c,q)
                && !DropRim.open(q,2) ? 2 : -1;
    }

    /** Full breathing corridor above the fluid. A dry step, if present, must
     * be the last one. There is no route across a dry edge and back in. */
    private static boolean corridor(Companion c, Player p, Location a, Location end) {
        if (end.getWorld()!=a.getWorld() || a.distanceSquared(end)>45 || !Stride.clear(c,p,a,end)
                || !c.motion.safeCombatPath(a,end)) return false;
        Location at = a.clone();
        at.setY(end.getY());
        if (!Footing.clear(at,end)) return false;
        double x=end.getX()-at.getX(), z=end.getZ()-at.getZ();
        double half=c.wolf.getWidth()*.5, height=c.wolf.getHeight();
        int n=Math.max(1,(int)Math.ceil(Math.hypot(x,z)/.22));
        int bx=Integer.MIN_VALUE,bz=Integer.MIN_VALUE;
        boolean dry=false;
        Location prev=at;
        for(int i=0;i<=n;i++){
            Location step=at.clone().add(x*i/n,0,z*i/n);
            if (!Traversal.loaded(step) || c.wolf.collidesAt(step) ||
                    Traversal.clips(prev,step,half,height)) return false;
            if(step.getBlockX()!=bx || step.getBlockZ()!=bz || i==n){
                bx=step.getBlockX();bz=step.getBlockZ();
                int type=waterCell(c,step);
                if(type<0 || dry && type<2 || type==2 && i<n-5) return false;
                dry = type==2;
            }
            if(!dry && i<n-4 && c.wolf.collidesAt(step.clone().subtract(0,.52,0)))return false;
            prev=step;
        }
        return true;
    }

    private record Stroke(Location end,double score,boolean shore) {}
    private Location course(Companion c,Player p, Location a,Location shelter,long now,int top){
        var foe=p.getLocation();
        double x=a.getX()-foe.getX(), z=a.getZ()-foe.getZ(), d=Math.hypot(x,z);
        if (d<.12) return null;
        x/=d;z/=d;
        double sx=shelter.getX()-a.getX(), sz=shelter.getZ()-a.getZ(), gap=Math.max(1,Math.hypot(sx,sz));
        double[] lengths=BANK_BIAS?new double[]{1.95,3.65,5.55}:new double[]{1.95};
        var crowd = new java.util.ArrayList<Location>();
        if(BANK_BIAS){
            for(Companion m:c.app.pets.values()){
                if(m==c || m.exile==null || !m.exile.band().equals(c.exile.band()) || m.wolf.getWorld()!=a.getWorld())continue;
                var q=m.wolf.getLocation();
                if(q.distanceSquared(a)<53)crowd.add(q);
            }
        }
        var all = new java.util.ArrayList<Stroke>();
        for (int i=0;i<9;i++) {
            double turn=((i+1)/2)*(i%2==0?1:-1)*Math.PI/8;
            double ux=x*Math.cos(turn)-z*Math.sin(turn), uz=z*Math.cos(turn)+x*Math.sin(turn);
            for(double length:lengths){
                Location q=a.clone().add(ux*length,0,uz*length);
                q.setY(top);
                if(!Traversal.loaded(q))continue;
                var b=q.getBlock().getRelative(0,-1,0);
                boolean dry=b.getType()!=org.bukkit.Material.WATER;
                boolean shallow=!dry&&b.getRelative(0,-1,0).getType()!=org.bukkit.Material.WATER;
                if(length>2.5 && !dry && !shallow) continue;
                if (!Stride.clear(c,p,a,q))continue;
                double merit=2.55*(x*ux+z*uz)+(now-paddled<=7?1.3*(lastX*ux+lastZ*uz):0)
                        +.65*(sx*ux+sz*uz)/gap+(dry?3.15:shallow?1.35:0)-.21*length;
                for(Location other:crowd)merit-=.88*Math.max(0,2.25-other.distanceSquared(q));
                all.add(new Stroke(q,merit,dry));
                if(dry)break;
            }
        }
        all.sort(java.util.Comparator.comparingDouble(Stroke::score).reversed());
        int budget=0;
        for (Stroke goal:all) {
            if (++budget>8) break;
            if (!corridor(c,p,a,goal.end)) continue;
            towardLand=goal.shore;
            return goal.end;
        }
        return null;
    }

    private boolean swimAway(Companion c, Player p, Location a, Location end, Pathfinder nav, long now){
        var w=c.wolf;
        if(c.exile==null || c.errand==null || end==null || end.getWorld()!=a.getWorld()
                || p==null || p.getWorld()!=a.getWorld() || p.getLocation().distanceSquared(a)>121
                || w.getTarget()!=null || !w.isInWater() || w.isInLava() || w.isUnderWater()
                || !c.free() || w.isLeashed() || w.isInsideVehicle() || !w.getPassengers().isEmpty()
                || !w.isAware() || w.isSitting() || c.paused || c.restricted || c.motion.airborne()
                || w.getFireTicks()>0 || c.escape!=null || c.diving.active || c.diving.needsRescue
                || c.emergencyRescue || c.reflex.leads(now) || now<c.recallUntil || c.app.cfg.swimSpeed<=0 || !Precision.controlled(w)
                || w.getRemainingAir()<Math.max(150,w.getMaximumAir()*.55))return false;
        if(paddled==now)return true;
        int top=SwimChase.top(a);
        if(top==Integer.MIN_VALUE || top<a.getWorld().getMinHeight()+2 || top-a.getY()>1.02 || top-a.getY()<-.05)return false;
        var head=a.clone();head.setY(top);
        if(head.getBlock().getRelative(0,-2,0).getType()!=org.bukkit.Material.WATER && now-paddled>5)
            return false;
        if(paddle==null || now>=chooseWet || now-paddled>3 || paddle.getY()!=top
                || OwnerIntent.horizontalSquared(a,paddle)<.39 || !corridor(c,p,a,paddle)){
            paddle=null;
            if(now<retryWet)return false;
            retryWet=now+3;
            chooseWet=now+7;
            paddle=course(c,p,a,end,now,top);
        }
        if(paddle==null || !Precision.steer(w,paddle,Pace.WALK*Math.min(1,c.app.cfg.swimSpeed)))return false;
        if(nav.hasPath())nav.stopPathfinding();
        if(towardLand)Surf.lift(c,a,paddle);
        double d=Math.max(.25,Math.sqrt(OwnerIntent.horizontalSquared(a,paddle)));
        lastX=(paddle.getX()-a.getX())/d;
        lastZ=(paddle.getZ()-a.getZ())/d;
        goal=null;sent=-2;paddled=now;
        return true;
    }
'''
for key,bank in [('surface','false'),('strand','true')]:
    OPS[key]=('FlightPath',r'final class FlightPath \{',r'\g<0>'+SURFACE.replace('BANK_BIAS',bank))
    COMBOS[key]=[key,'evadeWater','carryWater']
OPS['evadeWater']=('FlightPath',r'        if \(p == null \|\| c\.exile == null',r'''        if(w.isInWater() && swimAway(c,p,at,shelter,nav,now))return true;
\g<0>''')
OPS['carryWater']=('FlightPath',r'    void carry\(Companion c, long now\) \{',r'''\g<0>
        if(paddled+1==now && c.wolf.isInWater() && c.errand!=null){
            var p=c.app.wild.exile.pursuer(c);
            if(p!=null)swimAway(c,p,c.wolf.getLocation(),c.errand.place,c.wolf.getPathfinder(),now);
            return;
        }''')

KINDS=('turn','drain','exit','surface','strand')

def hashes():
    return {m:d for d,m in (s.split()for s in (HERE/'escape.sha256').read_text().splitlines())}

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=KINDS)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),a.mode,a.output)
    assert sha256(a.output.read_bytes()).hexdigest()==hashes()[a.mode]
