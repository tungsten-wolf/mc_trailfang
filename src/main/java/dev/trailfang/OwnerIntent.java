package dev.trailfang;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Additional evidence for the existing mob retreat logic. Never starts a fight. */
final class OwnerIntent {
    private OwnerIntent() {}

    static boolean recent(long tick, long order) {
        return order <= tick && tick - order < 60;
    }

    // Use horizontal displacement. Falling or climbing alone isn't a decision to leave.
    static double horizontalSquared(Location before, Location here) {
        double dx = here.getX() - before.getX(), dz = here.getZ() - before.getZ();
        return dx * dx + dz * dz;
    }

    static boolean stillEngaging(Location before, Location here, Location target, boolean ranged) {
        double dx = target.getX() - here.getX(), dz = target.getZ() - here.getZ();
        double distance = Math.hypot(dx, dz);
        if (distance < .01 || here.distanceSquared(target) > 32 * 32) return false;
        Vector look = here.getDirection();
        double length = Math.hypot(look.getX(), look.getZ());
        if (length < .01) return false;
        double facing = (look.getX() * dx + look.getZ() * dz) / (length * distance);
        double closing = Math.hypot(target.getX() - before.getX(), target.getZ() - before.getZ()) - distance;
        return facing >= .80 && (closing > .25 || ranged);
    }

    // Only veto a positive result from TargetAssignment.backingAway. A stray target behind the
    // pack must not override a visible mob the owner just hit and is still pursuing.
    static boolean retreat(boolean original, Player owner, CombatContext ctx, Location here,
                           List<Companion> pack) {
        if (!original || ctx.last == null || ctx.last.getWorld() != here.getWorld()
                || horizontalSquared(ctx.last, here) < .36) return false;
        if (pack.isEmpty() || ctx.mark == null) return true;
        long tick = pack.getFirst().app.time;
        if (!recent(tick, ctx.lastOrder) || tick >= ctx.markUntil) return true;
        if (!(owner.getWorld().getEntity(ctx.mark) instanceof LivingEntity enemy)
                || enemy instanceof Player || !enemy.isValid() || enemy.isDead()
                || enemy.getWorld() != here.getWorld()) return true;
        return !stillEngaging(ctx.last, here, enemy.getLocation(), ctx.ranged)
                || !owner.hasLineOfSight(enemy);
    }

    static boolean canLeave(Companion c) {
        return c.sitHome == null && c.free();
    }

    // The old code put both the owner's sprint and unrelated recalls into recallUntil.
    // Keep the underlying deadline, even when a sprint is refreshed every five ticks.
    static final class Flight {
        final long start;
        long until, prior;

        Flight(long now, long prior) {
            this.start = now;
            this.prior = prior;
        }

        boolean interrupted(long now, long order, long running) {
            return now < until && running == until && start <= order && order <= now && now - order <= 3;
        }
    }

    private static final Map<Companion, Flight> flights = new WeakHashMap<>();

    // Called by Companion.withdraw for all other causes, including a horn or burst.
    static void independent(Companion c, long until) {
        Vitals.independent(c,until);
        Flight f = flights.get(c);
        if (f == null) return;
        if (f.until <= c.app.time || c.recallUntil < f.until) flights.remove(c);
        else f.prior = Math.max(f.prior, until);
    }

    static void flee(Companion c, long until) {
        long now = c.app.time;
        Flight f = flights.remove(c);
        if (f == null || f.until <= now || c.recallUntil != Math.max(f.until, f.prior))
            f = new Flight(now, c.recallUntil);
        c.withdraw(until);
        f.until = until;
        flights.put(c, f);
    }

    // A confirmed PvP threat can end only the sprint that created these timers.
    static void resumeSprint(Companion c) {
        Flight f = flights.get(c);
        if (f == null || c.app.time >= f.until || c.runUntil != f.until || c.sitHome != null) return;
        flights.remove(c);
        c.runUntil = 0;
        if (c.recallUntil == f.until) c.recallUntil = f.prior;
    }

    // An arrow released before the owner turned away may land after the retreat began.
    private static boolean stillAiming(CombatContext ctx, Player owner) {
        if (!(owner.getWorld().getEntity(ctx.mark) instanceof LivingEntity target)
                || !target.isValid() || target.isDead() || target.getWorld() != owner.getWorld()) return false;
        Location here = owner.getLocation();
        return stillEngaging(here, here, target.getLocation(), true) && owner.hasLineOfSight(target);
    }

    private static long nextSweep;

    static void reengage(CombatContext ctx, Player owner, List<Companion> pack) {
        Campaign.update(owner,pack);
        if (flights.isEmpty() || pack.isEmpty()) return;
        long now = pack.getFirst().app.time;
        if (now >= nextSweep) {
            flights.values().removeIf(f -> f.until <= now);
            nextSweep = now + 100;
        }
        if (ctx.mark == null || ctx.runUntil != 0 || now >= ctx.markUntil || now - ctx.lastOrder > 3) return;
        boolean confirmed = !ctx.ranged;
        for (Companion c : pack) {
            if (c.sitHome != null || c.runUntil <= now) continue;
            Flight f = flights.get(c);
            if (f == null || !f.interrupted(now, ctx.lastOrder, c.runUntil)) continue;
            if (!confirmed && !stillAiming(ctx, owner)) return;
            confirmed = true;
            flights.remove(c);
            c.runUntil = 0;
            if (c.recallUntil == f.until) c.recallUntil = f.prior;
            // Normal canFight/eligible checks still own health, danger, pressure and target selection.
        }
    }
}
