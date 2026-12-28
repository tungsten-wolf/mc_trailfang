package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Keep the real direction and the client's neutral-creature volume. Only the owner's copy carries farther. */
final class OwnerCall {
    static final double RANGE = 64, NEAR = 3.5;
    private OwnerCall() {}

    private static boolean hears(Player owner, Wolf wolf, Location at) {
        return owner != null && owner.getWorld() == at.getWorld() && owner.canSee(wolf)
            && owner.getLocation().distanceSquared(at) <= RANGE * RANGE;
    }

    private static void play(Player owner, Location source, Sound sound, float pitch) {
        Location ear = owner.getEyeLocation();
        var delta = source.toVector().subtract(ear.toVector());
        Location at = delta.lengthSquared() <= NEAR * NEAR ? source : ear.add(delta.normalize().multiply(NEAR));
        owner.playSound(at, sound, SoundCategory.NEUTRAL, 1, pitch);
    }

    /** Vanilla can report only a crack even when the last point of durability was consumed. */
    static void vanillaBreak(Companion c, Location at) {
        Player owner = c.owner();
        if (hears(owner, c.wolf, at))
            play(owner, at, Sound.ITEM_WOLF_ARMOR_BREAK, 1);
    }

    /** A plugin sound has no native copy. Avoid sending both a local and a distant one to the same player. */
    static void local(Companion c, Location at, Sound sound, float volume, float pitch) {
        Player owner = c == null ? null : c.owner();
        if (owner == null || owner.getLocation().distanceSquared(at) > 16 * 16) {
            at.getWorld().playSound(at, sound, SoundCategory.NEUTRAL, volume, pitch);
        } else {
            for (Player other : at.getWorld().getNearbyPlayers(at, 16))
                if (other != owner && other.getLocation().distanceSquared(at) <= 16 * 16)
                    other.playSound(at, sound, SoundCategory.NEUTRAL, volume, pitch);
        }
        if (c == null || !hears(owner, c.wolf, at)) return;
        if (sound != Sound.ITEM_WOLF_ARMOR_BREAK && !takeTurn(c, owner)) return;
        play(owner, at, sound, pitch);
    }

    /** A distant plea does not broadcast the pack's location to the rest of the server. */
    static boolean plea(Companion c, Player owner, long now) {
        Wolf w = c.wolf;
        Location at = w.getLocation();
        if (now < c.nextWhine || w.isSilent() || c.ownerSneaking() || !hears(owner, w, at)
                || !takeTurn(c, owner)) return false;
        play(owner, at, Voices.whine(w), w.getSoundPitch());
        c.nextWhine = now + 100;
        return true;
    }

    private static boolean takeTurn(Companion c, Player owner) {
        CombatContext pack = c.app.combat.context(owner);
        if (c.app.time < pack.nextPlea) return false;
        pack.nextPlea = c.app.time + 25;
        return true;
    }
}
