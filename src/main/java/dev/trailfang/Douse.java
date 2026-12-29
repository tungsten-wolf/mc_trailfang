package dev.trailfang;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;

/**
 * A left click by the owner, or a friend the owner trusts, beats out the fire on a burning wolf. The click does
 * nothing else: no damage and no push, also while sneaking.
 */
final class Douse implements Listener {
    private final TrailFang app;
    private final Yield swings;
    /** The wolf the last click helped. A weapon that hits in several steps must not push it afterwards. */
    private int doused = -1;
    private long at = -1L;

    Douse(TrailFang app, Yield swings) {
        this.app = app;
        this.swings = swings;
    }

    boolean helped(Entity e) {
        return e.getEntityId() == this.doused && this.at == this.app.time;
    }

    private boolean help(Player p, Entity e) {
        if (!(e instanceof Wolf w) || !w.isTamed() || p.getGameMode() == GameMode.SPECTATOR) return false;
        if (this.helped(w)) return true;
        if (w.getFireTicks() <= 0 || w.isDead() || w.getOwnerUniqueId() == null) return false;
        if (!p.getUniqueId().equals(w.getOwnerUniqueId()) && !TrustList.trusted(this.app, w.getOwnerUniqueId(), p.getUniqueId())) return false;
        w.setFireTicks(0);
        this.doused = w.getEntityId();
        this.at = this.app.time;
        Location body = w.getLocation().add(0, w.getHeight() * .6, 0);
        w.getWorld().playSound(body, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, SoundCategory.NEUTRAL, .5F, 1.6F);
        w.getWorld().spawnParticle(Particle.SMOKE, body, 8, .25, .2, .25, .01);
        return true;
    }

    /** Before {@link Yield}, which passes a swing on to an enemy behind the wolf. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void swing(PrePlayerAttackEntityEvent event) {
        if (event.willAttack() && this.help(event.getPlayer(), event.getAttacked())
            && !this.swings.passes(event.getPlayer(), event.getAttacked())) event.setCancelled(true);
    }

    /** A spear hits without the event above. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void hit(EntityDamageByEntityEvent event) {
        if (event.getCause() == DamageCause.ENTITY_ATTACK && event.getDamager() instanceof Player p && this.help(p, event.getEntity()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void pushed(EntityKnockbackEvent event) {
        if (event instanceof com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent by && by.getHitBy() instanceof Player
            && this.helped(event.getEntity())) event.setCancelled(true);
    }
}
