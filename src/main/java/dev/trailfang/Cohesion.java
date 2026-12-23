package dev.trailfang;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/** Decide the limits of one pursuit before the first target can change. Only
 * already hostile, available escorts of the same owner participate. The
 * original Combat.legal and TargetAssignment.assign still choose every actual target. */
final class Cohesion {
    private Cohesion() {}

    private record View(long tick, boolean close, boolean contact, double farthest, boolean hurt, long lastHit, int ready) {}
    private static final Map<Player, Map<UUID,View>> views=new WeakHashMap<>();

    private static boolean escort(Companion c,Player owner,Player foe) {
        return c.ownerId.equals(owner.getUniqueId()) && c.sitHome==null &&
                c.wolf.getWorld()==foe.getWorld() && !c.restricted && c.canFight() &&
                c.grudge.foes.contains(foe.getUniqueId()) && !c.wolf.isAlliedTo(foe);
    }

    private static View view(Companion c,Player owner,Player foe) {
        var map=views.computeIfAbsent(foe,k->new HashMap<>());
        long t=c.app.time;
        View saved=map.get(c.ownerId);
        if(saved!=null && saved.tick==t) return saved;
        if(map.size()>16) map.values().removeIf(v->v.tick<t-2 || v.tick>t);
        Location enemy=foe.getLocation(), origin=owner.getLocation();
        boolean close=false,hurt=false,contact=false;
        double farthest=0;
        long hit=-9999;
        int ready=0;
        for(Companion m:c.app.pets.values()) {
            if(!m.ownerId.equals(c.ownerId) || m.sitHome!=null || m.wolf.getWorld()!=enemy.getWorld())continue;
            Pack.State state=Pack.data.get(m);
            Pack.History h=state==null?null:state.enemies.get(foe.getUniqueId());
            if(h!=null) hit=Math.max(hit,h.ownerHit);
            if(!escort(m,owner,foe))continue;
            Location at=m.wolf.getLocation();
            if(PursuitPolicy.chasing(m,foe) && at.distanceSquared(enemy)<=64) {
                close=true;
                if(!contact) {
                    double bite=Tactics.meleeReach(m.wolf.getWidth(),foe.getWidth());
                    contact=at.distanceSquared(enemy)<=bite*bite && m.wolf.hasLineOfSight(foe);
                }
            }
            farthest=Math.max(farthest,at.distanceSquared(origin));
            hurt|=m.wolf.getHealth()<m.maxHP()*.5;
            ready++;
        }
        View result=new View(t,close,contact,farthest,hurt,hit,ready);
        map.put(c.ownerId,result);
        return result;
    }

    static boolean close(Companion c,Player owner,Player foe) {
        return view(c,owner,foe).close;
    }

    static void changed(Player foe) {views.remove(foe);}

    // For an existing, visible bite only, allow a small margin beyond the
    // twelve-block start line. Both assignment and pack legality read the
    // same pre-assignment view. No timer, no remembered permission to chase.
    private static double distanceLimit(View v,double original) {
        return v.contact ? 13.5*13.5 : original;
    }

    static double engageLimit(double original,Companion c,Player owner,LivingEntity target) {
        if(!(target instanceof Player foe) || owner==null || c.sitHome!=null ||
                owner.getWorld()!=foe.getWorld())return original;
        return distanceLimit(view(c,owner,foe),original);
    }

    static boolean allow(Companion c,Player owner,Player foe) {
        if(owner.getWorld()!=foe.getWorld())return false;
        long t=c.app.time;
        View v=view(c,owner,foe);
        double gap=owner.getLocation().distanceSquared(foe.getLocation());
        if(!Campaign.pursue(owner,foe,t,gap,t-v.lastHit<=24))return false;
        // Close defence is never withheld for a distant straggler. Independent
        // retreats, blast escapes and recalls have already left this group.
        if(gap<=64 || v.ready<2)return true;
        if(Urgency.critical(owner,c.app.cfg.critical) && v.farthest>=100)return false;
        int limit=PursuitPolicy.range(PursuitPolicy.shots().active(foe.getUniqueId(),c.ownerId),v.close,0);
        if(v.farthest>limit*limit)return false;
        // Mirror the original half-health / twelve-block gate in TargetAssignment.assign.
        // Apply it to the pursuit rather than leaving the injured escort alone.
        return gap<=distanceLimit(v,144) || !v.hurt || PvpTactics.holdingRanged(foe) ||
                c.app.hazards.recentlyShot(foe.getUniqueId(),t);
    }

    // The caller has already verified eligibility, including Combat.legal.
    // An old returningToOwner flag must not strand an able wolf after a turn.
    static boolean commit(boolean original,Companion c,Player owner,LivingEntity target) {
        if(original || !(target instanceof Player p) || c.sitHome!=null || c.restricted)return original;
        return view(c,owner,p).ready>=2 && allow(c,owner,p);
    }

    // Only relax the distance-based availability check inside TargetAssignment.assign.
    // Never set a target, invent a grievance or override a non-PvP assignment.
    static boolean returning(Companion c,Player owner,boolean original) {
        if(!original || c.wolf.getTarget()!=null || c.sitHome!=null || c.restricted ||
                c.grudge.foes.isEmpty() || c.called() || c.rest.deepOwner || c.diving.active ||
                !c.canFight() || owner.getWorld()!=c.wolf.getWorld())return original;
        Location here=owner.getLocation();
        for(UUID id:c.grudge.foes) {
            if(!(owner.getWorld().getEntity(id) instanceof Player p) || !escort(c,owner,p) ||
                    !p.isValid() || p.isDead() || !p.isOnline() || !owner.canSee(p) ||
                    owner.isAlliedTo(p) || !CombatRules.pvpAllowed(p.getWorld()) ||
                    p.isMarkedInvulnerable() || p.getGameMode()==org.bukkit.GameMode.CREATIVE ||
                    p.getGameMode()==org.bukkit.GameMode.SPECTATOR)continue;
            View v=view(c,owner,p);
            if(v.ready<2 || !allow(c,owner,p))continue;
            int r=PursuitPolicy.limit(c,p);
            if(here.distanceSquared(p.getLocation())<=r*r && here.distanceSquared(c.wolf.getLocation())<=r*r) {
                c.returningToOwner=false;
                return false;
            }
        }
        return original;
    }

    // A lookout should not have to take a hit to warn the next post.
    // The receiver has already identified its own enemy. No transfer of hostility,
    // target history or range through a chain of guards.
    static boolean sentryAlert(Companion c, Player foe, Location here) {
        Location home = c.sitHome;
        if (home == null || home.getWorld() != here.getWorld() || here.distanceSquared(home) > 64
                || !c.grudge.foes.contains(foe.getUniqueId()) || !c.wolf.hasLineOfSight(foe)) return false;
        double radius = Companion.SENTRY_DETECT_RADIUS;
        Location at = foe.getLocation();
        for (Companion mate : c.app.pets.values()) {
            if (mate == c || mate.sitHome == null || !c.ownerId.equals(mate.ownerId)
                    || mate.sitHome.getWorld() != home.getWorld() || mate.sitHome.distanceSquared(home) > 64
                    || mate.wolf.getTarget() != foe || !mate.grudge.foes.contains(foe.getUniqueId())
                    || !PursuitPolicy.chasing(mate, foe) || !mate.canFight()) continue;
            Location seen = mate.wolf.getLocation();
            if (seen.distanceSquared(here) <= 64 && seen.distanceSquared(at) <= radius * radius
                    && mate.wolf.hasLineOfSight(foe)) return true;
        }
        return false;
    }

    // Neighbouring posts form a guard group, independent of travelling escorts.
    // Use the intersection of their legal ranges, never a larger radius.
    static boolean posts(Companion c,Player p,Location home) {
        if(c.sitHome==null)return true;
        // All guards of this owner use the same shot and proximity bonus.
        // Compute it once instead of rescanning the pack for every neighbour.
        int r=PursuitPolicy.limit(c,p);
        if(r<=0)return false;
        Location enemy=p.getLocation();
        for(Companion m:c.app.pets.values()) {
            Location post=m.sitHome;
            if(m==c || post==null || post.getWorld()!=home.getWorld() || post.distanceSquared(home)>64 ||
                    !m.ownerId.equals(c.ownerId) || m.wolf.getWorld()!=home.getWorld() ||
                    !m.grudge.foes.contains(p.getUniqueId()) || !m.canFight() || m.wolf.isAlliedTo(p))continue;
            PvpManeuvers state=PvpManeuvers.state(m);
            if(state.returning && post.equals(state.home) || post.distanceSquared(enemy)>r*r ||
                    post.distanceSquared(m.wolf.getLocation())>r*r)return false;
        }
        return true;
    }
}
