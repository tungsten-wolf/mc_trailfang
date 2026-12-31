package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

/**
 * Everything a wolf tells a player without words. Vanilla already teaches these particles:
 * hearts for affection, smoke for a refusal, an angry cloud for a warning.
 */
final class Cue {
    private Cue() {
    }

    private static Location head(Wolf wolf) {
        return wolf.getLocation().add(0.0, wolf.getHeight() * 0.9, 0.0);
    }

    static void hearts(Wolf wolf, int count) {
        wolf.getWorld().spawnParticle(Particle.HEART, head(wolf), count, 0.35, 0.3, 0.35, 0.0);
    }

    static void pleased(Wolf wolf) {
        wolf.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, head(wolf), 2, 0.2, 0.15, 0.2, 0.0);
    }

    static void refuse(Wolf wolf) {
        wolf.getWorld().spawnParticle(Particle.SMOKE, head(wolf), 7, 0.25, 0.2, 0.25, 0.01);
    }

    static void warn(Wolf wolf) {
        wolf.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, head(wolf).add(0.0, 0.35, 0.0), 1, 0.0, 0.0, 0.0, 0.0);
    }

    static void answer(Wolf wolf) {
        wolf.getWorld().spawnParticle(Particle.NOTE, head(wolf).add(0.0, 0.35, 0.0), 1, 0.0, 0.0, 0.0, 0.0);
    }

    /** Chips of the material that would mend this wolf's armor. Only the owner sees them. Never food: that looks like eating. */
    static void chips(Player owner, Wolf wolf, ItemStack item) {
        owner.spawnParticle(Particle.ITEM, head(wolf), 5, 0.12, 0.08, 0.12, 0.03, item.asQuantity(1));
    }
}
