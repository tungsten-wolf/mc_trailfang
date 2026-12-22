package dev.trailfang;

import java.util.UUID;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;

/** Count unanswered hits, independently of the player's hostility record. */
final class Pressure {
    /** Independent of combat memory so sitting passengers can still get out. */
    static final class Ride {
        private UUID vehicle;
        private long last;
        private boolean pending;
        void hit(UUID id,long now) {
            pending=id.equals(vehicle) && now-last<=60;
            vehicle=id;
            last=now;
        }
        void clear() { vehicle=null; pending=false; }
        boolean pending() { return pending; }
        boolean consume(UUID current) {
            boolean leave=pending && vehicle.equals(current);
            clear();
            return leave;
        }
    }
    private UUID source;
    private long last=-100, since=-1, until;
    private int hits;
    private Vector origin;
    private double gap;
    private record Loss(long time,double fraction) {}
    private final java.util.ArrayDeque<Loss> losses=new java.util.ArrayDeque<>();
    boolean burst(long now,double amount,double max,double limit) {
        if (amount<=0 || max<=0) return false;
        while (!losses.isEmpty() && now-losses.peekFirst().time()>=40) losses.removeFirst();
        double total=amount/max;
        for (Loss loss:losses) total+=loss.fraction;
        losses.addLast(new Loss(now,amount/max));
        if (total+1e-9<limit) return false;
        losses.clear();
        return true;
    }
    void force(UUID id,long now,Vector position,double distance) {
        if (!fleeing(now)) { origin=position.clone(); gap=distance; since=now; }
        source=id;
        hits=Math.max(2,hits);
        last=now;
        until=Math.max(until,now+80);
    }
    void clear() { losses.clear(); answered(); }
    void answered() {
        source=null;
        since=-1;
        last=-100;
        until=0;
        hits=0;
        origin=null;
    }
    long elapsed(long now){return fleeing(now)?now-since:0;}
    boolean fleeing(long now) { return since>=0 && now<until; }
    void hurt(UUID id,boolean avoidPlayer,long now,Vector position,double distance) {
        if (now-last>80) answered();
        hits++;
        last=now;
        if (hits<2 && !avoidPlayer) return;
        if (!fleeing(now)) {
            origin=position.clone();
            gap=distance;
            since=now;
        } else if (!id.equals(source)) gap=distance;
        source=id;
        until=now+80;
    }
    LivingEntity threat(Wolf w,long now) {
        if (!fleeing(now) || source==null) return null;
        if (Bukkit.getEntity(source) instanceof LivingEntity enemy && enemy.getWorld()==w.getWorld()
                && enemy.isValid() && !enemy.isDead()) return enemy;
        source=null;
        return null;
    }
    boolean pinned(long now, Vector current,double distance,boolean visible) {
        if (!fleeing(now) || hits<2 || now-since<16) return false;
        if (last>=since+8 && now-last<=12) return true;
        return visible && (current.distanceSquared(origin)<2.25 || distance<gap+1.25);
    }
    boolean failed(Wolf w,long now) {
        if (hits<2 || !fleeing(now) || now-since<16) return false;
        LivingEntity enemy=threat(w,now);
        if (enemy==null) return false;
        Location here=w.getLocation();
        var max=w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        boolean critical=max!=null && w.getHealth()<=.25*max.getValue();
        return pinned(now,here.toVector(),here.distance(enemy.getLocation()),w.hasLineOfSight(enemy))
                && needRescue(critical,currentProgress(here),now-since,now-last);
    }
    private double currentProgress(Location here) { return here.toVector().distanceSquared(origin); }
    static boolean needRescue(boolean critical,double progressSq,long elapsed,long lastHitAgo) {
        return critical || elapsed>=24 && (progressSq<2.25 || lastHitAgo<=8 && elapsed>=36);
    }
    boolean safeReturn(Location landing,Wolf w,long now) {
        LivingEntity e=threat(w,now);
        if (e==null || e.getWorld()!=landing.getWorld()) return true;
        return landing.distanceSquared(e.getLocation())>=9;
    }
}
