package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** After a guard has stopped moving, find one dry step out of the
 * lava margin or around a thin obstacle. Orders, hazards, contact and
 * an existing path take priority. No permission to enter lava. */
final class Brink {
    private Location start,pad;
    private boolean lane,edge,recovering;
    private long seen,since,until,next,issued=-100;

    void reset(){start=pad=null;next=0;issued=-100;}

    // Horizontal clearance from shoulders to a liquid cell at paw height.
    private static double gap(Location at,double half) {
        var world=at.getWorld();
        double x=at.getX(),z=at.getZ(),best=4,r=half+1.95;
        for(int i=Location.locToBlock(x-r);i<=Location.locToBlock(x+r);i++)
            for(int j=Location.locToBlock(z-r);j<=Location.locToBlock(z+r);j++){
                if(!world.isChunkLoaded(i>>4,j>>4))return -1;
                if(world.getBlockAt(i,at.getBlockY(),j).getType()!=Material.LAVA)continue;
                double dx=Math.max(0,Math.abs(i+.5-x)-.5-half);
                double dz=Math.max(0,Math.abs(j+.5-z)-.5-half);
                best=Math.min(best,dx*dx+dz*dz);
            }
        return Math.sqrt(best);
    }

    private static boolean clear(Companion c,Player p,Location at,Location to){
        if(!Perch.guardRoom(c,to) || !Stride.dry(c,p,to,null) ||
                Traversal.surface(c,to,.01,.01)==null || !c.motion.safeCombatPath(at,to))return false;
        if(Traversal.walk(c,at,to,false)!=null)return true;
        // Already standing inside the heat buffer. The first three paw
        // positions must stay on a solid dry floor all the way out.
        double half=c.wolf.getWidth()*.5,range=at.distance(to);
        double margin=gap(at,half);
        if(range<.60 || margin<=0 || margin>.36 || GuardDuty.webbed(at,half))return false;
        Location out=GuardDuty.wayOut(c,at,(to.getX()-at.getX())/range,(to.getZ()-at.getZ())/range,half);
        return out!=null && out.distanceSquared(at)<.24 && gap(out,half)>margin &&
                Traversal.walk(c,out,to,false)!=null;
    }

    private static Location find(Companion c,Player p,Location at,double half,double margin){
        double score=0;
        Location best=null;
        for(int i=0;i<8;i++){
            double dx=Math.cos(i*Math.PI/4),dz=Math.sin(i*Math.PI/4);
            Location to=at.clone().add(1.42*dx,0,1.42*dz);
            double distance=gap(to,half);
            if(distance<=Math.max(margin+.45,1.08) || distance<=score ||
                    gap(at.clone().add(.38*dx,0,.38*dz),half)<margin+.08 ||
                    !clear(c,p,at,to) || !clear(c,p,at,to.clone().add(.28*dx,0,.28*dz)))continue;
            score=distance;best=to;
        }
        return best;
    }

    // A vertical end rod is 1/4 wide. The centre of a standing wolf
    // can be off that square even though part of the paw is still on it.
    // Only dismount an actual contact. Do not promote rods to walking pads.
    private static org.bukkit.util.BoundingBox rod(Companion c,Location a){
        var b=a.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN);
        if(b.getType()!=Material.END_ROD || ShoreApproach.waterBlock(b))return null;
        double r=c.wolf.getWidth()*.5-.00001;
        for(var raw:b.getCollisionShape().getBoundingBoxes()){
            if(!Brush.soft(b,raw) || raw.getMaxY()!=1)continue;
            var box=raw.clone().shift(b.getX(),b.getY(),b.getZ());
            if(Math.abs(a.getY()-box.getMaxY())<.002 &&
                    a.getX()+r>box.getMinX() && a.getX()-r<box.getMaxX() &&
                    a.getZ()+r>box.getMinZ() && a.getZ()-r<box.getMaxZ())return box;
        }
        return null;
    }

    static boolean secure(Companion c,Player p,Location a,Location pad){
        if(pad==null || !Traversal.loaded(pad) || !Stride.dry(c,p,pad,null) ||
                !Perch.guardRoom(c,pad) || !Bypass.within(c,pad) || c.hazardAt(pad) ||
                GuardDuty.webbed(pad,c.wolf.getWidth()*.5) || Hunt.inReach(c,p,pad,.25) ||
                !c.motion.safeCombatPath(a,pad))return false;
        var s=Pack.data.get(c);
        return s==null || !s.survey.trap(a,pad) &&
                s.enemy(p.getUniqueId()).tactics.trapCost(pad,c.app.time)<=0;
    }

    private static boolean runout(Companion c,Player p,Location a,Location pad){
        if(!secure(c,p,a,pad) || Math.abs(a.getY()-pad.getY()-1)>.001 ||
                !Traversal.footing(pad.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN)))return false;
        double d=Math.sqrt(OwnerIntent.horizontalSquared(a,pad));
        if(d<.04)return false;
        // A normal stride can coast beyond the chosen block on landing.
        var after=pad.clone().add(.72*(pad.getX()-a.getX())/d,0,.72*(pad.getZ()-a.getZ())/d);
        return secure(c,p,pad,after) && Traversal.footing(after.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN))
                && Traversal.across(c,pad,after)!=null;
    }

    // One paw can rest on the full-height edge of a block even though
    // the body centre has no floor. When backing out, check that actual
    // contact and a dry one-block drop, including the roll-out distance.
    static Location down(Companion c,Pack.State s,Player p,Location a,Location b){
        var w=c.wolf;
        if(!w.isOnGround() || c.sitHome==null || w.getTarget()!=p || w.getPathfinder().hasPath() ||
                !Traversal.loaded(a) || a.getY()!=a.getBlockY() || w.getWidth()>1 || w.getHeight()>1 ||
                w.isLeashed() || w.isInsideVehicle() || !w.getPassengers().isEmpty() || c.onUrgentMission() ||
                c.intercept!=null || c.ownerSneaking() || !PursuitPolicy.chasing(c,p) ||
                !Evasion.threat(c,p,a) || !Perch.guardRoom(c,a) || c.hazardAt(a) ||
                GuardDuty.webbed(a,w.getWidth()*.5) || !Stride.inside(c,p,a) || p.isInWater() ||
                PvpTactics.aimedHazardBlock(p)!=null)return null;
        var under=a.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN);
        if(!under.getType().isAir() && under.getType()!=Material.GRINDSTONE)return null;
        var v=w.getVelocity();
        if(Math.abs(v.getY())>.12 || v.getX()*v.getX()+v.getZ()*v.getZ()>.15*.15)return null;
        double x=a.getX(),z=a.getZ(),half=w.getWidth()*.5-.00001;
        var world=a.getWorld();
        double angle=Math.atan2(z-b.getZ(),x-b.getX());
        for(int i=Location.locToBlock(x-half);i<=Location.locToBlock(x+half);i++)
            for(int j=Location.locToBlock(z-half);j<=Location.locToBlock(z+half);j++){
                if(!world.isChunkLoaded(i>>4,j>>4))return null;
                var block=world.getBlockAt(i,a.getBlockY()-1,j);
                if(block.getType().isAir() || block.isLiquid() || ShoreApproach.waterBlock(block) ||
                        Landing.danger(block.getType()))continue;
                for(var shape:block.getCollisionShape().getBoundingBoxes()){
                    if(shape.getMaxY()!=1 || !Traversal.support(block.getType(),shape) ||
                            shape.getWidthX()<.4 || shape.getWidthZ()<.4)continue;
                    var box=shape.clone().shift(i,block.getY(),j);
                    if(x+half<=box.getMinX() || x-half>=box.getMaxX() ||
                            z+half<=box.getMinZ() || z-half>=box.getMaxZ())continue;
                    for(double turn:new double[]{0,.52,-.52,1.05,-1.05}){
                        double dx=1.48*Math.cos(angle+turn),dz=1.48*Math.sin(angle+turn);
                        Location q=Traversal.dismount(c,a,a.clone().add(dx,0,dz),box);
                        if(q!=null && runout(c,p,a,q) && !s.survey.rejected(a,q) &&
                                BiteWindow.gap(c,p.getEyeLocation(),q)>BiteWindow.gap(c,p.getEyeLocation(),a)+.15)
                            return q;
                    }
                }
            }
        return null;
    }

    private static Location offRod(Companion c,Player p,Location a,Location previous){
        var box=rod(c,a);
        if(box==null)return null;
        if(previous!=null){
            var pad=Traversal.dismount(c,a,previous.clone().add(0,1,0),box);
            return runout(c,p,a,pad) && pad.distanceSquared(previous)<.0001?previous:null;
        }
        var b=p.getLocation();
        double best=Double.MAX_VALUE;
        Location goal=null;
        for(int i=-1;i<=1;i++)for(int j=-1;j<=1;j++){
            if(i==0 && j==0)continue;
            var at=new Location(a.getWorld(),box.getCenterX()+i,a.getY(),box.getCenterZ()+j);
            double d=at.distance(b)+.26*at.distance(a);
            if(d>=best || !Traversal.loaded(at) || !Traversal.footing(at.clone().subtract(0,2,0).getBlock()))continue;
            var pad=Traversal.dismount(c,a,at,box);
            if(runout(c,p,a,pad)){
                best=d;goal=pad;
            }
        }
        if(goal!=null)return goal;
        var seam=Traversal.seam(c,a,b,box);
        return runout(c,p,a,seam)?seam:null;
    }

    // A grounded wolf may only have its toes on the bank. Centre-based
    // navigation sees a void or water. Move onto that very same face before
    // asking for a new path. Never select a neighbouring island or jump.
    static Location toes(Companion c,Player p,Location a) {
        return support(c,p,a,c.wolf.getWidth()*.5,null,true);
    }

    private static Location support(Companion c,Player p,Location a,double half,Location previous){
        return support(c,p,a,half,previous,false);
    }

    private static Location support(Companion c,Player p,Location a,double half,Location previous,boolean slip){
        var w=c.wolf;
        if(half>.5 || w.getHeight()>1 || !Traversal.loaded(a) || !w.isValid() || !w.hasAI() ||
                !w.isAware() || !w.getPassengers().isEmpty() || c.transferring || c.intercept!=null ||
                c.ownerSneaking() || !PursuitPolicy.chasing(c,p) || !Evasion.threat(c,p,a) ||
                !Stride.inside(c,p,a) || !Perch.guardRoom(c,a) || c.hazardAt(a) ||
                GuardDuty.webbed(a,half) || !slip && Hunt.inReach(c,p,a,.25))return null;
        var below=a.clone().subtract(0,1,0).getBlock().getType();
        var v=w.getVelocity();
        double limit=slip?.36:previous==null?.05:.27;
        if(v.getX()*v.getX()+v.getZ()*v.getZ()>limit*limit || Math.abs(v.getY())>.12)return null;
        if(slip && !below.isAir())return null;
        if(below==Material.END_ROD)return offRod(c,p,a,previous);
        if(!below.isAir() && below!=Material.WATER)return ScaffoldExit.choose(c,p,a,half,previous);
        var world=a.getWorld();
        double x=a.getX(),z=a.getZ(),best=1.4;
        int y=a.getBlockY();
        Location result=null;
        for(int i=Location.locToBlock(x-half+.01);i<=Location.locToBlock(x+half-.01);i++)
            for(int j=Location.locToBlock(z-half+.01);j<=Location.locToBlock(z+half-.01);j++){
                if(!world.isChunkLoaded(i>>4,j>>4))return null;
                var foot=world.getBlockAt(i,y-1,j);
                if(!Traversal.footing(foot) || Landing.danger(foot.getType()))continue;
                Location pad=new Location(world,i+.5,y,j+.5);
                if(a.distanceSquared(pad)>=best || previous!=null && pad.distanceSquared(previous)>.0001 ||
                        !secure(c,p,a,pad) || Traversal.surface(c,pad,.01,.01)==null ||
                        !Footing.clear(a,pad) || Traversal.clips(a,pad,half,w.getHeight()))continue;
                boolean clear=true;
                // The same full upper face remains below the body throughout.
                for(int k=0;k<=8 && clear;k++){
                    var q=a.clone().add((pad.getX()-x)*k/8,0,(pad.getZ()-z)*k/8);
                    if(!world.getWorldBorder().isInside(q) || Landing.touchesSculk(q) || c.hazardAt(q) ||
                            w.collidesAt(q) || !Stride.inside(c,p,q) || !Perch.guardRoom(c,q))clear=false;
                    for(int u=q.getBlockX()-1;u<=q.getBlockX()+1 && clear;u++)
                        for(int r=q.getBlockZ()-1;r<=q.getBlockZ()+1;r++){
                            if(Math.abs(q.getX()-u-.5)>=.5+half || Math.abs(q.getZ()-r-.5)>=.5+half)continue;
                            if(!world.isChunkLoaded(u>>4,r>>4)){clear=false;break;}
                            var b=world.getBlockAt(u,y,r);
                            var floor=world.getBlockAt(u,y-1,r).getType();
                            if(b.isLiquid() || b.getType()==Material.COBWEB || Landing.danger(b.getType()) ||
                                    floor==Material.LAVA || Landing.danger(floor)){clear=false;break;}
                        }
                }
                if(clear){best=a.distanceSquared(pad);result=pad;}
            }
        return result;
    }

    boolean step(Companion c,Player p,Location at,long t,boolean close){
        var w=c.wolf;
        if(c.sitHome==null || w.getTarget()!=p || !w.isOnGround() || w.isInWater() ||
                w.isInLava() || w.getFireTicks()>0 || w.isSitting() || w.isLeashed() || w.isInsideVehicle() ||
                c.diving.active || c.motion.airborne() || c.escape!=null || c.kite!=null ||
                c.restricted || c.retreating || c.returningHome || c.returningToOwner ||
                c.emergencyRescue || t<c.recallUntil || !c.free() || !c.canFight() ||
                Math.abs(at.getY()-at.getBlockY())>.01 || w.getPathfinder().hasPath()){
            start=pad=null;return false;
        }
        if(start==null || t-seen>4 || at.getWorld()!=start.getWorld() ||
                at.distanceSquared(start)>(pad==null?.04:8.41)){
            start=at.clone();since=seen=t;pad=null;return false;
        }
        seen=t;
        if(pad==null && (t<next || t-since<8))return false;
        double half=w.getWidth()*.5;
        if(half<.04 || half>1.5 || w.getHeight()<=0 || w.getHeight()>1.5)return false;
        double margin=gap(at,half);
        if(pad!=null && recovering){
            if(t<=until && margin>1.8 && support(c,p,at,half,pad)!=null &&
                    Precision.steer(w,pad,Math.min(1.2,c.app.cfg.chaseSpeed))){
                issued=t;return true;
            }
            start=pad=null;return false;
        }
        if(pad==null) {
            recovering=false;
            next=t+10;
            if(margin>1.8){
                Location back=support(c,p,at,half,null);
                if(back!=null && Precision.steer(w,back,Math.min(1.2,c.app.cfg.chaseSpeed))){
                    issued=t;pad=back;recovering=true;until=t+5;return true;
                }
            }
            edge=false;
            lane=margin>.98;
            if(lane){
                if(!close || margin<1.8 || !Traversal.special(at) &&
                        !Traversal.shoulders(at,p.getLocation(),half))return false;
                pad=Clearance.lip(c,p,at);
                edge=pad!=null;
                if(!edge)pad=Clearance.first(c,p,at);
            }else if(margin>0)pad=find(c,p,at,half,margin);
            if(pad==null)return false;
            until=t+(lane?16:9);
        }else if(t>until || at.distanceSquared(pad)<(lane?.0016:.16) || margin<=0 ||
                (lane ? !close || margin<=.98 || !Clearance.valid(c,p,at,pad,edge)
                      : gap(pad,half)<margin || !clear(c,p,at,pad))){
            start=pad=null;return false;
        }
        double pace=lane?Clearance.pace(c,p,at,pad):1;
        if(!Precision.steer(w,pad,Math.min(pace,c.app.cfg.chaseSpeed))){
            start=pad=null;return false;
        }
        issued=t;
        return true;
    }
}
