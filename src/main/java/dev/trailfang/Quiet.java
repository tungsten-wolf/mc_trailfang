package dev.trailfang;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Mild idle variation. One short voluntary step for an overlapping pair,
 * otherwise leave vanilla resting, looking and wandering alone. */
final class Quiet {
    private static final Map<Player,Quiet> groups=new WeakHashMap<>();
    private Location anchor,spot;
    private long since,next,until;
    private UUID mover;
    private int turn;
    private long stagger;

    static void clear(Player p) {groups.remove(p);}
    static void release(Companion c) {
        if(c.rest.spot==null)return;
        Pack.State state=Pack.data.get(c);
        if(state!=null && c.rest.spot==state.idle) {
            c.rest.spot=null;
            state.idle=null;
        }
    }

    private void reset(Location loc,long now) {
        anchor=loc;
        since=now;
        spot=null;
        mover=null;
    }

    static boolean waitTurn(Companion c, Location from,Location end) {
        double near=c.app.cfg.followDistance+1.5;
        if(groups.isEmpty() || from.distanceSquared(end)>near*near ||
                !Decision.optional(c,c.app.time) || c.wolf.getPathfinder().hasPath())return false;
        Player owner=c.owner();
        Quiet q=owner==null?null:groups.get(owner);
        if(q==null || q.stagger<=c.app.time || owner.isSprinting() || !c.wolf.hasLineOfSight(owner))return false;
        Pack.State state=Pack.state(c);
        if(state.departure!=q.stagger) {
            state.departure=q.stagger;
            state.followAt=c.app.time+Math.floorMod(c.wolf.getEntityId()+q.turn,5);
        }
        return c.app.time<state.followAt;
    }

    static void rest(Player owner,List<Companion> pack,long now) {
        if(pack.isEmpty() || owner.isFlying() || owner.isGliding() || owner.isInsideVehicle() ||
                owner.isInWater() || owner.isSneaking()) {clear(owner);return;}
        Location here=owner.getLocation();
        Quiet q=groups.computeIfAbsent(owner,k->new Quiet());
        if(q.anchor==null || q.anchor.getWorld()!=here.getWorld() || q.anchor.distanceSquared(here)>.48) {
            if(q.anchor!=null && q.anchor.getWorld()==here.getWorld() && now-q.since>=60 &&
                    !owner.isSprinting() && q.anchor.distanceSquared(here)<4)q.stagger=now+36;
            q.reset(here,now);
            return;
        }
        // Spread voluntary looks across the group. Food, return and work
        // always own their original timers, including after a fight.
        if(!owner.isSprinting() && now%3==0 && now-q.since>=6 &&
                pack.getFirst().app.activeShaft(owner)==null && !Terrain.inTunnel(here) &&
                !(owner.getTargetEntity(18,false) instanceof Wolf)) {
            Companion c=pack.get(Math.floorMod(now/3,pack.size()));
            Pack.state(c).watch.idle(c,owner,pack,here,now,now-q.since);
        }
        if(pack.size()<2 || now-q.since<70) return;
        if(q.spot!=null) {
            for(Companion c:pack) if(c.wolf.getUniqueId().equals(q.mover)) {
                Location at=c.wolf.getLocation();
                if(now<q.until && WorkSpace.available(c,now) && at.getWorld()==q.spot.getWorld() &&
                        at.distanceSquared(q.spot)>.28 && at.distanceSquared(q.spot)<4 &&
                        at.distanceSquared(here)<20 && owner.getTargetEntity(18,false)!=c.wolf &&
                        Pack.safe(c,q.spot) && (!c.app.cfg.routeSearch || !Heat.exposed(at,q.spot))
                        && !c.wolf.collidesAt(q.spot) &&
                        c.motion.safePath(at,q.spot) && Footing.clear(at,q.spot)) {
                    c.rest.spot=Pack.state(c).idle=q.spot;
                    return;
                }
                break;
            }
            q.spot=null;
        }
        if(now<q.next || now%10!=0)return;
        q.next=now+60+Math.floorMod(q.turn*23,61);
        if(Terrain.inTunnel(here) || pack.getFirst().app.activeShaft(owner)!=null ||
                owner.getTargetEntity(18,false) instanceof Wolf)return;
        int size=pack.size();
        for(int i=0;i<size;i++) {
            Companion c=pack.get(Math.floorMod(i+q.turn,size));
            if(!WorkSpace.available(c,now) || c.wolf.getPathfinder().hasPath())continue;
            Location at=c.wolf.getLocation();
            if(at.getWorld()!=here.getWorld() || at.distanceSquared(here)>16)continue;
            boolean crowded=at.distanceSquared(here)<.8;
            for(Companion m:pack)
                if(m!=c && m.wolf.getWorld()==here.getWorld() && at.distanceSquared(m.wolf.getLocation())<.81)
                    {crowded=true;break;}
            if(!crowded)continue;
            q.turn=(i+q.turn+1)%size;
            double initial=c.wolf.getUniqueId().hashCode()*.73+now*.15;
            for(int k=0;k<6;k++) {
                double angle=initial+k*2.4;
                Location p=at.clone().add(1.35*Math.cos(angle),0,1.35*Math.sin(angle));
                if(p.distanceSquared(here)<1.7 || p.distanceSquared(here)>=17 ||
                        !Pack.safe(c,p) || c.app.cfg.routeSearch && Heat.exposed(at,p)
                        || Manners.poor(p) || Landing.touchesSculk(p) || Traversal.walk(c,at,p,true)==null ||
                        !p.getWorld().getNearbyLivingEntities(p,.9,.8,e->e!=c.wolf).isEmpty())continue;
                q.mover=c.wolf.getUniqueId();
                q.spot=p;
                q.until=now+14;
                c.rest.spot=Pack.state(c).idle=p;
                return;
            }
            return;
        }
    }
}
