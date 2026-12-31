package dev.trailfang;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Boat;
import org.bukkit.entity.ChestBoat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/** The owner's own wolf is in the way of a click. {@link WorkSpace} already moves a calm standing
 * wolf; this handles seated and fighting ones, swings and clicks that land on a wolf, and full
 * vehicles. Only the wolf's own movement tells the owner what happened. */
final class Yield implements Listener {
    /** A click on a wolf this soon after placing or mining a block was meant for a block. */
    static final long BUILDING_TICKS = 60L;
    private static final double[] SIDESTEPS = {0.9, 1.15, 1.35};
    private final TrailFang app;
    private final Map<Player, Long> built = new WeakHashMap<>();
    private final Map<Companion, Long> nudged = new WeakHashMap<>();

    Yield(TrailFang app) {
        this.app = app;
    }

    private Companion own(Player p, Entity e) {
        if (!(e instanceof Wolf w) || !w.isTamed() || !p.getUniqueId().equals(w.getOwnerUniqueId())) return null;
        return this.app.pet(w);
    }

    // ---- blocks -------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(BlockPlaceEvent event) {
        if (event.canBuild()) this.building(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mining(BlockDamageEvent event) {
        this.building(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mined(BlockBreakEvent event) {
        this.building(event.getPlayer());
    }

    void building(Player p) {
        if (!this.app.pets.isEmpty()) this.built.put(p, this.app.time);
    }

    boolean wasBuilding(Player p) {
        Long last = this.built.get(p);
        return last != null && this.app.time - last < BUILDING_TICKS;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void obstructed(BlockCanBuildEvent event) {
        Player p = event.getPlayer();
        if (event.isBuildable() || p == null || this.app.pets.isEmpty()) return;
        this.building(p);
        Block b = event.getBlock();
        BoundingBox cell = BoundingBox.of(b);
        for (Companion c : this.app.pets.values()) {
            Wolf w = c.wolf;
            if (!c.ownerId.equals(p.getUniqueId()) || w.getWorld() != b.getWorld() || !w.getBoundingBox().overlaps(cell)) continue;
            if (w.isSitting()) {
                this.moveSeat(c, cell::overlaps);
            } else if (!Decision.optional(c, this.app.time) || Terrain.inTunnel(p.getLocation())) {
                this.sidestep(c, p, cell::overlaps);
            }
        }
    }

    // ---- movement -----------------------------------------------------------------------------

    private boolean moveSeat(Companion c, Predicate<BoundingBox> blocked) {
        return Pack.state(c).seat.makeRoom(c, blocked, this.app.time);
    }

    /** One quick step on the ground. The target and the current goal stay as they are. */
    private boolean sidestep(Companion c, Player owner, Predicate<BoundingBox> blocked) {
        Wolf w = c.wolf;
        long now = this.app.time;
        if (now - this.nudged.getOrDefault(c, -99L) < 8L) return true;
        if (!c.free() || !w.isOnGround() || w.isInWater() || c.motion.airborne() || c.escape != null || c.diving.active) return false;
        Location at = w.getLocation();
        Location foe = w.getTarget() == null ? null : w.getTarget().getLocation();
        Vector look = owner.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) look.normalize();
        Vector best = null;
        double cost = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            Vector way = new Vector(Math.cos(i * Math.PI / 4), 0.0, Math.sin(i * Math.PI / 4));
            for (double length : SIDESTEPS) {
                Vector step = way.clone().multiply(length);
                Location to = at.clone().add(step);
                if (blocked.test(w.getBoundingBox().shift(step))) continue;
                // Sideways clears the owner's line of work better than stepping along it.
                double score = length + 0.5 * Math.abs(way.dot(look)) + (to.distanceSquared(owner.getLocation()) < 0.8 ? 1.0 : 0.0)
                    + (foe != null && foe.getWorld() == to.getWorld() ? 0.2 * to.distance(foe) : 0.0);
                if (score < cost && this.open(c, at, to)) {
                    cost = score;
                    best = step;
                }
                break;
            }
        }
        if (best == null) return false;
        this.nudged.put(c, now);
        // Ground friction multiplies the speed every tick, so this sum covers exactly the step.
        double friction = at.clone().subtract(0.0, 0.1, 0.0).getBlock().getType().getSlipperiness() * 0.91;
        w.setVelocity(best.multiply(1.0 - friction).setY(w.getVelocity().getY()));
        return true;
    }

    private boolean open(Companion c, Location at, Location to) {
        return Landing.platform(to) && Footing.clear(at, to) && !c.hazardAt(to) && !Landing.touchesSculk(to)
            && c.motion.safeCombatPath(at, to) && !c.wolf.collidesAt(to)
            && to.getWorld().getNearbyLivingEntities(to, 0.3, 0.6, e -> e != c.wolf && !(e instanceof Player)).isEmpty();
    }

    /** Bodies between the owner's eyes and what they are looking at. */
    private static Predicate<BoundingBox> inView(Player p) {
        Location eye = p.getEyeLocation();
        Vector from = eye.toVector();
        Vector look = eye.getDirection();
        return body -> body.expand(0.1, 0.1, 0.1).rayTrace(from, look, 5.0) != null;
    }

    private boolean makeWay(Companion c, Player p) {
        return c.wolf.isSitting() ? this.moveSeat(c, inView(p)) : this.sidestep(c, p, inView(p));
    }

    // ---- clicks on a wolf ---------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void clicked(PlayerInteractEntityEvent event) {
        Player p = event.getPlayer();
        Companion c = this.own(p, event.getRightClicked());
        if (c == null || p.isSneaking() || !this.wasBuilding(p) || !this.holdsWork(p, c.wolf)) return;
        event.setCancelled(true);
        this.makeWay(c, p);
    }

    /** An empty hand, food and wolf items keep their usual meaning. */
    private boolean holdsWork(Player p, Wolf w) {
        ItemStack held = p.getInventory().getItemInMainHand();
        return !InteractionGuard.isAir(held)
            && !InteractionGuard.isWolfMeat(held, this.app.cfg)
            && !InteractionGuard.isRightClickUsableItem(held)
            && !this.app.interactionGuard.isWolfUtilityItem(w, held);
    }

    /** A seated wolf is always pushed: hitting it is how the owner moves its place. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void swing(PrePlayerAttackEntityEvent event) {
        Player p = event.getPlayer();
        Companion c = this.own(p, event.getAttacked());
        if (c == null || !event.willAttack() || !this.app.cfg.ownerProtection || p.isSneaking()) return;
        LivingEntity foe = this.behind(p);
        if (foe != null) {
            event.setCancelled(true);
            p.attack(foe);
        } else if (!c.wolf.isSitting() && (this.atWork(p, c.wolf) || c.inCombat() || c.wolf.getTarget() != null) && this.makeWay(c, p)) {
            event.setCancelled(true);
        }
    }

    /** Whether {@link #swing} hands this swing to an enemy behind the wolf. */
    boolean passes(Player p, Entity wolf) {
        return this.own(p, wolf) != null && this.app.cfg.ownerProtection && !p.isSneaking() && this.behind(p) != null;
    }

    /** Just built or mined something and still holds a block or a tool. Any other swing at a calm wolf is meant to push it. */
    private boolean atWork(Player p, Wolf w) {
        return this.wasBuilding(p) && this.holdsWork(p, w)
            && !p.getInventory().getItemInMainHand().getType().getKey().getKey().endsWith("_sword");
    }

    /** The first thing the swing would have reached without the owner's wolves, if it is an enemy. */
    private LivingEntity behind(Player p) {
        AttributeInstance range = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        double reach = range == null ? 3.0 : Math.min(8.0, range.getValue());
        Location eye = p.getEyeLocation();
        if (!(reach > 0.0)) return null;
        RayTraceResult hit = p.getWorld().rayTrace(eye, eye.getDirection(), reach, FluidCollisionMode.NEVER, true, 0.0,
            e -> e instanceof LivingEntity && e != p && e != p.getVehicle() && this.own(p, e) == null
                && !(e instanceof Player other && other.getGameMode() == GameMode.SPECTATOR));
        return hit != null && hit.getHitEntity() instanceof LivingEntity e && this.enemy(p, e) ? e : null;
    }

    boolean enemy(Player owner, LivingEntity e) {
        UUID ownerId = owner.getUniqueId();
        if (e.isDead() || CombatRules.curing(e) || !owner.canSee(e)) return false;
        if (e instanceof Player other && (!CombatRules.pvpAllowed(e.getWorld()) || TrustList.trusted(this.app, ownerId, other.getUniqueId()))) return false;
        if (e instanceof Tameable pet && ownerId.equals(pet.getOwnerUniqueId())) return false;
        for (Companion c : this.app.pets.values()) {
            if (c.ownerId.equals(ownerId)
                && (c.wolf.getTarget() == e || e instanceof Player && c.grudge.foes.contains(e.getUniqueId()))) return true;
        }
        return e instanceof Mob mob
            && (mob.getTarget() == owner || this.own(owner, mob.getTarget()) != null || CombatRules.hostile(mob) && !CombatRules.protectedMob(mob));
    }

    // ---- full vehicles ------------------------------------------------------------------------

    static int seats(Entity vehicle) {
        return vehicle instanceof RideableMinecart || vehicle instanceof ChestBoat ? 1 : vehicle instanceof Boat ? 2 : 0;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void board(PlayerInteractEntityEvent event) {
        Player p = event.getPlayer();
        Entity vehicle = event.getRightClicked();
        int seats = seats(vehicle);
        if (seats == 0 || p.isSneaking() || p.isInsideVehicle() || vehicle.getPassengers().size() < seats) return;
        for (Entity rider : vehicle.getPassengers().reversed()) {
            if (this.own(p, rider) != null && rider.leaveVehicle()) return;
        }
    }
}
