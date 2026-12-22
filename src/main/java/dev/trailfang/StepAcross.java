package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** The real jump can have no Paper path. A low lip stops ground
 * momentum; without the next ordinary walking input the wolf rises
 * and lands against exactly the same face. Keep one checked crossing. */
final class StepAcross {
    private Location from,end;
    private BoundingBox face;
    private UUID foe;
    private long began,asked=-100,sent=-100,commanded=-100,retry;
    private boolean escaping,confirmed,obscured;
    private int dx,dz;

    private static double flat(Location a,Location b){return OwnerIntent.horizontalSquared(a,b);}
    private static boolean eligible(Companion c,Player p,Location a){
        var w=c.wolf;
        return w.isValid() && w.isAware() && w.hasAI() && !w.isDead() && !w.isSitting() &&
                w.getWidth()<=1 && w.getHeight()<=1 && !w.isInsideVehicle() && w.getPassengers().isEmpty() &&
                !w.isInWater() && !w.isInLava() && w.getFireTicks()<=0 && !w.isLeashed() &&
                !c.restricted && !c.transferring && !c.emergencyRescue && !c.motion.airborne() &&
                !c.diving.active && c.kite==null && c.escape==null && c.intercept==null && c.app.time>=c.recallUntil &&
                !c.retreating && !c.returningHome && !c.returningToOwner && !c.onUrgentMission() && c.free() &&
                !c.ownerSneaking() && c.canFight() && PursuitPolicy.chasing(c,p) &&
                !p.isInWater() && Evasion.threat(c,p,a) && !PursuitPolicy.ranged(p,c) &&
                Stride.inside(c,p,a) && !GuardDuty.needsExit(c,p,a) && Precision.controlled(w);
    }

    private static boolean footing(Companion c,Location q){
        if(!Traversal.loaded(q) || !q.getWorld().getWorldBorder().isInside(q) ||
                !Perch.guardRoom(c,q) || !Bypass.within(c,q) || Landing.touchesSculk(q))return false;
        Block floor=q.getBlock().getRelative(BlockFace.DOWN);
        return Traversal.footing(floor) && !Landing.danger(floor.getType()) &&
                !ShoreApproach.waterBlock(floor) && !floor.isLiquid();
    }
    private static boolean rod(Block b){
        if(b.getType()!=Material.END_ROD || ShoreApproach.waterBlock(b))return false;
        for(var box:b.getCollisionShape().getBoundingBoxes())
            if(box.getMaxY()==1 && Brush.soft(b,box))return true;
        return false;
    }

    // Restrict low faces to the actual sweep under the front paws. A
    // horizontal rod, hanging point, open trapdoor or full cube won't do.
    private static BoundingBox face(Companion c,Location a,int dx,int dz,boolean rod){
        double r=c.wolf.getWidth()*.5-.00001;
        for(int i=0;i<2;i++){
            var q=a.clone().add(dx*i,0,dz*i);
            if(!Traversal.loaded(q))return null;
            var b=q.getBlock();
            if(b.getType().isAir())continue;
            if(b.isLiquid() || ShoreApproach.waterBlock(b) || b.getType()==Material.SCAFFOLDING)return null;
            boolean upright=rod(b);
            for(var raw:b.getCollisionShape().getBoundingBoxes()){
                double rise=b.getY()+raw.getMaxY()-a.getY();
                if(rod?!upright:upright || !LowStep.low(b,raw) || raw.getMaxY()>LowStep.RISE || !LowStep.shortRise(rise) ||
                        !LowStep.point(b) && !Traversal.support(b.getType(),raw))continue;
                var box=raw.clone().shift(b.getX(),b.getY(),b.getZ());
                double d=(box.getCenterX()-a.getX())*dx+(box.getCenterZ()-a.getZ())*dz;
                if(d<=0 || d>1.3 || !Brush.hit(a.getX(),a.getZ(),.45*dx,.45*dz,r,box))continue;
                return box;
            }
        }
        return null;
    }

    private Location ahead(double length){
        return new Location(from.getWorld(),dx==0?from.getBlockX()+.5:from.getX()+dx*length,
                from.getBlockY(),dz==0?from.getBlockZ()+.5:from.getZ()+dz*length);
    }

    private boolean safe(Companion c){
        double top=face.getMaxY();
        var mid=from.toBlockLocation().add(.5,0,.5);
        var at=new Location(from.getWorld(),face.getCenterX(),from.getBlockY(),face.getCenterZ());
        if(!footing(c,mid) || !footing(c,at) || !footing(c,end) ||
                !face.equals(face(c,from,dx,dz,escaping)) || !Footing.clear(from,end) ||
                Traversal.surface(c,end,.01,.01)==null || !LowStep.overhead(c,from,end,top) ||
                !c.motion.safeCombatPath(from,end) || GuardDuty.webbed(end,c.wolf.getWidth()*.5))return false;
        // Allow coasting beyond the landing, but not a drop into a hole.
        var extra=end.clone().add(dx*.72,0,dz*.72);
        if(!footing(c,extra) || !c.motion.safeCombatPath(end,extra) || Traversal.hazard(c,extra) || GuardDuty.webbed(extra,c.wolf.getWidth()*.5))
            return false;
        if(!escaping){
            Location reached=Traversal.across(c,from,end);
            return reached!=null && reached.distanceSquared(end)<.0001;
        }
        // The upright rod has no full upper face. Require a dry floor
        // directly under the entire step and clear space beyond the rod.
        return rod(at.getBlock()) && !Traversal.hazard(c,from) && end.getBlock().getType().isAir() &&
                Traversal.across(c,end,extra)!=null;
    }

    // Measure beyond the far edge, including room for the back paw. Try
    // the middle first; two offset points can leave only a short gap.
    boolean plan(Companion c,Location a,Location b,boolean back){
        if(a.getWorld()!=b.getWorld() || !Traversal.loaded(a) || !Traversal.loaded(b) ||
                Math.abs(a.getY()-a.getBlockY())>.50 || c.wolf.getWidth()>1)return false;
        double x=b.getX()-a.getX(),z=b.getZ()-a.getZ();
        boolean first=Math.abs(x)>=Math.abs(z);
        from=a.clone();end=null;escaping=back;
        for(int i=0;i<2;i++){
            boolean along=i==0?first:!first;
            double delta=along?x:z;
            if(Math.abs(delta)<.8 || i==1 && (back || Math.abs(delta)<1.24))continue;
            int sign=(delta>0?1:-1)*(back?-1:1);
            dx=along?sign:0;dz=along?0:sign;
            face=face(c,a,dx,dz,back);
            if(face==null)continue;
            double middle=along?face.getCenterX():face.getCenterZ();
            double axis=along?a.getX():a.getZ();
            double d=(middle-axis)*sign;
            double span=(along?face.getWidthX():face.getWidthZ())*.5+c.wolf.getWidth()*.5;
            double step=(Math.floor(middle)+.5-axis)*sign+1;
            for(double distance:new double[]{step,d+span+.045}){
                if(distance<d+span+.01 || distance>2.38)continue;
                end=ahead(distance);
                if(safe(c))return true;
            }
        }
        end=null;return false;
    }

    // When an armed player covers the narrow landing, stay this side
    // of the obstacle. Back up on the same floor while the blade covers it.
    static Location waitOut(Companion c,Pack.State s,Player p,Location a,Location b,long t,
                            double bite,double radius,BiteWindow window){
        double x=b.getX()-a.getX(),z=b.getZ()-a.getZ();
        boolean along=Math.abs(x)>=Math.abs(z);
        double delta=along?x:z;
        if(Math.abs(delta)>radius+3 || Math.abs(a.getY()-b.getY())>1.05 ||
                a.getY()-a.getBlockY()>.50 || !Traversal.loaded(a) || !Traversal.loaded(b) ||
                Math.abs(along?z:x)>.82)return null;
        int sign=delta>0?1:-1;
        int dx=along?sign:0,dz=along?0:sign;
        var base=a.toBlockLocation().add(.5,0,.5);
        if(!BridgeApproach.open(base.clone().add(dz,0,dx)) ||
                !BridgeApproach.open(base.clone().add(-dz,0,-dx)) || !footing(c,base) || !eligible(c,p,a))return null;
        for(int i=0;i<3;i++){
            var q=base.clone().add(dx*i,0,dz*i);
            if(!footing(c,q))return null;
            if(q.getBlock().getType().isAir())continue;
            if(i==0 || !BridgeApproach.open(q.clone().add(dz,0,dx)) ||
                    !BridgeApproach.open(q.clone().add(-dz,0,-dx)))return null;
            var raw=face(c,q.clone().add(-.6*dx,0,-.6*dz),dx,dz,false);
            if(raw==null)return null;
            q.setY(raw.getMaxY());
            if(q.distanceSquared(b)<=bite*bite || !window.vulnerable(c,s,p,a,b,q,t,bite))return null;
            double room=radius+1.52-Math.abs(delta);
            if(room<.25)return a;
            for(double shift:new double[]{Math.min(room,2.42),.85,.43}){
                var away=a.clone().add(-dx*shift,0,-dz*shift);
                away.setY(base.getY());
                if(along)away.setZ(base.getZ());else away.setX(base.getX());
                if(!footing(c,away) || !Stride.inside(c,p,away) || s.survey.trap(a,away) ||
                        s.enemy(p.getUniqueId()).tactics.trapCost(away,t)>0)continue;
                var goal=Traversal.across(c,a,away);
                if(goal!=null && Math.abs(goal.getY()-away.getY())<.01 &&
                        flat(goal,b)>flat(a,b) && Traversal.surface(c,goal,.01,.01)!=null)return goal;
            }
            return null;
        }
        return null;
    }

    void clear(){
        from=end=null;face=null;foe=null;confirmed=obscured=false;sent=asked=commanded=-100;
    }
    private boolean valid(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        if(end==null || end.getWorld()!=a.getWorld() || end.getWorld()!=b.getWorld() ||
                c.wolf.getTarget()!=p || !eligible(c,p,a) ||
                !Stride.inside(c,p,end) || !Stride.inside(c,p,b) || !Traversal.loaded(b) ||
                PvpTactics.aimedHazardBlock(p)!=null || s.survey.trap(from,end) ||
                s.enemy(p.getUniqueId()).tactics.trapCost(end,t)>0 || !safe(c))return false;
        if(escaping)return flat(end,b)>flat(from,b) && flat(a,b)>1;
        if(obscured && (Hunt.inReach(c,p,end,.46) ||
                Hunt.inReach(c,p,end.clone().add(dx*.72,0,dz*.72),.10)))return false;
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        return flat(a,b)>bite*bite && flat(end,b)<flat(from,b) && !s.evasion.pressured(t) &&
                !s.enemy(p.getUniqueId()).disengage.active(t,b,true) &&
                !s.survey.window.vulnerable(c,s,p,from,b,end,t,bite);
    }

    // Only called for an uncancelled EntityJumpEvent without a native path.
    void lift(Companion c){
        var w=c.wolf;var a=w.getLocation();var s=Pack.data.get(c);long t=c.app.time;
        if(!(w.getTarget() instanceof Player p) || s==null || !eligible(c,p,a)){clear();return;}
        boolean requested=prepared(c,a,end);
        if(!requested){
            clear();
            if(s.avoiding)return;
            if(!Evasion.visible(c,p)){
                // A short obstruction can hide the target at takeoff.
                // Retain only the wolf's own position until it sees again.
                from=a.clone();foe=p.getUniqueId();began=t;obscured=true;
                return;
            }
            var b=p.getLocation();
            if(flat(a,b)>196 || !plan(c,a,b,false))return;
            var facing=a.getDirection();
            if(facing.getX()*dx+facing.getZ()*dz<-.05){clear();return;}
        }
        if(!valid(c,s,p,a,p.getLocation(),t)){clear();return;}
        confirmed=true;foe=p.getUniqueId();began=t;sent=commanded=-100;
    }

    // The only voluntary jump here reuses LowStep's existing button,
    // release and delay. Wait until the shoulders clear the rod to turn.
    boolean prepared(Companion c,Location a,Location target){
        return end!=null && escaping && target==end && !confirmed && c.app.time>=asked &&
                c.app.time-asked<=1 && a.getWorld()==from.getWorld() && from.distanceSquared(a)<.012 &&
                c.wolf.getTarget()!=null && c.wolf.getTarget().getUniqueId().equals(foe) && safe(c);
    }

    private Location stuck;
    private long since,seen;
    boolean pocket(Companion c,Pack.State s,Player p,Location a,long t){
        if(t<retry || !Traversal.loaded(a) || !rod(a.getBlock()) || !eligible(c,p,a) ||
                !Evasion.visible(c,p) || c.wolf.getPathfinder().hasPath() || !c.wolf.isOnGround() ||
                c.wolf.getVelocity().lengthSquared()>.12*.12)return false;
        var b=p.getLocation();
        if(a.distanceSquared(b)<=4 || flat(a,b)>100 || Math.abs(a.getY()-b.getY())>1.05)return false;
        if(stuck==null || stuck.getWorld()!=a.getWorld() || stuck.distanceSquared(a)>.04 ||
                t<seen || t-seen>3){stuck=a.clone();since=t;}
        seen=t;
        if(t-since<6)return false;
        clear();retry=t+12;
        if(!plan(c,a,b,true) || !valid(c,s,p,a,b,t))return false;
        var behind=a.clone().add(-dx*.54,0,-dz*.54);
        var front=a.clone().add(dx*.54,0,dz*.54);
        if(!Traversal.loaded(behind) || !Traversal.loaded(front) ||
                !rod(behind.getBlock()) || !rod(front.getBlock()) ||
                Math.abs(behind.getBlockX()-front.getBlockX())+Math.abs(behind.getBlockZ()-front.getBlockZ())!=1 ||
                !BridgeApproach.open(a.clone().add(dz,0,dx)) ||
                !BridgeApproach.open(a.clone().add(-dz,0,-dx)))return false;
        asked=t;foe=p.getUniqueId();
        s.footstep.approach(c,a,end);
        if(!s.footstep.requested(c,a,end)){clear();return false;}
        s.stride.reset();s.precision.fine.clearGuide();s.goal=end;s.controlling=s.avoiding=true;s.flank=false;
        s.next=0;return true;
    }

    boolean follow(Companion c,Pack.State s,Player p,Location a,long t){
        if(obscured && !confirmed){
            if(t<began || t-began>3 || !foe.equals(p.getUniqueId()) || c.wolf.getTarget()!=p ||
                    s.avoiding || !eligible(c,p,a) || c.wolf.getPathfinder().hasPath() ||
                    a.getWorld()!=from.getWorld() || flat(a,from)>.12){
                clear();return false;
            }
            if(t==began || a.getY()-from.getY()<.30 || !Evasion.visible(c,p))return false;
            var b=p.getLocation();
            var facing=from.getDirection();
            if(flat(from,b)>196 || !plan(c,from,b,false) ||
                    facing.getX()*dx+facing.getZ()*dz<.25){
                clear();return false;
            }
            confirmed=true;
        }
        if(!move(c,s,p,a,t))return false;
        commanded=t;
        return true;
    }

    private boolean move(Companion c,Pack.State s,Player p,Location a,long t){
        if(!confirmed)return false;
        var w=c.wolf;
        var h=s.enemy(p.getUniqueId());
        boolean own=s.goal==end && s.controlling;
        var v=w.getVelocity();
        double dy=a.getY()-from.getY();
        if(!foe.equals(p.getUniqueId()) || t<began || t-began>18 || w.getPathfinder().hasPath() ||
                !own && sent>=began || h.direct>=began || h.pushed>=began ||
                sent>=began && t-sent>2 || sent<began && t-began>3 ||
                v.getX()*dx+v.getZ()*dz<-.035 || Math.abs(dx*v.getZ()-dz*v.getX())>.16 ||
                a.getWorld()!=end.getWorld() || dy<-.01 || dy>1.31 || flat(a,end)<.18 ||
                flat(a,end)>flat(from,end)+.05 || Math.abs(dx*(a.getZ()-end.getZ())-dz*(a.getX()-end.getX()))>(obscured?.50001:.49) ||
                (end.getX()-a.getX())*dx+(end.getZ()-a.getZ())*dz<=0 ||
                v.getX()*v.getX()+v.getZ()*v.getZ()>.49*.49 || v.getY()>.43 || v.getY()<-.49 ||
                !valid(c,s,p,a,p.getLocation(),t) || !w.hasLineOfSight(p) && !escaping ||
                w.isOnGround() && (dy<.05 || t-began<5) && t>began){
            if(own){s.goal=null;s.avoiding=s.controlling=false;s.next=0;}
            clear();return false;
        }
        if(sent==t)return true;
        if(sent<began){s.stride.reset();s.precision.fine.clearGuide();}
        if(!drive(c,a,t-began)){clear();return false;}
        sent=t;s.goal=end;s.controlling=true;s.avoiding=escaping;s.flank=false;s.next=0;
        return true;
    }

    // Turning inside the slot throws the wolf sideways. Wait for the
    // shoulders to clear the rod before resuming ordinary steering.
    private boolean drive(Companion c,Location at,long elapsed){
        return escaping && elapsed<=8 && at.getY()-from.getY()<1 ||
                Precision.steer(c.wolf,end,1.2);
    }

    void carry(Companion c,long t){
        if(!confirmed)return;
        if(t<began || t-began>18 || c.wolf.getPathfinder().hasPath()){clear();return;}
        // At most one tick between combat updates. A carry must not renew itself.
        if(t!=commanded+1 || sent==t || !(c.wolf.getTarget() instanceof Player p))return;
        var s=Pack.data.get(c);
        if(s!=null && s.goal==end && s.controlling)
            move(c,s,p,c.wolf.getLocation(),t);
    }
}
