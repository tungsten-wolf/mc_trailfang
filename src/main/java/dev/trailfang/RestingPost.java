package dev.trailfang;

import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;

/** The spot at which an idle pet sat down. A passive shove does not move
 * the order, a push from the owner does. An owner command, a lead, transport
 * or another job can end it. */
final class RestingPost {
    private Location seat,destination,order;
    private Block avoid;
    private long retry,until,refresh,unsafeUntil;
    private boolean sidestep;
    private long pushed=-1;
    /** Where the last push of the owner ended. Even with lava or fire next to it, it stays there as long as nothing touches it. */
    private Location dared;
    /** The owner pushed it into something that hurts. The first spot beside that is its place. */
    private long burnt=-1;
    /** A visitor who touches a wolf while it moves off its seat pushes it. */
    private static final double TOUCH=.12;
    /** Each push counts once: when it leaves the seat, and again when it gets this much farther away. */
    private static final double FARTHER=.5;
    private static final int COUNTED=40, BLAMED=30, STANDS=240, BREATH=60, OUT=100;
    private UUID pusher;
    private long blamed=-1000,counted=-1000;
    private double gap;
    private Location before;

    // Post orders are recorded before the swim. Reaching the tolerance
    // radius, then sliding against a neighbour, is not a new order.
    void returned(Location home, long now) {
        if (pushed >= 0 || destination != null || order != null) return;
        seat = home.clone();
        // Let the tail of the pack finish crossing before trying again.
        retry = Math.max(retry, now + 30);
    }

    void discard(){
        seat=destination=order=null;avoid=null;
        retry=until=refresh=unsafeUntil=0;sidestep=false;
        gap=0;before=null;
    }
    void transported(Companion c){
        if(order!=null && c.sitHome==order && !c.transferring)c.clearSitHome();
        discard();
    }
    static boolean walking(Companion c){
        var state=Pack.data.get(c);
        return state!=null && state.seat.order!=null && state.seat.order==c.sitHome &&
                state.seat.destination!=null && c.app.time<state.seat.until;
    }
    static boolean displaced(double dx,double dy,double dz){
        return dx*dx+dz*dz>=.3*.3 || Math.abs(dy)>.6;
    }
    private static boolean free(Companion c,Location to){
        if(!Traversal.loaded(to) || c.hazardAt(to) || Landing.touchesSculk(to) ||
                Traversal.surface(c,to,.04,.04)==null)return false;
        return to.getWorld().getNearbyLivingEntities(to,.45,.65,e->e!=c.wolf && e.isCollidable() && !intruder(c,e)).isEmpty();
    }
    /** A stranger on the seat does not keep the wolf from it. It stands up against him until he makes room. */
    private static boolean intruder(Companion c,Entity e){return e instanceof Player p && Reputation.guard(c,p);}
    private static boolean walk(Companion c,Location from,Location to){
        if(from.distanceSquared(to)>9.60)return false;
        Location end=Traversal.walk(c,from,to,true);
        return end!=null && Math.abs(end.getY()-to.getY())<.04;
    }
    // Check actual support next to the mined cell, including short steps.
    // Leave the full width of the wolf clear of the disappearing block.
    private static Location beside(Companion c,Location at,Block mined){
        double best=Double.POSITIVE_INFINITY;
        Location chosen=null;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(dx==0 && dz==0)continue;
            Location centre=new Location(at.getWorld(),mined.getX()+dx+.5,at.getY(),mined.getZ()+dz+.5);
            var to=Traversal.surface(c,centre,.6,.6);
            if(to==null || !free(c,to) || !Perch.guardRoom(c,to) || !walk(c,at,to))continue;
            double cost=to.distanceSquared(at)+Math.abs(at.getY()-to.getY());
            if(cost<best){best=cost;chosen=to;}
        }
        return chosen;
    }
    void mining(Companion c,Block b,long now){
        avoid=b;unsafeUntil=now+30;
        Wolf w=c.wolf;
        if(sidestep || !Enclosure.ready(c) || w.getTarget()!=null || c.sitHome!=order ||
                c.hazardAt(w.getLocation()) || Reputation.intervening(c))return;
        var at=w.getLocation();
        var safe=beside(c,at,b);
        if(safe==null)return;
        if(w.isSitting() && seat==null)seat=at.clone();
        start(c,safe,true,now);
    }
    // The owner needs this exact spot. Unlike a passive shove, this moves the order itself.
    boolean makeRoom(Companion c,Predicate<BoundingBox> blocked,long now){
        Wolf w=c.wolf;
        if(destination!=null)return true;
        if(!w.isSitting() || !Enclosure.ready(c) || w.getTarget()!=null || c.sitHome!=order ||
                Reputation.intervening(c))return false;
        var at=w.getLocation();
        double best=Double.POSITIVE_INFINITY;
        Location chosen=null;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(dx==0 && dz==0)continue;
            Location centre=at.toBlockLocation().add(.5+dx,0,.5+dz);
            centre.setY(at.getY());
            var to=Traversal.surface(c,centre,.6,.6);
            if(to==null || blocked.test(w.getBoundingBox().shift(to.toVector().subtract(at.toVector()))) ||
                    !free(c,to) || !walk(c,at,to))continue;
            double cost=to.distanceSquared(at)+Math.abs(at.getY()-to.getY())+(Manners.poor(to)?1.5:0);
            if(cost<best){best=cost;chosen=to;}
        }
        if(chosen==null)return false;
        seat=chosen;
        start(c,chosen,true,now);
        if(destination==null){seat=null;return false;}
        return true;
    }
    /** The safe exit was checked by StepAside. A hazard can lift a wolf
     * from its seat one tick before the owner asks it to move. */
    void nudge(Companion c, Location exit, long now) {
        if (destination != null || !c.wolf.isSitting() && c.sitHome == null) return;
        seat=exit;
        start(c,exit,true,now);
        if (destination==null) seat=null;
        else c.sitAlertUntil=now+3;
    }
    /** The owner hit this wolf or reeled it in. Its place will be wherever it comes to rest. */
    void pushed(Companion c,long now){
        Wolf w=c.wolf;
        Location home=c.sitHome;
        if(w.isSitting() || home!=null && w.getTarget()==null && home.getWorld()==w.getWorld() &&
                home.distanceSquared(w.getLocation())<=9){pushed=now;burnt=-1;}
    }
    /** Whether the push still carries the wolf. */
    private boolean sliding(Companion c,long t){
        Wolf w=c.wolf;
        long past=t-pushed;
        if(!untouched(c,w.getLocation()))burnt=t;
        if(w.isLeashed() || w.isInsideVehicle() || w.getTarget()!=null || c.transferring || w.isInWater() || w.isInLava()){
            pushed=-1;return false;
        }
        var v=w.getVelocity();
        // A standing wolf walks as soon as it lands, so its speed no longer tells when the push ends.
        if(past<60 && (past<3 || !w.isOnGround() || w.isSitting() && Math.hypot(v.getX(),v.getZ())>.03)){
            if(destination!=null){
                until=Math.max(until,t+18);
                c.sitAlertUntil=Math.max(c.sitAlertUntil,t+3);
            }
            return true;
        }
        pushed=-1;
        Location here=w.getLocation();
        // Magma and the like do not become its place.
        if(w.isSitting())dared=here.clone();
        if(!w.isOnGround() || c.hazardAt(here) && !dares(c,here))return false;
        if(w.isSitting()){
            seat=here;destination=order=null;
        }else if(c.sitHome!=null){
            seat=destination=order=null;sidestep=false;
            c.setSitHome(here);
        }
        return false;
    }
    /** Out of the lava or off the magma into which the owner pushed it. */
    private boolean out(Companion c,long t){
        Wolf w=c.wolf;
        Location at=w.getLocation();
        if(t-burnt>OUT || w.getTarget()!=null || w.isLeashed() || w.isInsideVehicle() || c.sitHome==null){burnt=-1;return false;}
        if(!w.isOnGround() || w.isInWater() || w.isInLava() || !untouched(c,at) || c.blastAt(at) || !Enclosure.ready(c) ||
                Traversal.surface(c,at,.04,.04)==null)return false;
        burnt=-1;
        discard();
        dared=at.clone();
        c.setSitHome(at);
        c.reSitAtHome();
        return true;
    }
    /** The danger is next to this spot, not on it or under it. */
    private static boolean beside(Companion c,Location at){
        return untouched(c,at) && c.hazardAt(at) && !c.blastAt(at);
    }
    private static boolean untouched(Companion c,Location at){
        return !Landing.danger(at.getBlock().getType()) && !Landing.danger(at.clone().subtract(0,.1,0).getBlock().getType()) &&
                c.wolf.getFireTicks()<=0;
    }
    /** Whether it stays seated in spite of the danger beside it, because the owner pushed or is pushing it there. */
    boolean dares(Companion c,Location at){
        if(pushed>=0 && c.wolf.isSitting()){
            boolean fine=untouched(c,at);
            if(!fine)burnt=c.app.time;
            return fine;
        }
        if(dared==null)return false;
        if(dared.getWorld()==at.getWorld() && dared.distanceSquared(at)<.09)return beside(c,at);
        dared=null;
        return false;
    }
    /** This visitor reeled the wolf in, or something of his threw it. */
    void blame(Player p,long now){pusher=p.getUniqueId();blamed=now;}

    /** Where a wolf belongs that a stranger has just moved, or that nobody meant to move. Null if the owner moved it. */
    Location kept(Companion c){
        return seat==null || pushed>=0 || seat.getWorld()!=c.wolf.getWorld() ||
                seat.distanceSquared(c.wolf.getLocation())>144?null:seat.clone();
    }

    /** Looks for the visitor behind each move away from the seat. */
    private void pushedBy(Companion c,Location here,long t){
        Location was=before;
        before=here;
        if(was==null || was.getWorld()!=here.getWorld() || seat==null || sidestep || c.wolf.getTarget()!=null)return;
        double now=Math.sqrt(OwnerIntent.horizontalSquared(here,seat));
        if(now>Math.sqrt(OwnerIntent.horizontalSquared(was,seat))+.004)
            for(Entity e:c.wolf.getWorld().getNearbyEntities(c.wolf.getBoundingBox().expand(TOUCH))){
                Player p=e instanceof Player q?q:e.getPassengers().isEmpty()?null:e.getPassengers().getFirst() instanceof Player q?q:null;
                if(p!=null && Reputation.guard(c,p)){blame(p,t);break;}
            }
        if(now<.2){gap=0;return;}
        if(t-blamed>BLAMED || t-counted<COUNTED || (gap==0?!displaced(here.getX()-seat.getX(),0,here.getZ()-seat.getZ()):now<gap+FARTHER))return;
        Player p=c.app.getServer().getPlayer(pusher);
        gap=now;counted=t;
        if(p!=null)Reputation.shoved(c,p);
    }
    void delay(Block b,long until){if(b.equals(avoid))unsafeUntil=until;}
    void end(Block b,long t){if(b.equals(avoid))unsafeUntil=t+5;}

    /** The last step home. A guard that sat down as soon as it was near would end up somewhere else each time. */
    boolean settle(Companion c,long now){
        Location home=c.sitHome,here=c.wolf.getLocation();
        if(home==null || destination!=null)return destination!=null;
        if(!displaced(here.getX()-home.getX(),here.getY()-home.getY(),here.getZ()-home.getZ()) || now<retry ||
                !c.wolf.isOnGround() || c.wolf.isInWater() || !Enclosure.ready(c) || !free(c,home) || !walk(c,here,home))return false;
        seat=home.clone();order=home;
        destination=seat;sidestep=false;until=now+40;refresh=now;
        c.sitAlertUntil=Math.max(c.sitAlertUntil,now+3);
        return true;
    }
    private void start(Companion c,Location to,boolean step,long now){
        var w=c.wolf;
        if(w.isSitting()){
            c.app.syncingPack=true;
            try{w.setSitting(false);}finally{c.app.syncingPack=false;}
            if(w.isSitting())return;
        }
        if(seat!=null){
            c.setSitHome(to);order=c.sitHome;
            c.sitAlertUntil=Math.max(c.sitAlertUntil,now+3);
        }
        destination=to;sidestep=step;until=now+(step?18:80+(int)(10*w.getLocation().distance(to)));refresh=now;
    }
    private void finish(Companion c,long now){
        boolean ordered=order!=null && order==c.sitHome;
        retry=now+(now>=until+STANDS?BREATH:12);
        destination=order=null;sidestep=false;
        if(!ordered)return;
        var at=c.wolf.getLocation();
        if(Enclosure.ready(c) && c.wolf.getTarget()==null && !c.hazardAt(at) &&
                Traversal.surface(c,at,.04,.04)!=null)c.reSitAtHome();
    }
    private boolean steer(Companion c,Location here,long t){
        var w=c.wolf;
        var nav=w.getPathfinder();
        if(walk(c,here,destination)){
            if(nav.hasPath())nav.stopPathfinding();
            return Precision.steer(w,destination,1.);
        }
        if(sidestep)return false;
        if(nav.hasPath() && t<refresh)return true;
        if(!c.app.reservePath())return true;
        refresh=t+8;
        var route=nav.findPath(destination);
        return Routes.usable(c,route,destination,true) &&
                PathNodes.end(c,route).distanceSquared(destination)<=1 && nav.moveTo(route,1.);
    }

    /** The visitor who stands on the seat, once the wolf is in front of him. */
    private Player rival(Companion c){
        if(c.wolf.getLocation().distanceSquared(destination)>2.2)return null;
        for(var e:destination.getWorld().getNearbyLivingEntities(destination,.45,.65,e->intruder(c,e)))return (Player)e;
        return null;
    }

    void tick(Companion c,long t){
        Wolf w=c.wolf;
        if(t>unsafeUntil)avoid=null;
        if(pushed>=0 && sliding(c,t) || burnt>=0 && !w.isSitting() && out(c,t))return;
        if(seat==null && destination==null && !w.isSitting())return;
        // Water and fire make it stand up first. Until then its place is not forgotten.
        if(w.isSitting() && seat!=null && order==null && destination==null && (w.isInWater() || w.isInLava() || w.getFireTicks()>0))return;
        // Seated near its place by another rule. The place itself stays where it was.
        if(order!=null && c.sitHome==null && w.isSitting() && seat!=null){order=destination=null;sidestep=false;retry=t+12;}
        if(c.sitHome!=order || w.isLeashed() || w.isInsideVehicle() || !w.getPassengers().isEmpty() ||
                w.getTarget()!=null || c.escape!=null || c.retreating || c.returningToOwner ||
                c.transferring || c.restricted || c.kite!=null || c.onUrgentMission() ||
                c.app.syncingPack || c.app.time<c.recallUntil || w.getFireTicks()>0 ||
                w.isInWater() || w.isInLava() || Reputation.intervening(c)){
            discard();return;
        }
        if(destination==null && !w.isSitting()){discard();return;}
        if(seat!=null && seat.getWorld()!=w.getWorld() || destination!=null && destination.getWorld()!=w.getWorld()){
            discard();return;
        }
        Location here=w.getLocation();
        pushedBy(c,here,t);
        if(!w.isOnGround() || !Enclosure.ready(c))return;
        if(destination==null){
            if(seat==null){seat=here;return;}
            if(t<retry || !displaced(here.getX()-seat.getX(),here.getY()-seat.getY(),here.getZ()-seat.getZ()))return;
            retry=t+8;
            if(t<=unsafeUntil || !free(c,seat) || c.hazardAt(here))return;
            start(c,seat,false,t);
            if(destination==null)return;
        }
        if(w.isSitting()){discard();return;}
        Player rival=sidestep?null:rival(c);
        if(rival!=null && !c.hazardAt(here) && t<until+STANDS){
            // Lean against him and look him in the face. His client gives way a little, as with every mob.
            if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
            if(here.distanceSquared(destination)>.01)Precision.steer(w,destination,1.);
            w.lookAt(rival,30,25);
            if(order!=null)c.sitAlertUntil=Math.max(c.sitAlertUntil,t+3);
            return;
        }
        if(here.distanceSquared(destination)<.04 || t>=until || !free(c,destination) ||
                c.hazardAt(here) || !steer(c,here,t)){
            finish(c,t);return;
        }
        if(order!=null)c.sitAlertUntil=Math.max(c.sitAlertUntil,t+3);
    }
}
