package dev.trailfang;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Read the owner's actions during an existing fight. Never grants hostility
 * or overwrites recalls, sit/guard orders or the player's movement. */
final class Campaign {
    enum Move { NEUTRAL, ADVANCE, SCREEN, LEAVE }
    private static final Map<Player,Campaign> active=new WeakHashMap<>();
    /** Whoever hit the owner from farther away than this is an archer, or is already running.
     * Waiting beside the owner stops neither of them, so the pack goes after them. */
    static final double CLOSE=10;
    static final int ORDER = 12;
    private Location last;
    private UUID focus;
    private boolean healing;
    private long sample=-9999,until,order=-9999;
    private int leaving;
    private final Approach approach = new Approach();

    /** Distinguish crossing the approach from deliberately closing on the same opponent.
     * A confirmed attack always takes precedence in update(), even on the first stride. */
    static final class Approach {
        private boolean previous;
        boolean press(boolean continuous, boolean visible, boolean busy, boolean hurt,
                      double dot, double moved, double closer) {
            boolean step = continuous && visible && !busy && !hurt && dot >= .72 &&
                    closer > .32 && closer >= .66 * moved;
            boolean sure = step && previous;
            previous = step;
            return sure;
        }
    }
    private Move move=Move.NEUTRAL;
    /** Where every enemy near the owner was at the last sample, and when it last came after the owner. */
    private final Map<UUID,Location> steps=new HashMap<>();
    private final Map<UUID,Long> chases=new HashMap<>();
    /** An enemy this far behind a fleeing owner is still a chaser. */
    static final double CHASE=20;

    static void clear(Player p) {active.remove(p);}

    static Move move(Player owner,long t) {
        Campaign plan=active.get(owner);
        return plan!=null && plan.last!=null && plan.last.getWorld()==owner.getWorld() &&
                t<plan.until && t>=plan.sample ? plan.move : Move.NEUTRAL;
    }

    /** A real attack outranks an inferred crossing or counter-step. */
    static boolean ordered(Player owner, long now) {
        Campaign a = active.get(owner);
        return a != null && a.last != null && a.last.getWorld() == owner.getWorld()
                && now >= a.order && now - a.order < ORDER;
    }

    static void confirm(Player owner,Player enemy,boolean shot,long t) {
        Campaign a=active.get(owner);
        if(a==null || shot && (facing(owner.getLocation(),enemy.getLocation())<.69 ||
                !owner.hasLineOfSight(enemy))) return;
        Cohesion.changed(enemy);
        a.leaving=0;
        a.order=t;
        a.move=Move.ADVANCE;
        a.until=t+ORDER;
        a.focus=enemy.getUniqueId();
    }

    static double facing(Location from, Location target) {
        Vector dir=from.getDirection().setY(0);
        Vector delta=target.toVector().subtract(from.toVector()).setY(0);
        double lens=dir.length()*delta.length();
        return lens<.01 ? 0 : dir.dot(delta)/lens;
    }

    private static boolean eligible(Player owner,Player other) {
        return other!=owner && other.getWorld()==owner.getWorld() && other.isOnline() &&
                !other.isDead() && owner.canSee(other) && !owner.isAlliedTo(other);
    }

    static void update(Player owner,List<Companion> pack) {
        if(pack.isEmpty()) return;
        long t=pack.getFirst().app.time;
        Campaign a=active.get(owner);
        if(a!=null && a.sample<=t && t-a.sample<4 && a.last.getWorld()==owner.getWorld()) return;
        Location here=owner.getLocation();
        Player enemy=null;
        double closest=Double.MAX_VALUE;
        boolean known=false;
        long latest=-9999;
        for(Companion c:pack) {
            if(c.sitHome!=null || c.wolf.getWorld()!=here.getWorld()) continue;
            if(a!=null && a.focus!=null && c.grudge.foes.contains(a.focus)) known=true;
            if(!(c.wolf.getTarget() instanceof Player p) || !c.grudge.foes.contains(p.getUniqueId())
                    || !eligible(owner,p)) continue;
            double d=here.distanceSquared(p.getLocation());
            if(d<closest) {enemy=p;closest=d;}
        }
        if (enemy==null && a!=null && known && owner.getWorld().getEntity(a.focus) instanceof Player p
                && eligible(owner,p) && here.distanceSquared(p.getLocation())<110*110) enemy=p;
        if(enemy==null) {clear(owner);return;}
        if(a==null || t<a.sample || t-a.sample>16 || a.last.getWorld()!=here.getWorld() ||
                here.distanceSquared(a.last)>81) {
            a=new Campaign();
            a.last=here;
            active.put(owner,a);
        }
        a.follow(owner,here,pack,t);
        UUID id=enemy.getUniqueId();
        for(Companion c:pack) {
            Pack.State s=Pack.data.get(c);
            Pack.History h=s==null?null:s.enemies.get(id);
            if(h!=null)latest=Math.max(latest,h.ownerHit);
        }
        boolean same = id.equals(a.focus);
        if (!same) a.leaving = 0;
        a.focus=id;
        Location target=enemy.getLocation();
        double gap=here.distance(target), dot=facing(here,target);
        double moved=Math.sqrt(OwnerIntent.horizontalSquared(a.last,here));
        double approach=Math.sqrt(OwnerIntent.horizontalSquared(a.last,target))-
                Math.sqrt(OwnerIntent.horizontalSquared(here,target));
        boolean looking=dot>.58 && owner.hasLineOfSight(enemy);
        boolean read = pack.getFirst().app.cfg.wardIntent && gap <= CLOSE;
        boolean consuming = owner.hasActiveItem() && (owner.getActiveItem().getType()==org.bukkit.Material.POTION ||
                owner.getActiveItem().getType().isEdible());
        boolean eating = consuming && (read || owner.getHealth() <= 12);
        boolean guarding = owner.isBlocking() || eating;
        boolean drawing = read && looking && owner.hasActiveItem() &&
                PvpTactics.isRangedWeapon(owner.getActiveItem().getType());
        boolean working=WorkSpace.working(owner,t) && gap>6 && t-latest>24 && t-a.order>24;
        long dt = t - a.sample;
        boolean continuous = read && same && dt > 0 && dt <= 10 && moved <= .34 * dt &&
                Math.abs(here.getY()-a.last.getY()) < .6 && !owner.isInsideVehicle() &&
                !owner.isFlying() && !owner.isGliding();
        boolean bruised = t-latest <= 4;
        boolean steady = a.approach.press(continuous, looking, guarding || drawing || working, bruised,
                dot, moved, approach);
        // A player turning back on a recent attacker needs support promptly, but the
        // first steps of knockback must never count as a deliberate counterattack.
        boolean counter = continuous && looking && !guarding && !drawing && !working && !bruised &&
                approach > .32 && t-latest <= 24;
        boolean advance = read ? steady || counter : looking && approach > .32 && !guarding;
        // Shield, food and an aimed draw keep the screen even while the owner steps towards an enemy.
        // A sideways pass near an opponent is not by itself an invitation to charge.
        boolean crossing = continuous && looking && moved >= .32 && Math.abs(approach) < moved * .66;
        boolean away = moved >= .46 && approach < -.34 && dot < -.20 && !owner.isBlocking() &&
                (!read || continuous && !bruised && !eating);
        a.leaving=away?Math.min(6,a.leaving+1):0;
        if (t-a.order<=6 || advance) {
            a.move=Move.ADVANCE;
            a.until=t+12;
        } else if(working || a.leaving>=(owner.isSprinting()?2:4)) {
            a.move=Move.LEAVE;
            a.until=t+(working?32:44);
        } else if(guarding || drawing || crossing || looking && (approach<-.2 || t-latest<=24 && gap<=CLOSE)) {
            a.move=Move.SCREEN;
            a.until=t+12;
        } else if(a.move==Move.LEAVE && t<a.until && looking && owner.hasActiveItem() && PvpTactics.holdingRanged(owner)) {
            a.move=Move.ADVANCE;
            a.until=t+8;
        } else if ((a.move==Move.SCREEN && gap>CLOSE) ||
                (read && a.move==Move.ADVANCE && (!looking || approach < 0))) {
            a.move=Move.NEUTRAL;
        }
        // Eating at full health deserves a screen, without tying the pack to the shorter healing radius.
        a.healing = consuming && owner.getHealth() <= 12;
        a.last=here;
        a.sample=t;
    }

    /** Whether an enemy covered ground toward the place where the owner is now. An enemy that stays
     * where it is, or fights a wolf far behind, does not count, however fast the owner runs. */
    static boolean closing(Location before,Location now,Location owner,long ticks) {
        return ticks>0 && Math.sqrt(OwnerIntent.horizontalSquared(before,owner))-
                Math.sqrt(OwnerIntent.horizontalSquared(now,owner))>=.10*ticks;
    }

    private void follow(Player owner,Location here,List<Companion> pack,long t) {
        long ticks=t-sample;
        Set<UUID> foes=new HashSet<>();
        for(Companion c:pack) if(c.sitHome==null) foes.addAll(c.grudge.foes);
        steps.keySet().retainAll(foes);
        chases.keySet().retainAll(foes);
        for(UUID id:foes) {
            if(!(owner.getWorld().getEntity(id) instanceof Player p) || !eligible(owner,p) ||
                    here.distanceSquared(p.getLocation())>4*CHASE*CHASE) {steps.remove(id);continue;}
            Location at=p.getLocation(), before=steps.put(id,at);
            if(before!=null && before.getWorld()==at.getWorld() && ticks<=16 && closing(before,at,here,ticks))
                chases.put(id,t);
        }
    }

    /** The owner runs and this enemy runs after them. Dropping it now would leave the owner alone with it. */
    static boolean chasing(Player owner,Player foe,long t) {
        Campaign a=active.get(owner);
        Long since=a==null?null:a.chases.get(foe.getUniqueId());
        return since!=null && t>=since && t-since<=24;
    }

    static boolean permit(boolean legal,Companion c,Player owner,LivingEntity enemy) {
        if(!legal || !(enemy instanceof Player p))return legal;
        if(c.sitHome!=null)return Cohesion.posts(c,p,c.sitHome);
        return owner==null || Cohesion.allow(c,owner,p);
    }

    /** {@code struck}: this enemy has just hit one of the wolves that left with the owner. */
    static boolean pursue(Player owner,Player foe,long t,double gap,boolean danger,boolean struck) {
        Move intent=move(owner,t);
        if(intent==Move.LEAVE)return gap<=12.25 || danger && gap<=30.25 || struck && gap<=144 ||
                gap<=CHASE*CHASE && chasing(owner,foe,t);
        if(intent!=Move.SCREEN)return true;
        Campaign a=active.get(owner);
        // Keep the group close when the owner is healing. A close attacker
        // or a renewed order draws all available defenders back together.
        return gap<=(a.healing?30.25:CLOSE*CLOSE) || danger && gap<=CLOSE*CLOSE ||
                t-a.order<16 && foe.getUniqueId().equals(a.focus);
    }

    static int bonus(Companion c,Player target,long t) {
        if(c.sitHome!=null) return 0;
        Player owner=c.owner();
        if(owner==null || owner.getWorld()!=target.getWorld()) return 0;
        Move intent=move(owner,t);
        if(intent==Move.SCREEN && owner.getLocation().distanceSquared(target.getLocation())<=25) return 28;
        return intent==Move.ADVANCE && target.getUniqueId().equals(active.get(owner).focus)?14:0;
    }
}
