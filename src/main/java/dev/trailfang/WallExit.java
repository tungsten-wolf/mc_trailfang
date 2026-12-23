package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A wolf hit back into a corner can be inside the sword arc with no
 * outward first step. Check a complete path along the wall to safety. */
final class WallExit {
    private Location goal;
    private Hurdle hurdle;
    private long until, probe, sent=-1, blocked=-100;

    boolean boxed(long t) { return goal==null && t>=blocked && t-blocked<=14; }

    void reset() {
        goal=null;
        hurdle=null;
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
        if (c.wolf.isInWater() && (Waterline.surface(a)==a.getBlockY() || Waterline.surface(to)==to.getBlockY()))
            return SwimChase.clear(c,p,a,to);
        if (c.hazardAt(to)) return false;
        var end=Traversal.walk(c,a,to,true);
        return end!=null && Math.abs(end.getY()-to.getY())<.03;
    }

    private static Location lane(Companion c, Pack.State s, Player p, Location a, Location foe,
                                 int dx, int dz, double r) {
        double x=foe.getX()-a.getX(), z=foe.getZ()-a.getZ();
        double across=Math.abs(x*dz-z*dx);
        if(across<c.wolf.getWidth()/2+p.getWidth()/2+.2)return null;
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
        if(!trapped(sides,x,z))return null;
        int dx=x<0?1:-1,dz=z<0?1:-1;
        // Surf already knows how to get onto a nearby bank.
        if(c.wolf.isInWater() && (nearbyBank(c,p,a,dx,0) || nearbyBank(c,p,a,0,dz)))return null;
        double reach=BiteWindow.reach(p)+1.1;
        var first=lane(c,s,p,a,b,dx,0,reach);
        var second=lane(c,s,p,a,b,0,dz,reach);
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

    // Only a recent, physical closure can start a hop out of a one-wide pen.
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
            if(!Footing.clear(level,end) || !c.motion.safeCombatPath(level,end) ||
                    !LowStep.overhead(c,level,end,y+1))return false;
            double before=distance(a)-.89;
            if(before>.02 && !clear(c,s,p,level,level.clone().add(dx*before,0,dz*before)))return false;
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
            return Precision.steer(c.wolf,end,1.2);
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
            var gap=over(c,s,p,a,b,dx,dz,3);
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

    private static boolean ready(Companion c,Pack.State s,Player p,Location a,long t) {
        return !c.ownerSneaking() && !c.diving.active && !c.reflex.leads(t) &&
                !Reputation.intervening(c) && Disengage.eligible(c,s,p,a,true) &&
                !PursuitPolicy.ranged(p,c) && Evasion.visible(c,p);
    }

    private Location ground(Companion c, Location at) {
        var a=at.clone();
        if(c.wolf.isInWater()) {
            if(c.wolf.isUnderWater())return null;
            a.setY(Waterline.surface(a));
            if(Math.abs(at.getY()-a.getY())>1.1)return null;
        } else if(!c.wolf.isOnGround()){
            if(hurdle!=null)return a;
            if(goal==null || c.wolf.getVelocity().getY()>.13 ||
                    at.getY()-goal.getY()>1.2 || at.getY()<goal.getY())return null;
            a.setY(goal.getY());
            if(Traversal.surface(c,a,.02,.02)==null)return null;
        }
        return a;
    }

    private boolean steer(Companion c,Pack.State s,Player p,Location a) {
        var b=p.getLocation();
        if(CloseRange.crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),
                goal.getX()-a.getX(),goal.getZ()-a.getZ(),(c.wolf.getWidth()+p.getWidth())*.5+.12))
            return false;
        if(hurdle!=null) {
            if(c.wolf.isOnGround() && !Hunt.inReach(c,p,a,0) &&
                    BiteWindow.armed(c,s,p,a,c.app.time) && !Stride.clear(c,p,a,goal))return false;
            return hurdle.drive(c,s,p,a);
        }
        double d=a.distance(goal);
        if(d<.43 || Math.abs(a.getY()-goal.getY())>.03 || d>8)return false;
        var step=d<=2.5?goal:a.clone().add(goal.toVector().subtract(a.toVector()).multiply(2.5/d));
        if(!clear(c,s,p,a,step))return false;
        double speed=c.wolf.isInWater()?Math.min(c.app.cfg.fleeSpeed,c.app.cfg.chaseSpeed)*c.app.cfg.swimSpeed:
                Math.min(c.app.cfg.fleeSpeed,1.36);
        if(!Precision.steer(c.wolf,step,speed))return false;
        if(c.wolf.isInWater())SwimChase.shore(c,p,c.wolf.getLocation(),step);
        return true;
    }

    boolean move(Companion c,Pack.State s,Pack.History h,Player p,Location at,Location b,Pathfinder nav,long t,boolean aimed) {
        if(goal!=null && (t>=until || goal.getWorld()!=at.getWorld() || t>sent+4 ||
                s.goal!=goal || hurdle==null && !Hunt.inReach(c,p,at,.38))) reset();
        int mask=goal==null?Enclosure.closingSides(c,at,t):0;
        if(mask==0 && goal==null) {
            if(t<probe || !Hunt.inReach(c,p,at,0))return false;
            boolean underAttack=h.ownBite<h.direct && t-h.direct<=26 &&
                    (h.chain>=2 || h.disengage.beaten(t));
            if(!underAttack && (!aimed || !BiteWindow.armed(c,s,p,at,t)))return false;
        }
        if(!ready(c,s,p,at,t))return false;
        var a=ground(c,at);
        if(a==null)return false;
        if(goal==null) {
            probe=t+5;
            hurdle=mask==0?null:exit(c,s,p,a,b,mask);
            if(hurdle==null && mask!=0)return false;
            goal=hurdle==null?find(c,s,p,a,b):hurdle.end();
            if(goal==null)return false;
            blocked=-100;
            until=t+(c.wolf.isInWater()?92:28);
        }
        if(!steer(c,s,p,a)){goal=null;hurdle=null;return false;}
        Pack.hold(s,nav);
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
