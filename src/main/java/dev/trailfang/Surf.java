package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Slab;
import org.bukkit.entity.Player;

/** Only a wolf already in water may use this controller. A dry route can
 * never acquire permission to cross a deep cell by calling the exit test. */
final class Surf {
    private Location mark,blocked,exit,bend;
    private long last=-100,watch,until,retry,pathAt;

    // Navigation goals may be evaluated every other tick. MoveControl
    // consumes a wanted position once. Fill only the intervening tick of
    // a checked surface return, never an approach or a stale combat goal.
    final AirPocket air=new AirPocket();
    private Location stroke,shelf,alternate;
    private long surveyAt;
    private long sent=-100,shelfAt,shelfLast;

    void swim(Companion c,Pack.State s,long now){
        if(stroke==null || now!=sent+1)return;
        Location goal=stroke;
        stroke=null;
        var w=c.wolf;
        if(s.goal!=goal || !s.controlling || s.avoiding || !w.isInWater() || w.isUnderWater() ||
                w.isInLava() || w.getFireTicks()>0 || w.getRemainingAir()<100 ||
                !(w.getTarget() instanceof Player p) || !p.getUniqueId().equals(s.foe) ||
                !PursuitPolicy.chasing(c,p) || !c.canFight() ||
                c.diving.active || c.motion.airborne() || c.kite!=null || c.restricted ||
                c.app.cfg.swimSpeed<=0 || w.getPathfinder().hasPath() || c.app.time<c.recallUntil)return;
        Location from=w.getLocation();
        if(goal==shelf){
            if(flow(c,from) && level(c,p,from,goal))
                Precision.steer(w,goal,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed);
            return;
        }
        if(from.getWorld()!=goal.getWorld() || Waterline.surface(from)!=goal.getBlockY() ||
                from.distanceSquared(goal)>258 || OwnerIntent.horizontalSquared(from,goal)<.16 ||
                c.hazardAt(from) || !Stride.inside(c,p,from))return;
        if(goal==alternate && !Stride.clear(c,p,from,goal))return;
        if(goal==bend){
            if(!surfacePath(c,p,from,goal,null,false) || !channel(c,p,goal,exit,null,true))return;
        }else if(goal!=exit || !channel(c,p,from,goal,null,true))return;
        Precision.steer(w,goal,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed);
    }

    // Use the same exposure cost for exits between rays as for the rays
    // themselves. A short swim straight back through the attacker can be worse.
    private static double exposure(Location at,Location center,double x,double z,double len){
        double dx=center.getX()-at.getX(),dz=center.getZ()-at.getZ();
        double ahead=Math.clamp(dx*x+dz*z,0,Math.min(4,len));
        return ahead>0?Math.max(0,2.6-Math.hypot(dx-ahead*x,dz-ahead*z))*2.45:0;
    }

    /** What it costs to climb out here in front of his weapon. From solid ground he strikes at every wolf that comes up
     * to the lip, and it cannot bite back from the water: another piece of the bank is worth a longer swim. */
    private static double covered(Companion c,Player p,Location pad){
        if(p.isInWater())return Hunt.inReach(c,p,pad,.22)?1.4:0;
        return Hunt.inReach(c,p,pad,GUARDED)?LONGER:0;
    }
    private static final double GUARDED=1.1,LONGER=7;
    private long rethink;

    /** He has walked along the bank to the place where this wolf wants to climb out. */
    private boolean blocked(Companion c,Player p,Location at,long t){
        if(exit==null || t<rethink || p.isInWater() || at.distanceSquared(exit)<1.7*1.7 ||
                !Hunt.inReach(c,p,exit,.6) || !c.wolf.hasLineOfSight(p))return false;
        rethink=t+14;
        return true;
    }

    // A ray fan misses one-block refuges between its spokes. Consider
    // nearby dry pads in rings only when an open-water return is
    // missing or long. Cap work and retain all channel and guard checks.
    Location refuge(Companion c,Player p,Location at,Location hazard,Location best,int top,double cost){
        return refuge(c,p,at,hazard,best,top,cost,false);
    }

    private Location refuge(Companion c,Player p,Location at,Location hazard,Location best,int top,double cost,boolean pressed){
        if(!c.wolf.isInWater() || c.wolf.isUnderWater() || !Traversal.loaded(at) ||
                !Waterline.wet(at.clone().subtract(0,1,0).getBlock().getType()) ||
                best!=null && at.distanceSquared(best)<=16)return best;
        Location center=p.getLocation();
        double gap=at.distance(center);
        var world=at.getWorld();
        int checks=0;
        for(int ring=1;ring<=10 && ring<cost+1;ring++){
            for(int edge=-ring;edge<ring;edge++)for(int face=0;face<4;face++){
                int dx=face==0?ring:face==1?-ring:face==2?edge:-edge;
                int dz=face==0?edge:face==1?-edge:face==2?-ring:ring;
                int x=at.getBlockX()+dx,z=at.getBlockZ()+dz;
                if(!world.isChunkLoaded(x>>4,z>>4) || Waterline.wet(world.getBlockAt(x,top-1,z).getType()))continue;
                Location pad=new Location(world,x+.5,top,z+.5);
                if(!pad.getBlock().isPassable() && !slab(pad))continue;
                double distance=at.distance(pad);
                if(distance>=cost || distance>10.5 || best!=null && distance+.45>=at.distance(best))continue;
                double score=distance+penalty(pad,c.app.time)+Math.max(0,gap-pad.distance(center))*1.65+
                        covered(c,p,pad);
                if(pressed && gap<5.5){
                    double span=Math.sqrt(OwnerIntent.horizontalSquared(at,pad));
                    score+=exposure(at,center,(pad.getX()-at.getX())/span,(pad.getZ()-at.getZ())/span,span);
                }
                if(score>=cost || !Perch.guardRoom(c,pad))continue;
                if(++checks>10)return best;
                pad=landing(c,pad);
                if(pad!=null && channel(c,p,at,pad,hazard,true)){
                    best=pad;cost=score;
                }
            }
        }
        return best;
    }

    void reset() {
        air.reset();mark=blocked=exit=bend=stroke=shelf=alternate=null;
        surveyAt=0;
        sent=last=-100;watch=until=retry=pathAt=shelfAt=shelfLast=0;
    }

    static boolean settled(Companion c,Player p,Location at,long now,long knock) {
        var w=c.wolf;
        if(now-knock<5 || now-knock>=40 || !w.isInWater() || w.isUnderWater() || w.isInLava() ||
                w.isInsideVehicle() || w.isSitting() || w.getFireTicks()>0 || w.getRemainingAir()<100 ||
                c.diving.active || c.motion.airborne() || c.escape!=null || c.kite!=null ||
                c.returningHome || c.retreating || c.restricted || !c.canFight() ||
                w.getTarget()!=p || !c.grudge.foes.contains(p.getUniqueId()) ||
                p.getWorld()!=at.getWorld() || !Evasion.threat(c,p,at) || !Evasion.visible(c,p))return false;
        Pack.State s=Pack.data.get(c);
        Pack.History h=s==null?null:s.enemies.get(p.getUniqueId());
        if(h==null || h.direct!=knock || h.pushed!=knock || !Stride.inside(c,p,at))return false;
        double reach=Tactics.meleeReach(w,p);
        if(at.distanceSquared(p.getLocation())>reach*reach || !Traversal.loaded(at) ||
                !Waterline.wet(at.getBlock().getType()) || c.hazardAt(at))return false;
        Location head=at.clone().add(0,1,0);
        if(!head.getBlock().isPassable() || head.getBlock().isLiquid() || c.hazardAt(head) ||
                at.clone().subtract(0,1,0).getBlock().getType()==Material.MAGMA_BLOCK)return false;
        var v=w.getVelocity();
        return Math.abs(v.getY())<.18 && v.getX()*v.getX()+v.getZ()*v.getZ()<.18*.18;
    }

    boolean stalled(Location at,Location goal,long t) {
        if(t-last>5 || mark==null || at.getWorld()!=mark.getWorld()) {
            reset();mark=at.clone();watch=t;
        }
        last=t;
        if(OwnerIntent.horizontalSquared(mark,at)>.075 || at.getY()-mark.getY()>.45) {
            mark=at.clone();watch=t;
        }
        if(goal!=null && goal.getWorld()==at.getWorld() && t-watch>=9 &&
                Math.sqrt(OwnerIntent.horizontalSquared(mark,goal))-
                        Math.sqrt(OwnerIntent.horizontalSquared(at,goal))>(goal==shelf?.04:.09)){
            mark=at.clone();watch=t;
        }
        if(t-watch<9 || goal==null || goal.getWorld()!=at.getWorld())return false;
        blocked=goal.clone();until=t+16;watch=t;exit=shelf=null;retry=0;
        return true;
    }

    double penalty(Location pad,long t) {
        return t<until && blocked!=null && blocked.getWorld()==pad.getWorld() &&
                OwnerIntent.horizontalSquared(pad,blocked)<.85?6:0;
    }

    // Request vanilla swimming at a real lip. Never modify motion or step height.
    static void lift(Companion c,Location at,Location goal) {
        if(goal!=null && goal.getY()>at.getY()+.12 && goal.getY()<=at.getY()+1.02 &&
                OwnerIntent.horizontalSquared(at,goal)<1.75 && c.wolf.isInWater() &&
                !c.wolf.isInsideVehicle() && !c.wolf.isSitting())c.wolf.setJumping(true);
    }

    static boolean channel(Companion c,Player p,Location from,Location pad,Location hazard) {
        return channel(c,p,from,pad,hazard,false);
    }

    // Only a dry lower slab has a flat half-height top across the whole
    // cell. Never infer that support from the material name or from water.
    static boolean slab(Location dry){
        return dry.getBlock().getBlockData() instanceof Slab slab &&
                slab.getType()==Slab.Type.BOTTOM && !slab.isWaterlogged();
    }

    static Location landing(Companion c,Location dry){
        if(!Traversal.loaded(dry))return null;
        if(dry.getBlock().isPassable())return dry;
        if(!slab(dry))return null;
        Location step=Traversal.surface(c,dry,.50,.001);
        return step!=null && step.getY()==dry.getBlockY()+.5?step:null;
    }

    // Extend a *return* only after being carried out into deep water. A
    // longer scan never licenses a dry approach or a shallow-to-deep cut.
    private static boolean channel(Companion c,Player p,Location from,Location pad,Location hazard,boolean far) {
        if(!c.wolf.isInWater() || pad==null || from.getWorld()!=pad.getWorld() ||
                from.distanceSquared(pad)>(far?258:66) || Waterline.surface(from)!=pad.getBlockY() ||
                !Traversal.loaded(pad) || !Stride.dry(c,p,pad,hazard) || ShoreApproach.water(pad))return false;
        double rise=pad.getY()-pad.getBlockY();
        if(rise!=0 && (rise!=.5 || !slab(pad) || Traversal.surface(c,pad,.001,.001)==null))return false;
        if(from.distanceSquared(pad)>66 && (!Traversal.loaded(from) ||
                !Waterline.wet(from.clone().subtract(0,1,0).getBlock().getType())))return false;
        return surfacePath(c,p,from,pad,hazard,true);
    }

    private static boolean surfacePath(Companion c,Player p,Location from,Location pad,Location hazard,boolean land) {
        Location lip=from.clone();lip.setY(pad.getBlockY());
        double rise=pad.getY()-pad.getBlockY();
        if(!Footing.clear(lip,pad) || !c.motion.safeCombatPath(from,pad))return false;
        int n=Math.max(1,(int)Math.ceil(Math.sqrt(OwnerIntent.horizontalSquared(lip,pad))/.22));
        for(int i=0;i<=n;i++) {
            double f=(double)i/n;
            Location a=lip.clone().add((pad.getX()-lip.getX())*f,0,(pad.getZ()-lip.getZ())*f);
            // At the lip a paw can be supported by the slab while the
            // opposite paw still overlaps water. Require the same verified
            // full-width slab at the end. Check every other dry cell as usual.
            boolean step=land && rise==.5 && i>=n-5;
            boolean onSlab=step && a.getBlockX()==pad.getBlockX() && a.getBlockZ()==pad.getBlockZ();
            if(step)a.setY(pad.getY());
            if(!Traversal.loaded(a) || !a.getWorld().getWorldBorder().isInside(a) || !Stride.inside(c,p,a) ||
                    !a.getBlock().isPassable() && !onSlab || !Landing.safeStep(a) ||
                    PvpTactics.nearAvoid(a,hazard) || c.hazardAt(a) ||
                    c.wolf.collidesAt(a))return false;
            Location lower=a.clone().subtract(0,1,0);
            if(Waterline.wet(lower.getBlock().getType())) {
                if((!land || i<n-4) && c.wolf.collidesAt(a.clone().subtract(0,.55,0)))return false;
                if(c.hazardAt(lower) || PvpTactics.nearAvoid(lower,hazard) ||
                        lower.clone().subtract(0,1,0).getBlock().getType()==Material.MAGMA_BLOCK)return false;
            } else if(!land || i<n-5 || !onSlab && Traversal.pad(c,a)==null)return false;
        }
        return true;
    }

    private Location find(Companion c,Player p,Location at,Location hazard,int top) {
        Pack.State state=Pack.data.get(c);
        Pack.History h=state==null?null:state.enemies.get(p.getUniqueId());
        boolean pressed=h!=null && c.app.time-h.direct<=32 && c.wolf.hasLineOfSight(p);
        Location origin=at.toBlockLocation().add(.5,0,.5),center=p.getLocation(),best=null;
        origin.setY(top);
        double cost=Double.POSITIVE_INFINITY;
        double gap=at.distance(center);
        // A momentary loss of sight must not strand a wolf already trying
        // to complete a long return. Only the exit search is extended.
        boolean extended=(pressed || !p.isInWater() && gap<9 || blocked!=null && c.app.time<until) && Waterline.wet(at.clone().subtract(0,1,0).getBlock().getType());
        for(int i=0;i<16;i++) {
            double x=Math.cos(i*Math.PI/8),z=Math.sin(i*Math.PI/8);
            for(int j=1;j<=(extended?16:8) && j<cost+1;j++) {
                Location pad=origin.clone().add(Math.round(x*j),0,Math.round(z*j));
                if(!Traversal.loaded(pad))break;
                if(Waterline.surface(pad)==top)continue;
                double score=at.distance(pad)+penalty(pad,c.app.time)+
                        Math.max(0,gap-pad.distance(center))*1.65+
                        covered(c,p,pad);
                if(pressed && gap<5.5) {
                    // Favour an angled exit past the attacker. Score only
                    // the first few blocks, not an unseen future attack.
                    score+=exposure(at,center,x,z,j);
                }
                if(score<cost) {
                    pad=landing(c,pad);
                    if(pad!=null && channel(c,p,at,pad,hazard,extended)) {cost=score;best=pad;}
                }
                break;
            }
        }
        best=refuge(c,p,at,hazard,best,top,cost,pressed);
        // When the block center is unsafe, try the inside edge of the
        // very same supporting block. Do not relax the hazard radius.
        if(best==null && pressed && Waterline.pool(c,at,hazard)) {
            for(int i=0;i<4;i++) {
                double x=i<2?(i==0?1:-1):0,z=i<2?0:i==2?1:-1;
                Location toe=at.clone().add(x,0,z);toe.setY(top);
                for(double back:new double[]{.6,.36,.12,0}) {
                    Location lip=toe.clone().subtract(x*back,0,z*back);
                    if(ShoreApproach.water(lip) || !Perch.guardRoom(c,lip) ||
                            !channel(c,p,at,lip,hazard) || !Bank.wadable(c,p,at,lip,hazard))continue;
                    if(lip.distanceSquared(center)>at.distanceSquared(center)-.3)return lip;
                }
            }
        }
        return best;
    }

    // Check actual walls at swimming height. An unloaded column is
    // unknown, and cannot make an alternative direction look better.
    static double room(Companion c,Location at,double x,double z,double limit) {
        for(double d=.5;d<=limit;d+=.5){
            Location point=at.clone().add(x*d,0,z*d);
            if(!Traversal.loaded(point))return -1;
            if(c.wolf.collidesAt(point))return d;
        }
        return limit+.5;
    }

    // Look along two distinct wall faces. A ray perpendicular to a
    // diagonal swim can meet the very same rear wall twice.
    private static int corner(Companion c,Location at,Location bank,Location enemy){
        double dx=bank.getX()-at.getX(),dz=bank.getZ()-at.getZ();
        if(Math.hypot(dx,dz)<=8.1)return 0;
        double x=Math.abs(dx)>Math.abs(dz)?Math.signum(dx):0;
        double z=x==0?Math.signum(dz):0;
        // If a shove is travelling along a wall, turning across the
        // attacker invites another hit. Only change a head-on return.
        double a=enemy.getX()-at.getX(),b=enemy.getZ()-at.getZ();
        if(a*x+b*z<Math.abs(a*z-b*x) || at.distanceSquared(enemy)>16)return 0;
        double back=room(c,at,-x,-z,3);
        if(back<=0 || back>3)return 0;
        double left=room(c,at,z,-x,8),right=room(c,at,-z,x,8);
        return left<=0 || right<=0?0:Double.compare(left,right);
    }

    // A player in deep water can track a long side stroke along a wall.
    // Cross the line of the swimmer's shoulder in one diagonal towards
    // the dry exit. Never use this to enter water or to start a dive.
    private Location pass(Companion c,Player p,Location at,Location bank,Location enemy,
                          double x,double z,double d,double across,int side){
        if(!p.isInWater() || d<4 || c.wolf.isUnderWater() || c.wolf.getRemainingAir()<100 ||
                !c.wolf.hasLineOfSight(p) || !Traversal.loaded(enemy) ||
                at.getY()-enemy.getY()<-.6 || at.getY()-enemy.getY()>1.8)return null;
        double a=enemy.getX()-at.getX(),b=enemy.getZ()-at.getZ(),ahead=a*x+b*z;
        if(ahead<1.20 || ahead>3.8 || Math.abs(across)>1.40)return null;
        Pack.State s=Pack.data.get(c);
        Pack.History h=s==null?null:s.enemies.get(p.getUniqueId());
        if(h==null || h.pushed!=h.direct || c.app.time-h.direct>22 ||
                h.ownBite>=h.direct)return null;
        if(h.chain<2){
            double back=room(c,at,-x,-z,1.5);
            if(back<=0 || back>1.5)return null;
        }
        double progress=Math.min(2.92,ahead+.38);
        for(double width:new double[]{1.52,2.04}){
            for(int sign:new int[]{side,-side}){
                double dx=x*progress+z*width*sign,dz=z*progress-x*width*sign;
                if(CloseRange.crosses(-a,-b,dx,dz,(p.getWidth()+c.wolf.getWidth())*.5+.16))continue;
                Location step=at.clone().add(dx,0,dz);
                step.setY(bank.getBlockY());
                if(step.distanceSquared(at)>14 || !Traversal.loaded(step) ||
                        Waterline.surface(step)!=bank.getBlockY() || !Perch.guardRoom(c,step) ||
                        !surfacePath(c,p,at,step,null,false) || !channel(c,p,step,bank,null,true))continue;
                return step;
            }
        }
        return null;
    }

    // A straight return through the same attacker can pin a swimmer
    // against a wall. Detour only if both legs reach the checked exit.
    private Location around(Companion c,Player p,Location at,Location hazard,Location bank) {
        Location enemy=p.getLocation();
        if(at.distanceSquared(enemy)>16 || at.distanceSquared(bank)<16 ||
                !Waterline.wet(at.clone().subtract(0,1,0).getBlock().getType()))return null;
        double d=Math.sqrt(OwnerIntent.horizontalSquared(at,bank));
        double x=(bank.getX()-at.getX())/d,z=(bank.getZ()-at.getZ())/d;
        double dx=enemy.getX()-at.getX(),dz=enemy.getZ()-at.getZ();
        double across=dx*z-dz*x;
        int open=corner(c,at,bank,enemy);
        boolean pinned=open!=0;
        if(dx*x+dz*z<(pinned?.28:.65) || Math.abs(across)>(pinned?3.05:1.65))return null;
        // Bias the first attempt toward open water in a real corner.
        // Both candidates still need two clear legs towards the exit.
        int side=pinned?open:across>0?-1:1;
        if(hazard==null){
            Location step=pass(c,p,at,bank,enemy,x,z,d,across,side);
            if(step!=null)return step;
        }
        for(int turn:new int[]{side,-side}) {
            Location waypoint=at.clone().add(x*.62+turn*z*2.55,0,z*.62-turn*x*2.55);
            waypoint.setY(bank.getBlockY());
            if(OwnerIntent.horizontalSquared(waypoint,bank)>=d*d ||
                    !Traversal.loaded(waypoint) || Waterline.surface(waypoint)!=bank.getBlockY() ||
                    !surfacePath(c,p,at,waypoint,hazard,false) ||
                    !channel(c,p,waypoint,bank,hazard,true))continue;
            return waypoint;
        }
        return null;
    }

    private boolean valid(Companion c,Player p,Location at,Pathfinder.PathResult path,Location hazard) {
        if(path==null || !path.canReachFinalPoint())return false;
        Location end=PathNodes.end(c,path);
        if(end==null || end.getWorld()!=exit.getWorld() || end.distanceSquared(exit)>.04)return false;
        var points=PathNodes.steps(c,path);
        int start=Math.max(0,path.getNextPointIndex());
        if(start>=points.size() || points.size()-start>13)return false;
        Location prev=at.clone();prev.setY(exit.getY());
        for(int i=start;i<points.size();i++) {
            Location node=points.get(i);
            if(node.getWorld()!=exit.getWorld() || Math.abs(node.getY()-exit.getY())>1.05)return false;
            Location a=node.clone();a.setY(exit.getY());
            if(!Traversal.loaded(a) || !Stride.inside(c,p,a) || !Footing.clear(prev,a) ||
                    !c.motion.safeCombatPath(prev,a) || a.distanceSquared(prev)>4.5 ||
                    i+1<points.size() && !channel(c,p,a,exit,hazard))return false;
            prev=a;
        }
        return true;
    }

    // Do not reverse the last few strokes of a checked exit to make
    // a speculative swim back at the same armed opponent. This applies
    // only to an active return, never to a new target or a reachable bite.
    boolean finishing(Pack.State s,Location at,long t){
        return exit!=null && s.goal==exit && s.controlling && !s.avoiding && t-last<=3 &&
                exit.getWorld()==at.getWorld() && at.distanceSquared(exit)<16;
    }

    // Finish a return while the front paws clear the water. A gap past
    // the lip or a newly changed support cancels this last short step.
    boolean ashore(Companion c,Pack.State s,Player p,Location at,long t){
        var w=c.wolf;
        if(exit==null || s.goal!=exit || t-last>12 || !s.controlling || s.avoiding ||
                at.getWorld()!=exit.getWorld() || w.isInWater() || w.isInLava() ||
                c.motion.airborne() || w.getFireTicks()>0 || c.diving.active || c.escape!=null ||
                c.kite!=null || c.restricted || c.retreating || c.returningHome || c.returningToOwner ||
                c.emergencyRescue || t<c.recallUntil || c.app.cfg.swimSpeed<=0 || !c.free())return false;
        double d=OwnerIntent.horizontalSquared(at,exit);
        if(d<.06 || d>1.32 || at.getY()<exit.getBlockY()-.15 || at.getY()>exit.getY()+.9 ||
                !Traversal.loaded(at) || !Traversal.loaded(exit) || c.hazardAt(at) ||
                !single(exit) && (Waterline.surface(at)!=exit.getBlockY() || !Stride.clear(c,p,at,exit)) ||
                exit.getY()!=exit.getBlockY() && !slab(exit) ||
                !Perch.guardRoom(c,exit) || !Stride.dry(c,p,exit,null) || ShoreApproach.water(exit) ||
                Traversal.surface(c,exit,.001,.001)==null ||
                !surfacePath(c,p,at,exit,null,true))return false;
        Location from=at.clone(),to=exit.clone();
        from.setY(Math.max(at.getY(),exit.getY()));to.setY(from.getY());
        Location prev=from;
        for(int i=0;i<=6;i++){
            var test=from.clone().add((to.getX()-from.getX())*i/6,0,(to.getZ()-from.getZ())*i/6);
            if(!Traversal.loaded(test) || w.collidesAt(test) || c.hazardAt(test) ||
                    Traversal.clips(prev,test,w.getWidth()*.5,w.getHeight()))return false;
            prev=test;
        }
        return Precision.steer(w,exit,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed);
    }

    // A path around a one-cell refuge often ends on its far side. The
    // direct channel has already passed the complete surface check.
    static boolean single(Location bank){
        int count=0;
        for(int i=0;i<4;i++){
            Location test=bank.clone().add(i==0?1:i==1?-1:0,-1,i==2?1:i==3?-1:0);
            if(Traversal.loaded(test) && Waterline.wet(test.getBlock().getType()))count++;
        }
        return count>=3;
    }

    // A shallow current can drain into a dry opening at bed level.
    // Only a wolf already wading in running water may leave this way.
    static boolean flow(Companion c,Location at) {
        var w=c.wolf;
        return w.isInWater() && !w.isUnderWater() && !w.isInLava() && !w.isInsideVehicle() &&
                !w.isSitting() && !w.isLeashed() && c.escape==null && c.kite==null &&
                !c.restricted && !c.returningHome && !c.returningToOwner && !c.retreating &&
                !c.emergencyRescue && c.app.time>=c.recallUntil && c.free() &&
                at.getY()-at.getBlockY()<=.24 && Bank.shallow(c,at,null) &&
                at.getBlock().getBlockData() instanceof Levelled water &&
                water.getLevel()>0 && water.getLevel()<8;
    }

    private static boolean level(Companion c,Player p,Location from,Location pad){
        if(pad.getWorld()!=from.getWorld() || from.getBlockY()!=pad.getY() ||
                !Traversal.loaded(pad) || !pad.getBlock().getType().isAir() ||
                !Stride.inside(c,p,from) || !Perch.guardRoom(c,pad) ||
                !Stride.dry(c,p,pad,null) || Traversal.surface(c,pad,.01,.01)==null)return false;
        Location feet=from.clone();feet.setY(pad.getY());
        // Remove only the bob of the swimmer. Check both the supported
        // bottom and the body at its actual height. Never cross a deep cell.
        if(!Bank.wadable(c,p,feet,pad,null))return false;
        double dx=pad.getX()-from.getX(),dz=pad.getZ()-from.getZ();
        int n=Math.max(1,(int)Math.ceil(Math.hypot(dx,dz)/.18));
        Location prev=from;
        for(int i=1;i<=n;i++){
            Location a=from.clone().add(dx*i/n,0,dz*i/n);
            if(!Traversal.loaded(a) || !Stride.inside(c,p,a) || c.hazardAt(a) ||
                    c.wolf.collidesAt(a) || Traversal.clips(prev,a,c.wolf.getWidth()*.5,c.wolf.getHeight()))
                return false;
            prev=a;
        }
        return true;
    }

    private boolean lower(Companion c,Pack.State s,Player p,Location at,Pathfinder nav,long t) {
        if(!flow(c,at) || exit!=null && exit.getWorld()==at.getWorld() &&
                OwnerIntent.horizontalSquared(at,exit)<1.75)return false;
        if(shelf==null || t-shelfLast>3 || !level(c,p,at,shelf)){
            shelf=null;
            if(t<shelfAt)return false;
            shelfAt=t+6;
            Location center=at.toBlockLocation().add(.5,0,.5),enemy=p.getLocation();
            double cost=Double.POSITIVE_INFINITY;
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                if(x*x+z*z>5 || x==0 && z==0)continue;
                Location to=center.clone().add(x,0,z);
                if(penalty(to,t)>0)continue;
                double score=at.distance(to)+Math.max(0,at.distance(enemy)-to.distance(enemy))*1.7;
                if(score<cost && level(c,p,at,to)){cost=score;shelf=to;}
            }
        }
        if(shelf==null || !Precision.steer(c.wolf,shelf,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed))
            return false;
        shelfLast=sent=t;stroke=shelf;exit=bend=null;
        if(nav.hasPath())nav.stopPathfinding();
        s.stride.reset();s.goal=shelf;s.next=0;s.controlling=true;s.avoiding=false;s.flank=false;
        return true;
    }

    // After a chase on the water the nearest edge may be separated
    // from the opponent by the entire pool. While already swimming, an
    // opening may allow a dry landing on the same shore. Stop outside
    // reach and let the ordinary land tactics decide whether to close.
    private void shore(Companion c,Pack.State s,Player p,Location at,long t) {
        if(exit==null || t<surveyAt || exit==alternate || !p.isOnGround() || p.isInWater() ||
                s.wetSince<0 || t-s.wetSince<20 || c.wolf.getRemainingAir()<c.wolf.getMaximumAir()*.8 ||
                c.wolf.getFireTicks()>0 || c.ownerSneaking() || c.reflex.leads(t) || c.emergencyRescue ||
                c.returningHome || c.returningToOwner || c.retreating || c.kite!=null || c.escape!=null ||
                PursuitPolicy.ranged(p,c) || Reputation.intervening(c) || p.isBlocking())return;
        surveyAt=t+10;
        var foe=p.getLocation();
        double d=at.distanceSquared(foe);
        if(d<25 || d>196 || at.distanceSquared(exit)<9 || exit.distanceSquared(foe)<81 ||
                !c.wolf.hasLineOfSight(p) || !Traversal.loaded(foe) || !Stride.inside(c,p,foe) ||
                Math.abs(foe.getY()-exit.getY())>.03 || !Stride.dry(c,p,foe,null) ||
                !Waterline.wet(at.clone().subtract(0,1,0).getBlock().getType()) || Bank.land(exit,foe) ||
                Hunt.along(at,foe,foe.getDirection().setY(0))>=-.2*Math.sqrt(d))return;
        var origin=foe.toBlockLocation().add(.5,0,.5);
        double best=Math.min(16,at.distance(exit)+9);
        for(int i=0;i<4;i++){
            int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
            var q=origin.clone().add(4*dx,0,4*dz);
            double length=at.distance(q);
            if(length>=best || !Traversal.loaded(q) || !Perch.guardRoom(c,q) || penalty(q,t)>0 ||
                    !Stride.clear(c,p,at,q) || Hunt.inReach(c,p,q,.35) ||
                    Evasion.crowd(c,q,t)>.55 || Landing.touchesSculk(q) ||
                    s.enemy(p.getUniqueId()).tactics.trapCost(q,t)>0 || !channel(c,p,at,q,null,true))continue;
            var near=origin.clone().add(dx,0,dz);
            if(Traversal.walk(c,q,near,true)==null || !c.motion.safeCombatPath(q,near))continue;
            alternate=exit=q;best=length;
            bend=stroke=null;
        }
    }

    boolean leave(Companion c,Pack.State s,Player p,Location at,Pathfinder nav,Location hazard,double bite) {
        long t=c.app.time;
        if(c.wolf.isUnderWater() && air.swim(c,at,hazard)){
            s.stride.reset();s.goal=null;s.next=0;s.controlling=true;s.avoiding=false;s.flank=false;
            return true;
        }
        int top=Waterline.surface(at);
        if(top==Integer.MIN_VALUE || top-at.getY()>1.01 || !c.wolf.isInWater() ||
                c.diving.active || c.motion.airborne() || c.wolf.getRemainingAir()<100 ||
                c.wolf.getFireTicks()>0 || c.app.cfg.swimSpeed<=0 || c.wolf.isUnderWater())return false;
        Location assigned=s.controlling && (s.goal==exit || s.goal==bend)?s.goal:null;
        if(stalled(at,s.goal,t))s.stride.cancelWade(c,s,nav);
        if(hazard==null && lower(c,s,p,at,nav,t))return true;
        if(exit==null && Waterline.pool(c,at,hazard) && Waterline.leave(c,s,p,at,nav,hazard,bite)) {
            lift(c,at,s.goal);
            return true;
        }
        Pack.History h=s.enemies.get(p.getUniqueId());
        boolean pressed=h!=null && t-h.direct<=32 && c.wolf.hasLineOfSight(p);
        if(pressed && t-h.direct<=2 && exit!=null && t>=retry && h.chain>=2) {
            // A shove can make a previously safe straight exit lead right
            // back through the opponent. Recheck once, not on every turn.
            exit=null;
        }
        if(blocked(c,p,at,t))exit=null;
        boolean diverted=alternate!=null && exit==alternate;
        if(diverted && (hazard!=null || pressed || !Stride.clear(c,p,at,exit) || !Perch.guardRoom(c,exit)) ||
                !channel(c,p,at,exit,hazard,true)) {
            if(assigned!=null){
                Location end=nav.hasPath()?PathNodes.end(c,nav.getCurrentPath()):null;
                if(end!=null && end.getWorld()==assigned.getWorld() && end.distanceSquared(assigned)<=.04)
                    nav.stopPathfinding();
                s.goal=null;s.controlling=false;s.next=0;
                bend=stroke=null;
            }
            exit=alternate=null;
            if(t<retry)return false;
            retry=t+4;
            exit=find(c,p,at,hazard,top);
        }
        if(exit==null){bend=null;return false;}
        if(!pressed && hazard==null && h!=null && h.direct>=s.wetSince)shore(c,s,p,at,t);
        double speed=c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed;
        if(!pressed || t-h.direct>22 || t-h.ownBite<=6 || h.pushed!=h.direct ||
                h.chain<2 && at.distanceSquared(exit)<=66 ||
                !Waterline.wet(at.clone().subtract(0,1,0).getBlock().getType()) ||
                t-h.direct>16 && corner(c,at,exit,p.getLocation())==0)bend=null;
        else {
            if(bend!=null && (bend.getWorld()!=at.getWorld() || bend.getY()!=exit.getBlockY() ||
                    h.chain>=2 && t-h.direct<=2 && p.isInWater() && at.distanceSquared(p.getLocation())<=16 &&
                    OwnerIntent.horizontalSquared(at,bend)>1.15 &&
                    Math.sqrt(OwnerIntent.horizontalSquared(at,exit))-Math.sqrt(OwnerIntent.horizontalSquared(bend,exit))<1.15 ||
                    OwnerIntent.horizontalSquared(at,bend)<.30 || at.distanceSquared(bend)>14 ||
                    OwnerIntent.horizontalSquared(at,exit)<=OwnerIntent.horizontalSquared(bend,exit) ||
                    !surfacePath(c,p,at,bend,hazard,false) || !channel(c,p,bend,exit,hazard,true)))bend=null;
            if(bend==null)bend=around(c,p,at,hazard,exit);
            if(bend!=null && Precision.steer(c.wolf,bend,speed)) {
                if(hazard==null){stroke=bend;sent=t;}
                if(nav.hasPath())nav.stopPathfinding();
                s.stride.reset();s.goal=bend;s.next=0;s.controlling=true;s.avoiding=false;s.flank=false;
                return true;
            }
        }
        // The alternative was approved along a single straight channel.
        // A path bending across the weapon instead would undo that check.
        boolean tiny=single(exit) || exit==alternate;
        boolean routed=!tiny && nav.hasPath() && valid(c,p,at,nav.getCurrentPath(),hazard);
        if(!tiny && !routed && t>=pathAt && c.app.reservePath()) {
            pathAt=t+5;
            var path=nav.findPath(exit);
            routed=valid(c,p,at,path,hazard) && nav.moveTo(path,speed);
        }
        if(!routed) {
            if(!Precision.steer(c.wolf,exit,speed))return false;
            if(hazard==null){stroke=exit;sent=t;}
            if(nav.hasPath())nav.stopPathfinding();
        }
        s.stride.reset();s.goal=exit;s.next=0;s.controlling=true;s.avoiding=false;s.flank=false;
        lift(c,at,exit);
        return true;
    }
}
