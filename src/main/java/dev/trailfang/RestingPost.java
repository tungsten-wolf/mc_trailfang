package dev.trailfang;

import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.block.Block;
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

    void discard(){
        seat=destination=order=null;avoid=null;
        retry=until=refresh=unsafeUntil=0;sidestep=false;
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
        return dx*dx+dz*dz>=.36*.36 || Math.abs(dy)>.6;
    }
    private static boolean free(Companion c,Location to){
        if(!Traversal.loaded(to) || c.hazardAt(to) || Landing.touchesSculk(to) ||
                Traversal.surface(c,to,.04,.04)==null)return false;
        return to.getWorld().getNearbyLivingEntities(to,.45,.65,e->e!=c.wolf && e.isCollidable()).isEmpty();
    }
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
    /** The owner hit this wolf or reeled it in. Its place will be wherever it comes to rest. */
    void pushed(Companion c,long now){
        Wolf w=c.wolf;
        Location home=c.sitHome;
        if(w.isSitting() || home!=null && w.getTarget()==null && home.getWorld()==w.getWorld() &&
                home.distanceSquared(w.getLocation())<=9)pushed=now;
    }
    /** Whether the push still carries the wolf. */
    private boolean sliding(Companion c,long t){
        Wolf w=c.wolf;
        long past=t-pushed;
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
        if(!w.isOnGround() || c.hazardAt(here))return false;
        if(w.isSitting()){
            seat=here;destination=order=null;
        }else if(c.sitHome!=null){
            seat=destination=order=null;sidestep=false;
            c.setSitHome(here);
        }
        return false;
    }
    void delay(Block b,long until){if(b.equals(avoid))unsafeUntil=until;}
    void end(Block b,long t){if(b.equals(avoid))unsafeUntil=t+5;}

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
        destination=to;sidestep=step;until=now+(step?18:80);refresh=now;
    }
    private void finish(Companion c,long now){
        boolean ordered=order!=null && order==c.sitHome;
        destination=order=null;sidestep=false;
        retry=now+12;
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

    void tick(Companion c,long t){
        Wolf w=c.wolf;
        if(t>unsafeUntil)avoid=null;
        if(pushed>=0 && sliding(c,t))return;
        if(seat==null && destination==null && !w.isSitting())return;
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
        if(!w.isOnGround() || !Enclosure.ready(c))return;
        Location here=w.getLocation();
        if(destination==null){
            if(seat==null){seat=here;return;}
            if(t<retry || !displaced(here.getX()-seat.getX(),here.getY()-seat.getY(),here.getZ()-seat.getZ()))return;
            retry=t+8;
            if(t<=unsafeUntil || !free(c,seat) || c.hazardAt(here))return;
            start(c,seat,false,t);
            if(destination==null)return;
        }
        if(w.isSitting()){discard();return;}
        if(here.distanceSquared(destination)<.04 || t>=until || !free(c,destination) ||
                c.hazardAt(here) || !steer(c,here,t)){
            finish(c,t);return;
        }
        if(order!=null)c.sitAlertUntil=Math.max(c.sitAlertUntil,t+3);
    }
}
