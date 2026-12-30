package dev.trailfang;

import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;

/** Estimate a fight using only the wolves that will actually reach it. */
final class GuardStrength {
    private GuardStrength() {}

    // Bites needed divided by the blows this particular team can survive.
    // A small edge on paper isn't enough to leave the post for a long trip.
    static boolean decisive(double cost, boolean away) {
        return Double.isFinite(cost) && cost > 0 && cost <= (away ? .55 : .4);
    }

    static boolean avoid(double cost, boolean alreadyCautious) {
        return cost >= (alreadyCautious ? .8 : 1.05);
    }

    // A trip at one fifth of the team's ability to absorb blows is worth
    // the configured distance. Spare defenders and a wider margin buy time.
    static double radius(int base, double cost, double health, double cover) {
        if (base <= 0 || !Double.isFinite(cost) || cost < 0 || !Double.isFinite(health)
                || !Double.isFinite(cover)) return 0;
        double condition = .5 * (1 - Math.clamp(health, 0, 1));
        return base * Math.max(0, 1.20 - cost - condition + .20 * Math.clamp(cover, 0, 1));
    }

    // Do not call the pack back for a single step past the launch line.
    // Finishing a fight nearby is cheaper than starting a new crossing.
    static double continuation(double radius, double gap) {
        if (!Double.isFinite(radius) || radius <= 0 || !Double.isFinite(gap)) return 0;
        return radius * (1.05 + .07 * Math.clamp(1 - gap / 96, 0, 1));
    }

    static double returns(Location spawn, Location at, Location post, boolean repeated) {
        if (repeated) return 3;
        if (spawn == null || spawn.getWorld() != at.getWorld()) return 1;
        double battle = spawn.distanceSquared(at), seat = spawn.distanceSquared(post);
        if (seat <= 32 * 32 || battle <= 24 * 24) return 2;
        if (seat <= 64 * 64 || battle <= Comeback.NEAR * Comeback.NEAR) return 1.5;
        return 1;
    }

    static double risk(Player p, Companion guard, Location post) {
        Location spawn = p.getRespawnLocation(false);
        if (spawn == null && p.getWorld() == Bukkit.getWorlds().getFirst()) spawn = p.getWorld().getSpawnLocation();
        return returns(spawn, p.getLocation(), post,
            Comeback.repeated(p.getUniqueId(), guard.ownerId, guard.app.time));
    }

    static double equipment(Player p) {
        var inventory = p.getInventory();
        var main = inventory.getItemInMainHand().getType();
        var off = inventory.getItemInOffHand().getType();
        double factor = main == Material.TOTEM_OF_UNDYING || off == Material.TOTEM_OF_UNDYING ? 1.75 : 1;
        if (main == Material.SHIELD || off == Material.SHIELD) factor *= 1.35;
        if (PvpTactics.holdingRanged(p) || main.name().endsWith("_SPEAR") || main == Material.MACE)
            factor *= 1.5;
        return factor;
    }

    record Opponent(Might.Foe foe, Might.Blow weapon, double factor) {
        double cost(List<Companion> wolves) {
            return factor * Might.odds(wolves.stream().map(Might::body).toList(), foe, weapon, null);
        }
    }

    // One visible dog is not necessarily an opponent. Only count escorts that
    // actually fought the same sentries recently, on the same server.
    static double opposition(Companion c, Player p) {
        var byOwner = Pack.roles.get(p);
        var role = byOwner == null ? null : byOwner.get(c.ownerId);
        return role == null ? 1 : 1 + .22 * Math.min(6, role.siege.toll.escorts(c.app.time));
    }

    static Opponent assess(Companion c, Player p, Location post, double strongest) {
        // During a long approach the opponent has time to heal or swap tools.
        double hp = Math.max(p.getHealth(), Might.stat(p, Attribute.MAX_HEALTH)) + p.getAbsorptionAmount();
        double raw = Math.max(2.5, Math.max(Might.held(p).raw(), strongest));
        if (PursuitPolicy.ranged(p, c)) raw = Math.max(raw, 8);
        return new Opponent(
                Might.Foe.of(p, hp), new Might.Blow(raw, false), equipment(p) * risk(p, c, post) * opposition(c, p));
    }
}
