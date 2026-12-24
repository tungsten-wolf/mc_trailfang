package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;

/** A wolf hit back into a corner can be inside the sword arc with no
 * outward first step. Check a complete path along the wall to safety. */
final class WallExit {
    private Location goal,swimmingTo;
    private Hurdle hurdle;
    private Descent descent;
    private Drop drop;
    private SurfaceGap gap;
    private long until, probe, sent=-1, blocked=-100;

    boolean boxed(long t) { return goal==null && t>=blocked && t-blocked<=14; }

    void reset() {
        goal=swimmingTo=null;
        hurdle=null;descent=null;drop=null;gap=null;
        until=probe=0;
        sent=-1;
        blocked=-100;
    }

    static boolean trapped(int mask, double x, double z) {
        return (mask & (x < 0 ? 2 : 1)) != 0 && (mask & (z < 0 ? 8 : 4)) != 0;
    }

    private static boolean clear(Companion c, Pack.State s, Player p, Location a, Location to) {
        if (!Traversal.loaded(a) || !Traversal.loaded(to) || !Stride.inside(c,p,to) || !Bypass.within(c,to) ||
                !Perch.guardRoom(c,to) || !c.motion.safeCombatPath(a,to) ||
                Landing.touchesSculk(to) || s.enemy(p.getUniqueId()).tactics.trapCost(to,c.app.time)>0)
            return false;
        if (a.getBlock().getType()==Material.WATER || to.getBlock().getType()==Material.WATER)
            return a.getBlock().getType()==Material.WATER && bed(c,p,a,to);
        if (c.wolf.isInWater() && (Waterline.surface(a)==a.getBlockY() || Waterline.surface(to)==to.getBlockY()))
            return SwimChase.clear(c,p,a,to);
        if (c.hazardAt(to)) return false;
        var end=Traversal.walk(c,a,to,true);
        return end!=null && Math.abs(end.getY()-to.getY())<.03;
    }

    // In a thin current the paws are on the bed, not on a fictitious
    // full-height swimming surface. Check foot support under every step
    // and reject drops, sources, falling water and changes of level.
    static boolean bed(Companion c,Player p,Location a,Location to) {
        if(a.getY()!=to.getY() || a.getBlockY()!=a.getY() || a.distanceSquared(to)>9 ||
                !Footing.clear(a,to))return false;
        int n=Math.max(1,(int)Math.ceil(a.distance(to)/.20));
        var prev=a;
        for(int i=0;i<=n;i++) {
            double f=(double)i/n;
            var at=a.clone().add((to.getX()-a.getX())*f,0,(to.getZ()-a.getZ())*f);
            if(!Traversal.loaded(at) || !Stride.inside(c,p,at) || !Perch.guardRoom(c,at) ||
                    c.hazardAt(at) || Landing.touchesSculk(at) ||
                    Traversal.clips(prev,at,c.wolf.getWidth()*.5,c.wolf.getHeight()))return false;
            if(at.getBlock().getType()==Material.WATER) {
                if(!Bank.shallow(c,at,null) || !(at.getBlock().getBlockData() instanceof Levelled l) ||
                        l.getLevel()<=0 || l.getLevel()>=8)return false;
            } else if(Traversal.surface(c,at,.01,.01)==null && !shore(c,at))return false;
            prev=at;
        }
        return true;
    }

    // A dry centre can still have a rear paw over the edge of a stream.
    // The dry surface test deliberately rejects that footprint. Accept
    // the seam only over the same continuous full-height bed, with no
    // source, drop, overhang or deep water in any touched column.
    static boolean shore(Companion c,Location at) {
        if(at.getY()!=at.getBlockY() || !Traversal.loaded(at) || !at.getBlock().getType().isAir())return false;
        double r=c.wolf.getWidth()*.5-.00001;
        if(r<.04 || r>.5)return false;
        boolean water=false;
        for(int x=Location.locToBlock(at.getX()-r);x<=Location.locToBlock(at.getX()+r);x++){
            for(int z=Location.locToBlock(at.getZ()-r);z<=Location.locToBlock(at.getZ()+r);z++){
                var sample=new Location(at.getWorld(),x+.5,at.getY(),z+.5);
                if(!Traversal.loaded(sample) || c.hazardAt(sample) || Landing.touchesSculk(sample))return false;
                var cell=sample.getBlock();
                var floor=cell.getRelative(BlockFace.DOWN);
                if(!Traversal.footing(floor) || Mechanisms.loose(floor) || Landing.danger(floor.getType()) ||
                        Landing.sculkTrigger(floor.getType()) || !cell.getRelative(BlockFace.UP).getType().isAir())
                    return false;
                if(cell.getType().isAir())continue;
                if(cell.getType()!=Material.WATER || !(cell.getBlockData() instanceof Levelled level) ||
                        level.getLevel()<=0 || level.getLevel()>=8 || !Bank.shallow(c,sample,null))return false;
                water=true;
            }
        }
        return water && !c.wolf.collidesAt(at);
    }

    static Location lane(Companion c, Pack.State s, Player p, Location a, Location foe,
                                 int dx, int dz, double r) {
        double x=foe.getX()-a.getX(), z=foe.getZ()-a.getZ();
        double across=Math.abs(x*dz-z*dx);
        if(across<c.wolf.getWidth()/2+p.getWidth()/2+.04)return null;
        // Distance along this wall to the far side of the reach circle.
        double length=x*dx+z*dz+Math.sqrt(Math.max(0,r*r-across*across));
        if(length<1 || length>7.5)return null;
        var q=a.clone();
        for(int i=1; i<=3; i++){
            Location next=a.clone().add(dx*length*i/3,0,dz*length*i/3);
            if(!clear(c,s,p,q,next))return null;
            q=next;
        }
        if(Hunt.inReach(c,p,q,.35) || Evasion.crowd(c,q,c.app.time)>.85 || !clear(c,s,p,q,q.clone().add(dx*.85,0,dz*.85)))return null;
        return q;
    }

    private static boolean nearbyBank(Companion c,Player p,Location a,int dx,int dz) {
        var end=a.clone().add(4*dx,0,4*dz);
        return Traversal.loaded(end) && Waterline.surface(end)==Integer.MIN_VALUE &&
                Stride.dry(c,p,end,null) && !Landing.touchesSculk(end) && SwimChase.clear(c,p,a,end);
    }

    private Location find(Companion c,Pack.State s,Player p,Location a,Location b) {
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ();
        int sides=Enclosure.walls(a,c.wolf.getWidth()*.5,c.wolf.getHeight());
        int dx=x<0?1:-1,dz=z<0?1:-1;
        // A swimmer has little acceleration between successive strikes.
        // Look for a lateral channel while there is still open water
        // between the two walls, before a second push can close it.
        if(c.wolf.isInWater() && p.isInWater() && !trapped(sides,x,z)) {
            var h=s.enemy(p.getUniqueId());
            double backX=Surf.room(c,a,-dx,0,9),backZ=Surf.room(c,a,0,-dz,9);
            if(h.ownBite<h.direct && c.app.time-h.direct<=26 &&
                    backX>0 && backZ>0 && Math.max(backX,backZ)<=9 && Math.min(backX,backZ)<=1.5) {
                double r=BiteWindow.reach(p)+1.12;
                boolean alongX=backZ<backX;
                Location out=lane(c,s,p,a,b,alongX?dx:0,alongX?0:dz,r);
                if(out!=null && (Hunt.inReach(c,p,a,0) || Stride.clear(c,p,a,out)))return out;
            }
            return null;
        }
        if(!trapped(sides,x,z))return null;
        // Surf already knows how to get onto a nearby bank.
        if(c.wolf.isInWater() && !s.progress.stuck(c.app.time,10) && (nearbyBank(c,p,a,dx,0) || nearbyBank(c,p,a,0,dz)))return null;
        double reach=BiteWindow.reach(p)+1.1;
        var first=lane(c,s,p,a,b,dx,0,reach);
        var second=lane(c,s,p,a,b,0,dz,reach);
        if(!Hunt.inReach(c,p,a,0)) {
            if(first!=null && !Stride.clear(c,p,a,first))first=null;
            if(second!=null && !Stride.clear(c,p,a,second))second=null;
        }
        if(first==null && second==null)blocked=c.app.time;
        if(first==null)return second;
        if(second==null)return first;
        if(c.wolf.isInWater()) {
            boolean left=Waterline.surface(first)==Integer.MIN_VALUE;
            boolean right=Waterline.surface(second)==Integer.MIN_VALUE;
            if(left!=right)return left?first:second;
        }
        return Math.abs(x)<Math.abs(z) || Math.abs(x)==Math.abs(z) && s.side>0?first:second;
    }

    // Use the same clearance and landing checks for a new closure and an old lip.
    // The far side must have real ground and enough room to stop. A hollow
    // rim is a hurdle, never the intended resting place.
    private record Hurdle(Location block,Location end,int dx,int dz) {
        double distance(Location a) {
            return dx*(block.getX()-a.getX())+dz*(block.getZ()-a.getZ());
        }

        private boolean space(Companion c,Pack.State s,Player p,Location a) {
            Location brake=end.clone().add(dx*.94,0,dz*.94);
            if(!Traversal.loaded(block) || !Traversal.loaded(end) || !Traversal.loaded(brake) ||
                    block.getBlockY()<=block.getWorld().getMinHeight() ||
                    !Stride.inside(c,p,end) || !Perch.guardRoom(c,end) || !Bypass.within(c,end) ||
                    c.hazardAt(end) || Landing.touchesSculk(end) || Evasion.crowd(c,end,c.app.time)>.6 ||
                    Traversal.surface(c,end,.01,.01)==null || !clear(c,s,p,end,brake))return false;
            var b=block.getBlock();
            if(b.isLiquid() || ShoreApproach.waterBlock(b) || Landing.danger(b.getType()) ||
                    Landing.sculkTrigger(b.getType()) || Mechanisms.loose(b) ||
                    c.hazardAt(block.clone().add(0,1,0)))return false;
            double y=block.getY();
            var level=a.clone();level.setY(y);
            if(end.getY()>y+.9 && !clear(c,s,p,block.clone().add(0,1,0),end))return false;
            // A low roof over the approach need not cover the jump.
            // Walk under it, but reserve the full arc from the earliest
            // takeoff and recheck it after each push.
            double run=Math.max(0,distance(a)-1.58);
            var launch=level.clone().add(dx*run,0,dz*run);
            if(!Footing.clear(level,end) || !c.motion.safeCombatPath(level,end) ||
                    !LowStep.overhead(c,launch,end,y+1))return false;
            if(run>0 && !c.wolf.isOnGround() &&
                    !LowStep.clearance(c,level,launch,y,c.wolf.getBoundingBox().getMaxY()+
                            Math.max(0,c.wolf.getVelocity().getY())))return false;
            double before=distance(a)-.89;
            if(before>.02) {
                var edge=level.clone().add(dx*before,0,dz*before);
                var mid=before>2.75?level.clone().add(dx*before*.5,0,dz*before*.5):level;
                if(mid!=level && !clear(c,s,p,level,mid) || !clear(c,s,p,mid,edge))return false;
            }
            var under=b.getRelative(BlockFace.DOWN);
            return !under.isPassable() && !under.isLiquid() && !Landing.danger(under.getType());
        }

        boolean drive(Companion c,Pack.State s,Player p,Location a) {
            double remaining=distance(a);
            if(c.wolf.isInWater() || a.getY()<block.getY()-.04 || a.getY()>block.getY()+1.35 ||
                    Math.abs((a.getX()-block.getX())*dz-(a.getZ()-block.getZ())*dx)>.39 ||
                    remaining<-.92 || !space(c,s,p,a))return false;
            if(remaining>.38 && remaining<1.58 && c.wolf.isOnGround() &&
                    a.getY()<block.getY()+.03 && block.getBlock().getBoundingBox().getMaxY()>a.getY()+.60)
                s.footstep.leavePen(c,end);
            return Precision.steer(c.wolf,end,Pace.WALK);
        }
    }

    private static Hurdle exit(Companion c,Pack.State s,Player p,Location a,Location b,int mask) {
        if(!c.app.cfg.jump || c.wolf.isInWater() || !c.wolf.isOnGround() ||
                Math.abs(a.getY()-a.getBlockY())>.01 || Integer.bitCount(mask)<3)return null;
        // Try the remaining opening first. If it closes, a low wall may
        // itself lead to a dry ledge. Never jump at a blind landing.
        if(mask!=15) {
            int dx=(mask&1)==0?1:(mask&2)==0?-1:0;
            int dz=(mask&4)==0?1:(mask&8)==0?-1:0;
            var gap=over(c,s,p,a,b,dx,dz,5);
            if(gap!=null)return gap;
        }
        for(int bit=1;bit<=8;bit*=2) {
            if((mask&bit)==0)continue;
            int dx=bit==1?1:bit==2?-1:0;
            int dz=bit==4?1:bit==8?-1:0;
            var out=over(c,s,p,a,b,dx,dz,1);
            if(out!=null)return out;
        }
        return null;
    }

    private static Hurdle uphill(Companion c,Pack.State s,Player p,Location a,Location b,int sides) {
        if(!c.app.cfg.jump || c.wolf.isInWater() || !c.wolf.isOnGround() ||
                Math.abs(a.getY()-a.getBlockY())>.01)return null;
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ();
        if(!trapped(sides,x,z))return null;
        // A flat way along the wall can lead past the blade. Prefer a
        // reachable, dry step behind us which immediately widens the gap.
        int dx=x<0?-1:1,dz=z<0?-1:1;
        boolean first=Math.abs(x)>Math.abs(z);
        var one=over(c,s,p,a,b,first?dx:0,first?0:dz,1);
        if(one!=null)return one;
        return over(c,s,p,a,b,first?0:dx,first?dz:0,1);
    }

    private static Hurdle over(Companion c,Pack.State s,Player p,Location a,Location b,int dx,int dz,int limit) {
        for(int i=1;i<=limit;i++) {
            var edge=a.clone().add(dx*i,0,dz*i);
            if(!Traversal.loaded(edge))return null;
            if(edge.getBlock().isPassable())continue;
            double top=edge.getBlock().getBoundingBox().getMaxY()-a.getY();
            if(top<.60001 || top>1.00001)return null;
            edge.setX(dx==0?a.getX():edge.getBlockX()+.5);
            edge.setZ(dz==0?a.getZ():edge.getBlockZ()+.5);
            var end=edge.clone().add(dx*1.2,0,dz*1.2);
            if(CloseRange.crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),
                    end.getX()-a.getX(),end.getZ()-a.getZ(),(c.wolf.getWidth()+p.getWidth())*.5+.20) ||
                    BiteWindow.armed(c,s,p,a,c.app.time) && !Hunt.inReach(c,p,a,0) &&
                            !Stride.clear(c,p,a,end))return null;
            var route=new Hurdle(edge,end,dx,dz);
            if(route.space(c,s,p,a))return route;
            var ledge=new Hurdle(edge,end.clone().add(0,1,0),dx,dz);
            return ledge.space(c,s,p,a)?ledge:null;
        }
        return null;
    }

    // Only use the actual face already under the paws. Never designate a
    // thin top as a destination, and require dry stopping room beyond it.
    private record Descent(Location pad,Location end,Location runout) {
        boolean drive(Companion c,Pack.State s,Player p,Location at) {
            if(c.wolf.isInWater() || at.getY()<pad.getY()-.03 || at.getY()>pad.getY()+1.02 ||
                    !clear(c,s,p,pad,end) || !c.motion.safeCombatPath(at,end))return false;
            if(at.getY()>pad.getY()+.03 && c.wolf.isOnGround()) {
                var contact=Traversal.contact(c,at,true);
                var aim=pad.clone();aim.setY(at.getY());
                var step=Traversal.dismount(c,at,aim,contact);
                if(step==null || step.distanceSquared(pad)>.0025)return false;
            } else if(c.wolf.isOnGround()) {
                if(!clear(c,s,p,at,end))return false;
            } else if(!LowStep.clearance(c,at,end,at.getY(),c.wolf.getBoundingBox().getMaxY()+
                    Math.max(0,c.wolf.getVelocity().getY())))return false;
            return at.distanceSquared(end)>.16 && Precision.steer(c.wolf,end,Pace.WALK);
        }
    }

    private static Descent down(Companion c,Pack.State s,Player p,Location a,Location b) {
        var contact=Traversal.contact(c,a,true);
        if(contact==null)return null;
        double best=-Double.MAX_VALUE;
        Descent choice=null;
        var eye=p.getEyeLocation();
        boolean exposed=Hunt.inReach(c,p,a,0);
        for(int i=0;i<8;i++){
            double dx=Math.cos(Math.PI*i/4),dz=Math.sin(Math.PI*i/4);
            var aim=a.clone().add(dx*1.48,0,dz*1.48);
            var pad=Traversal.dismount(c,a,aim,contact);
            if(pad==null || a.getY()-pad.getY()<.1 || !Stride.inside(c,p,pad) ||
                    !Perch.guardRoom(c,pad) || !Bypass.within(c,pad))continue;
            var end=pad.clone().add(dx*.83,0,dz*.83);
            if(!clear(c,s,p,pad,end) || !clear(c,s,p,end,end.clone().add(dx*.66,0,dz*.66)) ||
                    CloseRange.crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),end.getX()-a.getX(),
                            end.getZ()-a.getZ(),(c.wolf.getWidth()+p.getWidth())*.5+.24) ||
                    !exposed && !Stride.clear(c,p,a,end) || Evasion.crowd(c,end,c.app.time)>.60)continue;
            double gap=BiteWindow.gap(c,eye,end);
            if(gap<=best)continue;
            var runout=end;
            if(exposed && Hunt.inReach(c,p,end,.22)) {
                if(i%2!=0)continue;
                runout=lane(c,s,p,end,b,(int)Math.rint(dx),(int)Math.rint(dz),BiteWindow.reach(p)+1.1);
                if(runout==null)continue;
            }
            best=gap;choice=new Descent(pad,end,runout);
        }
        return choice;
    }

    // A ledge one step above a running current needs two different checks:
    // travel off the actual top, then wade along a supported, shallow bed.
    private record Drop(Location start,Location pad,Location end,int dx,int dz) {
        boolean room(Companion c,Pack.State s,Player p) {
            if(!Traversal.loaded(pad) || !Traversal.loaded(start) || !Traversal.loaded(end) ||
                    !Bank.shallow(c,pad,null) || !Stride.inside(c,p,pad) || !Perch.guardRoom(c,pad) ||
                    !Bypass.within(c,pad) || !Footing.clear(start,pad) || c.hazardAt(start) ||
                    !c.motion.safeCombatPath(start,pad) ||
                    !LowStep.clearance(c,start,pad,start.getY(),start.getY()+1.30+c.wolf.getHeight(),true) ||
                    Traversal.surface(c,start,.02,.02)==null || Landing.touchesSculk(start))return false;
            // Only the first supported water cell can receive the drop.
            var lip=pad.clone().subtract(dx*.84,0,dz*.84);
            if(lip.getBlockX()!=start.getBlockX() || lip.getBlockZ()!=start.getBlockZ()) {
                if(!Bank.shallow(c,lip,null))return false;
            }
            return clear(c,s,p,pad,pad.clone().add(dx*.82,0,dz*.82));
        }

        boolean drive(Companion c,Pack.State s,Player p,Location a) {
            double off=(a.getX()-start.getX())*dz-(a.getZ()-start.getZ())*dx;
            if(Math.abs(off)>.22 || a.getY()<pad.getY()-.02 || a.getY()>start.getY()+1.33 ||
                    !room(c,s,p))return false;
            var step=pad.clone().add(dx*.82,0,dz*.82);
            step.setY(a.getY());
            if(!LowStep.clearance(c,a,step,a.getY(),a.getY()+c.wolf.getHeight()+
                    Math.max(0,c.wolf.getVelocity().getY()),true))return false;
            return Precision.steer(c.wolf,step,c.app.cfg.fleeSpeed);
        }
    }

    private static Drop bank(Companion c,Pack.State s,Player p,Location a,Location b,int sides) {
        if(!c.wolf.isOnGround() || c.wolf.isInWater() || c.app.cfg.swimSpeed<=0 || c.rest.deepOwner ||
                c.diving.needsRescue || c.wolf.getRemainingAir()<Math.max(100,c.wolf.getMaximumAir()*.5) ||
                !trapped(sides,a.getX()-b.getX(),a.getZ()-b.getZ()) || !Hunt.inReach(c,p,a,0))return null;
        int sx=a.getX()<b.getX()?1:-1,sz=a.getZ()<b.getZ()?1:-1;
        for(int i=0;i<2;i++) {
            int dx=i==0?sx:0,dz=i==0?0:sz;
            if(Math.abs(dx*(b.getZ()-a.getZ())-dz*(b.getX()-a.getX()))<1.75)continue;
            var pad=a.clone().add(dx*1.25,0,dz*1.25);
            pad.setY(Math.ceil(a.getY())-1);
            if(!Traversal.loaded(pad) || !Bank.shallow(c,pad,null))continue;
            var end=lane(c,s,p,pad,b,dx,dz,BiteWindow.reach(p)+1.1);
            if(end==null)continue;
            var drop=new Drop(a,pad,end,dx,dz);
            if(drop.room(c,s,p))return drop;
        }
        return null;
    }

    static boolean recent(Pack.History h,long t) {
        return h.ownBite<h.direct && t>=h.direct && t-h.direct<=14;
    }

    // The player's blade can reach the top of the box over a lip that
    // hides both eyes. This exception is for a defensive exit only.
    static boolean exposed(Companion c,Pack.State s,Player p,Location a,long t) {
        if(!recent(s.enemy(p.getUniqueId()),t) || !Evasion.threat(c,p,a) ||
                !Hunt.inReach(c,p,a,.10) || c.wolf.isInWater())return false;
        var owner=c.owner();
        if(owner!=null && (!owner.canSee(p) || owner.isAlliedTo(p)))return false;
        var eye=p.getEyeLocation();
        var top=a.clone();top.setY(c.wolf.getBoundingBox().getMaxY()-.01);
        return eye.distanceSquared(top)<36 && Traversal.loaded(eye) && Traversal.loaded(top) &&
                eye.getWorld().isChunkLoaded(eye.getBlockX()>>4,top.getBlockZ()>>4) &&
                eye.getWorld().isChunkLoaded(top.getBlockX()>>4,eye.getBlockZ()>>4) &&
                ThreatCheck.open(eye,top.toVector(),null);
    }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a,long t) {
        return !c.ownerSneaking() && !c.diving.active && !c.reflex.leads(t) &&
                !Reputation.intervening(c) && Disengage.eligible(c,s,p,a,true) &&
                !PursuitPolicy.ranged(p,c) && (Evasion.visible(c,p) || exposed(c,s,p,a,t));
    }

    private Location ground(Companion c, Location at) {
        var a=at.clone();
        if(gap!=null)return a;
        if(drop!=null) {
            if(!c.wolf.isInWater() && !c.wolf.isUnderWater())return a;
            drop=null;
        }
        if(c.wolf.isInWater()) {
            if(c.wolf.isUnderWater())return null;
            if(Surf.flow(c,a)) {a.setY(a.getBlockY());return a;}
            a.setY(Waterline.surface(a));
            if(Math.abs(at.getY()-a.getY())>1.1)return null;
        } else if(!c.wolf.isOnGround()){
            if(hurdle!=null || descent!=null)return a;
            if(goal==null ||
                    at.getY()-goal.getY()>1.2 || at.getY()<goal.getY())return null;
            a.setY(goal.getY());
            if(Traversal.surface(c,a,.02,.02)==null && !Bank.shallow(c,a,null) || c.wolf.collidesAt(at))return null;
        }
        return a;
    }

    private boolean steer(Companion c,Pack.State s,Player p,Location a) {
        var b=p.getLocation();
        double margin=hurdle==null && descent==null &&
                Math.min(Math.abs(a.getX()-goal.getX()),Math.abs(a.getZ()-goal.getZ()))<.05?.04:.12;
        if(CloseRange.crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),
                goal.getX()-a.getX(),goal.getZ()-a.getZ(),(c.wolf.getWidth()+p.getWidth())*.5+margin))
            return false;
        if(gap!=null)return gap.drive(c,s,p,a);
        if(drop!=null)return drop.drive(c,s,p,a);
        if(descent!=null) {
            if(!c.wolf.isOnGround() || Math.abs(a.getY()-descent.pad().getY())>.03)
                return descent.drive(c,s,p,a);
            descent=null;
        }
        if(hurdle!=null) {
            if(c.wolf.isOnGround() && !Hunt.inReach(c,p,a,0) &&
                    BiteWindow.armed(c,s,p,a,c.app.time) && !Stride.clear(c,p,a,goal))return false;
            return hurdle.drive(c,s,p,a);
        }
        double d=a.distance(goal);
        if(d<.43 || Math.abs(a.getY()-goal.getY())>.03 || d>8)return false;
        var step=d<=2.5?goal:a.clone().add(goal.toVector().subtract(a.toVector()).multiply(2.5/d));
        if(!clear(c,s,p,a,step))return false;
        if(!c.wolf.isInWater() && !c.wolf.isOnGround()) {
            // Existing recoil often fits below a ceiling where a fresh
            // jump would hit it. Test this tick's actual swept headroom.
            double top=c.wolf.getBoundingBox().getMaxY()+Math.max(0,c.wolf.getVelocity().getY());
            if(!LowStep.clearance(c,a,step,a.getY()+(Bank.shallow(c,a,null)?1:0),top))return false;
        }
        double speed=c.wolf.isInWater()?Math.min(c.app.cfg.fleeSpeed,c.app.cfg.chaseSpeed)*c.app.cfg.swimSpeed:
                c.app.cfg.fleeSpeed;
        if(!Precision.steer(c.wolf,step,speed))return false;
        if(c.wolf.isInWater())SwimChase.shore(c,p,c.wolf.getLocation(),step);
        return true;
    }

    // Ask Paper for the water cells *below* the breathing plane. Keep
    // the normal path while it follows the checked corridor. Never accept
    // a dive, shortcut through a corner, or a partial route to the wall.
    private long pathAt;
    private boolean waterPath(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t) {
        if(!c.wolf.isInWater() || c.wolf.isUnderWater() || a.getY()!=goal.getY() ||
                OwnerIntent.horizontalSquared(a,goal)<1 || !Traversal.loaded(goal))return false;
        var wanted=goal.clone();
        if(Waterline.surface(goal)==goal.getBlockY())wanted.subtract(0,1,0);
        boolean keep=swimmingTo!=null && nav.hasPath() && s.goal==goal;
        if(!keep && (t<pathAt || !c.app.reservePath()))return false;
        if(!keep)pathAt=t+7;
        var path=keep?nav.getCurrentPath():nav.findPath(wanted);
        if(path==null || !path.canReachFinalPoint())return false;
        var end=PathNodes.end(c,path);
        if(end==null || end.getWorld()!=goal.getWorld() || end.distanceSquared(wanted)>.51)return false;
        var steps=PathNodes.steps(c,path);
        int start=Math.max(0,path.getNextPointIndex());
        if(start>=steps.size() || steps.size()-start>10)return false;
        var before=a;
        var b=p.getLocation();
        for(int i=start;i<steps.size();i++) {
            var node=steps.get(i);
            if(node.getWorld()!=a.getWorld() || node.getY()<a.getY()-1 || node.getY()>a.getY() ||
                    !Traversal.loaded(node) || c.hazardAt(node))return false;
            var point=node.clone();point.setY(a.getY());
            if(before.distanceSquared(point)>4.5 || !clear(c,s,p,before,point) ||
                    CloseRange.crosses(before.getX()-b.getX(),before.getZ()-b.getZ(),
                            point.getX()-before.getX(),point.getZ()-before.getZ(),(c.wolf.getWidth()+p.getWidth())*.5+.12))
                return false;
            before=point;
        }
        if(!keep && !nav.moveTo(path,Math.min(c.app.cfg.fleeSpeed,c.app.cfg.chaseSpeed)*c.app.cfg.swimSpeed))
            return false;
        swimmingTo=wanted;
        return true;
    }

    private void abandon(Companion c,Pack.State s,Pathfinder nav) {
        if(swimmingTo!=null && s.goal==goal && s.controlling && s.avoiding && nav.hasPath()) {
            var path=nav.getCurrentPath();
            var end=path==null?null:PathNodes.end(c,path);
            if(end!=null && end.getWorld()==swimmingTo.getWorld() && end.distanceSquared(swimmingTo)<=.51)
                Pack.hold(s,nav);
        }
        reset();
    }

    boolean move(Companion c,Pack.State s,Pack.History h,Player p,Location at,Location b,Pathfinder nav,long t,boolean aimed) {
        if(goal!=null && (t>=until || goal.getWorld()!=at.getWorld() || t>sent+4 ||
                s.goal!=goal || hurdle==null && drop==null && descent==null && !Hunt.inReach(c,p,at,.38) &&
                        !(c.wolf.isInWater() && p.isInWater() && aimed && t-h.direct<=32 &&
                                at.distanceSquared(b)<30 && Stride.clear(c,p,at,goal))))abandon(c,s,nav);
        int mask=goal==null?Enclosure.closingSides(c,at,t):0;
        boolean swimmer=c.wolf.isInWater() && p.isInWater() && h.ownBite<h.direct &&
                t-h.direct<=26 && at.distanceSquared(b)<30 && aimed;
        boolean stranded=goal==null && s.progress.stuck(t,10) && !c.wolf.isInWater() &&
                (!nav.hasPath() || s.progress.stuck(t,20)) && at.distanceSquared(b)<31 && !c.hazardAt(at) &&
                at.distanceSquared(b)>Math.pow(Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()),2);
        if(mask==0 && goal==null) {
            if(t<probe || !stranded && !swimmer && !Hunt.inReach(c,p,at,0))return false;
            boolean underAttack=h.ownBite<h.direct && t-h.direct<=26 &&
                    (h.chain>=2 || h.disengage.beaten(t));
            if(!stranded && !underAttack && (!aimed || !BiteWindow.armed(c,s,p,at,t)))return false;
        }
        if(!ready(c,s,p,at,t))return false;
        if(gap!=null && OwnerIntent.horizontalSquared(at,gap.turn())<=.10 && !SurfaceGap.occupied(at)) {
            goal=gap.end();gap=null;
        }
        if(gap==null && c.wolf.isInWater() && recent(h,t) && SurfaceGap.occupied(at)) {
            if(goal!=null)abandon(c,s,nav);
            probe=t+3;
            gap=SurfaceGap.find(c,s,p,at,b);
            if(gap==null)return false;
            goal=gap.turn();
            until=t+36;
        }
        var a=ground(c,at);
        if(a==null)return false;
        if(goal==null) {
            probe=t+3;
            if(stranded)descent=down(c,s,p,a,b);
            if(descent!=null)goal=descent.runout();
            else if(mask!=0)hurdle=exit(c,s,p,a,b,mask);
            else if(!c.wolf.isInWater()) {
                int sides=Enclosure.walls(a,c.wolf.getWidth()*.5,c.wolf.getHeight());
                if(stranded && !Hunt.inReach(c,p,a,0) && Integer.bitCount(sides)<3)return false;
                if(recent(h,t))drop=bank(c,s,p,a,b,sides);
                if(drop!=null)goal=drop.end();
                else hurdle=uphill(c,s,p,a,b,sides);
                if(drop==null && hurdle==null && Integer.bitCount(sides)>=3 && (s.progress.stuck(t,8) || aimed))
                    hurdle=exit(c,s,p,a,b,sides);
            }
            if(goal==null && hurdle==null && mask==0 && !swimmer && !Hunt.inReach(c,p,a,0))return false;
            if(goal==null)goal=hurdle==null?find(c,s,p,a,b):hurdle.end();
            if(goal==null)return false;
            blocked=-100;
            until=t+(c.wolf.isInWater()?92:drop!=null?68:28);
        }
        if(!steer(c,s,p,a)){
            long retry=probe;
            abandon(c,s,nav);probe=retry;
            return false;
        }
        if(gap==null && waterPath(c,s,p,a,nav,t))s.controlling=true;
        else {swimmingTo=null;Pack.hold(s,nav);}
        s.stride.reset();s.precision.fine.clearGuide();
        s.goal=goal;s.next=0;s.avoiding=true;s.flank=false;
        sent=t;
        return true;
    }

    void carry(Companion c,Pack.State s,Player p,long t) {
        if(goal==null || t!=sent+1 || s.goal!=goal || !s.controlling ||
                !p.getUniqueId().equals(s.foe) || c.wolf.getPathfinder().hasPath())return;
        var at=c.wolf.getLocation();
        if(at.getWorld()!=goal.getWorld() || !ready(c,s,p,at,t) || c.hazardAt(at) ||
                Pack.protectOwner(c,s.enemy(p.getUniqueId()),c.owner(),p.getLocation(),s.intent,t))return;
        var a=ground(c,at);
        if(a!=null)steer(c,s,p,a);
    }
}
