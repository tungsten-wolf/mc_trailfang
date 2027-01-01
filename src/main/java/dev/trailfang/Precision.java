package dev.trailfang;

import java.lang.reflect.Method;
import org.bukkit.Location;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** Sub-block correction where whole-node steering can miss a legal narrow gap.
 * Use only the mob's own movement controller. A missing Paper bridge, a jam or
 * any environmental uncertainty leaves the original pathfinder in control. */
final class Precision {
    private Location anchor,goal;
    private Location footing,stepOff;
    private long onTip=-99,footSince,picked;
    final FineRoute fine=new FineRoute();
    final MeshRoute mesh=new MeshRoute();
    private final Bypass bypass=new Bypass();
    private long started,last=-9999,retry;

    static boolean controlled(Wolf w){return PlatformBridge.hasMoveControl(w);}

    static boolean steer(Wolf w,Location at,double speed) {
        return PlatformBridge.steerMoveControl(w,at,speed);
    }

    static long next(long planned,Companion c,Location from,Location end,boolean escaping,
                     boolean rushing,boolean resting,boolean fighting,boolean stealth,Vector tunnel,boolean routing) {
        if((c.retreating || c.fetch!=null && Rations.hungry(c)) && c.fetch!=null && !c.goal.followingOwner() && !fighting &&
                !escaping && !rushing && !resting && !stealth && c.sitHome==null &&
                c.escape==null && c.intercept==null && c.kite==null) {
            Recovery.approach(c,from,end);
            return Long.MAX_VALUE;
        }
        if(escaping || rushing || resting || stealth || c.kite!=null ||
                c.sitHome!=null || c.escape!=null || c.intercept!=null || c.rest.deepOwner) return planned;
        boolean crossing=false;
        if(tunnel!=null) {
            // TrackGoal already resolved its waiting lane and behind-spot.
            // Only a trailing animal outside that lane may align with a flap.
            var owner=c.owner();
            if(owner==null || owner.getWorld()!=from.getWorld() ||
                    Terrain.forwardGap(owner.getLocation(),from,tunnel)>-3.5)return planned;
        } else if (!fighting && c.goal.followingOwner()) {
            crossing = Passage.crossing(c,from,end);
            if (!crossing && (Quiet.waitTurn(c,from,end) || Passage.waiting(c,from,end))) return Long.MAX_VALUE;
        }
        double speed=fighting || !c.goal.followingOwner() ? Pace.WALK : Pace.selected(c.app.cfg,true,
                c.retreating || c.app.time<c.recallUntil,c.goal.followSpeed(),false);
        if(crossing && Passage.pass(c,from,end))return Long.MAX_VALUE;
        if(!fighting && c.goal.followingOwner()
                && c.app.cfg!=null && c.app.cfg.initialized && c.app.cfg.enhancedFollowPathfinding) {
            if(GuardDuty.untangleFollow(c,from,end,speed))return Long.MAX_VALUE;
            if(ScaffoldExit.escapeFollow(c,from,end,speed))return Long.MAX_VALUE;
        }
        var state=Pack.state(c);
        if(tunnel==null && (fighting || c.goal.followingOwner()) && state.precision.mesh.move(c,from,end,speed,fighting))return Long.MAX_VALUE;
        if(routing && (c.goal.route.avoidBanks(c,from,end,speed,fighting)
                || !fighting && c.goal.route.uphill(c,from,end,speed)
                || c.goal.surface.move(c,from,end,fighting)))return Long.MAX_VALUE;
        Location heading=c.far.heading(from,end,c.app.time);
        if(tunnel==null && c.far.leads(c.wolf.getPathfinder(),from,heading,end,c.app.time))return planned;
        end=heading;
        if(tunnel==null && state.survey.travel(c,state,from,end,speed))return Long.MAX_VALUE;
        if(state.precision.move(c,from,end,speed))return Long.MAX_VALUE;
        return planned;
    }

    private boolean descend(Companion c,Location pad,double speed){
        if(!steer(c.wolf,pad,speed))return false;
        bypass.abort(c);
        if(c.wolf.getPathfinder().hasPath())c.wolf.getPathfinder().stopPathfinding();
        last=c.app.time;anchor=null;goal=null;
        return true;
    }

    private boolean down(Companion c,Location from,Location end,Vector ray,double speed){
        var perch=Traversal.perch(c,from);
        if(perch==null){stepOff=footing=null;return false;}
        // Tiny offsets can alternate the best ray every time the movement
        // goal runs. Prefer a measured gap only after ten ticks without a
        // normal stride. Recheck its floor and the whole descent each time.
        long now=c.app.time;
        if(footing==null || now-onTip>2 || footing.getWorld()!=from.getWorld() ||
                footing.distanceSquared(from)>.13){
            footing=from.clone();footSince=now;stepOff=null;
        }
        onTip=now;
        boolean stuck=now-footSince>=10;
        if(stuck){
            if(stepOff!=null && now-picked<=12 && stepOff.getWorld()==from.getWorld() && Bypass.within(c,stepOff)){
                Location aim=stepOff.clone();aim.setY(from.getY());
                Location stand=Traversal.dismount(c,from,aim,perch);
                if(stand!=null && stand.distanceSquared(stepOff)<.0001)return descend(c,stand,speed);
            }
            stepOff=Traversal.seam(c,from,end,perch);
            if(stepOff!=null){
                picked=now;
                return descend(c,stepOff,speed);
            }
            footSince=now;
        }
        double heading=Math.atan2(ray.getZ(),ray.getX());
        for(double turn:new double[]{0,.39,-.39,.79,-.79,1.17,-1.17,1.57,-1.57,2.36,-2.36,Math.PI}){
            double x=Math.cos(heading+turn),z=Math.sin(heading+turn);
            for(double len:new double[]{1.15,.80,1.48}){
                Location pad=Traversal.dismount(c,from,from.clone().add(x*len,0,z*len),perch);
                if(pad==null || !Bypass.within(c,pad))continue;
                return descend(c,pad,speed);
            }
        }
        if(stuck)return false;
        Location strip=Traversal.seam(c,from,end,perch);
        return strip!=null && descend(c,strip,speed);
    }

    boolean move(Companion c,Location from,Location end,double speed) {
        long now=c.app.time;
        Wolf w=c.wolf;
        if(fine.move(c,from,end,speed)){
            goal=footing=stepOff=anchor=null;bypass.abort(c);
            last=now;
            return true;
        }
        if(fine.interrupted(now))return false;
        if(now<retry || !w.isOnGround() || w.isInWater() || w.getFireTicks()>0 ||
                c.diving.active || c.motion.airborne() || !c.free() ||
                from.getWorld()!=end.getWorld() || Math.abs(end.getY()-from.getY())>2.5) return false;
        Vector ray=end.toVector().subtract(from.toVector()).setY(0);
        double gap=ray.length();
        if(gap<.72) return false;
        ray.normalize();
        double length=Math.min(gap,1.40);
        Location ahead=from.clone().add(ray.clone().multiply(length));
        boolean near=Traversal.special(from) || Traversal.special(ahead) ||
                Traversal.special(from.clone().add(ray.clone().multiply(length*.5)));
        boolean bridge=PlatformBridge.hasMoveControl(w);
        if(!near && !bypass.active(now) && !Traversal.shoulders(from,ahead,w.getWidth()*.5))return false;
        if(!Bypass.within(c,from))return false;
        if(bridge && down(c,from,end,ray,speed))return true;
        if(now-last>2 || anchor==null || anchor.getWorld()!=from.getWorld() || anchor.distanceSquared(from)>.25) {
            anchor=from.clone();
            started=now;
        } else if(now-started>=9) {
            Location blocked=bypass.active(now)?bypass.waypoint():goal;
            Trail.warn(c,blocked==null?ahead:blocked,false);
            goal=null;bypass.abort(c);
            retry=now+10;
            return false;
        }
        if(bypass.active(now) && bypass.resume(c,from,end,speed)) {
            last=now;goal=null;return true;
        }
        bypass.abort(c);
        Location chosen=null;
        // Keep an already validated turn until the body has passed the edge.
        if(bridge && goal!=null && last>=now-2 && goal.getWorld()==from.getWorld() &&
                goal.distanceSquared(from)>.22 && goal.distance(end)<from.distance(end)-.1)
            {
                chosen=Traversal.walk(c,from,goal,true);
                if(chosen==null) {
                    // A changed shape cancels the stale steering command now.
                    goal=null;
                    return false;
                }
            }
        if(chosen==null) {
            double sign=(w.getEntityId()&1)==0?1:-1;
            Location fallback=null;
            for(double offset:new double[]{0,.23*sign,-.23*sign,.49*sign,-.49*sign,.74*sign,-.74*sign}) {
                Location p=ahead.clone().add(ray.getZ()*offset,0,-ray.getX()*offset);
                if(p.distanceSquared(end)>=from.distanceSquared(end) || !Bypass.within(c,p)) continue;
                chosen=Traversal.walk(c,from,p,true);
                // An ascending stair is two legal rises even if its top is
                // more than .60 above the start. Resolve the end height, then
                // sweep the same tread by tread path. Never lift over a cube.
                double rise=end.getY()-from.getY();
                if(chosen==null && Math.abs(rise)>.60 && (Traversal.special(from) || Traversal.special(p))) {
                    Location top=Traversal.pad(c,p.clone().add(0,Math.signum(rise),0));
                    if(top!=null && Math.abs(top.getY()-from.getY())<=1.06 && Bypass.within(c,top))
                        chosen=Traversal.walk(c,from,top,true);
                }
                if(chosen!=null && bridge && Trail.penalty(c,chosen)>=3) {
                    if(fallback==null)fallback=chosen;
                    chosen=null;continue;
                }
                if(chosen!=null || !bridge) break;
            }
            if(chosen==null)chosen=fallback;
        }
        if(chosen==null) {
            goal=null;
            if(bypass.plan(c,from,end,ray,speed,bridge)) {last=now;return true;}
            // Stagger failed local probes so the same pair of wolves cannot
            // monopolize the fallback search on every retry.
            retry=now+3+Math.floorMod(w.getEntityId()+now,3);return false;
        }
        if(!bridge || !Bypass.within(c,chosen))return false;
        if(!steer(w,chosen,speed)) {retry=now+120;return false;}
        if(w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        last=now;
        goal=chosen;
        return true;
    }
}
