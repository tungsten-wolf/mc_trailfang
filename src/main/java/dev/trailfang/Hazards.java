package dev.trailfang;

import io.papermc.paper.event.entity.EntityEquipmentChangedEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AbstractWindCharge;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.DragonFireball;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EnderDragonPart;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.Explosive;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.LargeFireball;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.Warden;
import org.bukkit.entity.WitherSkull;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.EnderDragon.Phase;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.potion.PotionEffectType.Category;
import org.bukkit.util.Vector;

final class Hazards implements Listener {
    private final TrailFang app;
    private final Map<Hazards.Cell, List<Hazards.Zone>> cache = new HashMap<>();
    private final Map<Hazards.Cell, List<Creeper>> bombs = new HashMap<>();
    private final Map<Hazards.Cell, List<Mob>> spears = new HashMap<>();
    private final Map<Hazards.Cell, List<AbstractArrow>> burningArrows = new HashMap<>();
    final CartWatch carts = new CartWatch();
    final Missiles missiles = new Missiles();
    private final Map<UUID, Hazards.Seen> dragons = new HashMap<>();
    private final Map<UUID, Set<Entity>> special = new HashMap<>();
    private final Map<UUID, Set<UUID>> creepers = new HashMap<>();
    private final Map<Hazards.Cell, LinkedHashMap<Hazards.Hot, Long>> heat = new HashMap<>();
    private final Map<UUID, Hazards.PlayerHazard> playerHazards = new HashMap<>();
    /** When each player last emptied a lava bucket. */
    private final Map<UUID, Long> pours = new HashMap<>();
    private final Map<UUID, Long> playerShots = new HashMap<>();
    private long tick;
    private static final int[] ANGLES = new int[]{0, 30, -30, 60, -60, 90, -90, 120, -120, 150, -150, 180};

    Hazards() {
        this.app = null;
    }

    Hazards(TrailFang app) {
        this.app = app;
    }

    private static Hazards.Cell cell(Location pos) {
        return new Hazards.Cell(pos.getWorld().getUID(), pos.getBlockX() >> 4, pos.getBlockY() >> 4, pos.getBlockZ() >> 4);
    }

    List<Creeper> creepers(Location pos) {
        return this.bombs.getOrDefault(cell(pos), List.of());
    }

    List<Mob> spears(Location pos) {
        return this.spears.getOrDefault(cell(pos), List.of());
    }

    // A mob can pick up or switch to a spear after spawning. Keep only actual
    // carriers in the shared index, not every enemy in a loaded dimension.
    @EventHandler(priority = EventPriority.MONITOR)
    public void equipment(EntityEquipmentChangedEvent event) {
        if (!(event.getEntity() instanceof Mob m) || !(m instanceof Enemy) || intrinsic(m)) return;
        var changes = event.getEquipmentChanges();
        if (!changes.containsKey(EquipmentSlot.HAND) && !changes.containsKey(EquipmentSlot.OFF_HAND)) return;
        if (SpearSpace.armed(m)) this.add(m);
        else this.remove(m);
    }

    void add(Entity e) {
        if (e instanceof org.bukkit.entity.Projectile shot) this.missiles.add(shot);
        if (e instanceof Creeper) {
            this.creepers.computeIfAbsent(e.getWorld().getUID(), k -> new HashSet<>()).add(e.getUniqueId());
        } else if (relevant(e) && !(e instanceof EnderDragonPart)) {
            this.special.computeIfAbsent(e.getWorld().getUID(), k -> new HashSet<>()).add(e);
        }
    }

    void remove(Entity e) {
        this.missiles.remove(e);
        if (e instanceof Enemy || intrinsic(e)) {
            UUID world = e.getWorld().getUID();
            if (e instanceof Creeper) {
                Set<UUID> group = this.creepers.get(world);
                if (group != null && group.remove(e.getUniqueId()) && group.isEmpty()) {
                    this.creepers.remove(world);
                }
            } else {
                Set<Entity> group = this.special.get(world);
                if (group != null && group.remove(e) && group.isEmpty()) {
                    this.special.remove(world);
                }
            }

            this.dragons.remove(e.getUniqueId());
        }
    }

    static double heatRadius(Material type) {
        return type == Material.LAVA ? 2.65 : (type != Material.FIRE && type != Material.SOUL_FIRE ? 0.0 : 1.05);
    }

    private void recordHeat(Block b, Material type) {
        if (heatRadius(type) != 0.0) {
            Hazards.Hot point = new Hazards.Hot(b.getX(), b.getY(), b.getZ(), type);
            UUID id = b.getWorld().getUID();

            for (int x = b.getX() - 4 >> 4; x <= b.getX() + 4 >> 4; x++) {
                for (int y = b.getY() - 4 >> 4; y <= b.getY() + 4 >> 4; y++) {
                    for (int z = b.getZ() - 4 >> 4; z <= b.getZ() + 4 >> 4; z++) {
                        Hazards.Cell key = new Hazards.Cell(id, x, y, z);
                        LinkedHashMap<Hazards.Hot, Long> recent = this.heat.computeIfAbsent(key, k -> new LinkedHashMap<>());
                        recent.put(point, this.tick + 80L);
                        if (recent.size() > 96) {
                            recent.pollFirstEntry();
                        }

                        this.cache.remove(key);
                        this.bombs.remove(key);
                        this.spears.remove(key);
                    }
                }
            }
        }
    }

    void recordPlayerHazard(Player p, Location loc, Material type) {
        if (p != null && loc != null && loc.getWorld() != null) {
            this.playerHazards.put(p.getUniqueId(), new Hazards.PlayerHazard(loc.clone(), type, this.tick + 200L));
        }
    }

    Location recentPlayerHazard(UUID playerId, long now) {
        Hazards.PlayerHazard h = this.playerHazards.get(playerId);
        return h != null && h.expires > now ? h.loc : null;
    }

    // A player may chase the guards away from their post and stand in the
    // same pool when they return. Keep just one place, always rechecked live.
    private static final int RETURN = 400;
    record Water(Location at, long tick) {}
    Water recentWater(UUID player, long now) {
        PlayerHazard h = this.playerHazards.get(player);
        return h != null && h.type == Material.WATER_BUCKET && h.expires + RETURN > now
                ? new Water(h.loc, h.expires - 200L)
                : null;
    }

    // A recent pour in this fight, not the mere presence of a bucket.
    boolean pouredNearby(UUID player, Location at, long now, int ticks) {
        PlayerHazard h = this.playerHazards.get(player);
        return h != null && h.type == Material.LAVA && h.expires - now > 200 - ticks && h.expires - now <= 200
            && h.loc.getWorld() == at.getWorld() && h.loc.distanceSquared(at) <= 64;
    }

    /** Someone who poured lava once in a fight does it again. Remember it for a minute and a half. */
    private static final long POURER = 1800;

    /** Whether this player has lately emptied a lava bucket, wherever that was. */
    boolean pours(UUID player) {
        return this.pours.containsKey(player);
    }

    /** Fast negative check for a nearby ignition or flow. Confirm the edge in the live world. */
    boolean changingHeat(Location at) {
        return !heat.isEmpty() && heat.containsKey(new Cell(at.getWorld().getUID(), at.getBlockX() >> 4,
            at.getBlockY() >> 4, at.getBlockZ() >> 4));
    }

    /** Whether lava has spread or been poured near this place in the last four seconds. */
    boolean lavaMoves(Location at) {
        LinkedHashMap<Hazards.Hot, Long> recent = this.heat.get(new Hazards.Cell(at.getWorld().getUID(), at.getBlockX() >> 4, at.getBlockY() >> 4, at.getBlockZ() >> 4));
        if (recent != null) {
            for (Entry<Hazards.Hot, Long> entry : recent.entrySet()) {
                Hazards.Hot h = entry.getKey();
                if (h.type == Material.LAVA && entry.getValue() > this.tick && Math.abs(h.x - at.getBlockX()) <= 4 && Math.abs(h.z - at.getBlockZ()) <= 4) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Is a fresh lava flow within a few strides at this height? recordHeat indexes each
     * update four blocks either side of a cell boundary. Check the adjacent cells when
     * the remaining four blocks of warning in the Nether would cross that boundary. */
    boolean advancingLava(Location at) {
        if (heat.isEmpty()) return false;
        var world=at.getWorld();
        int radius=world.getEnvironment()==World.Environment.NETHER ? 8 : 5;
        int extra=radius-4, x=at.getBlockX(), y=at.getBlockY(), z=at.getBlockZ();
        for (int i=(x-extra)>>4;i<=(x+extra)>>4;i++) for (int k=(z-extra)>>4;k<=(z+extra)>>4;k++) {
            var group=heat.get(new Cell(world.getUID(),i,y>>4,k));
            if (group==null) continue;
            for (var e:group.entrySet()) {
                Hot h=e.getKey();
                if (h.type==Material.LAVA && e.getValue()>tick && Math.abs(h.y-y)<=2
                        && (h.x-x)*(h.x-x)+(h.z-z)*(h.z-z)<=radius*radius
                        && world.isChunkLoaded(h.x>>4,h.z>>4) && world.getBlockAt(h.x,h.y,h.z).getType()==Material.LAVA)
                    return true;
            }
        }
        return false;
    }

    UUID recentHazardPlacerNear(Location loc, double radius, long now) {
        if (loc != null && loc.getWorld() != null && !this.playerHazards.isEmpty()) {
            double r2 = radius * radius;
            UUID best = null;
            double bestDist = Double.MAX_VALUE;

            for (Entry<UUID, Hazards.PlayerHazard> entry : this.playerHazards.entrySet()) {
                Hazards.PlayerHazard h = entry.getValue();
                if (h.expires > now && h.loc.getWorld() == loc.getWorld()) {
                    double d2 = h.loc.distanceSquared(loc);
                    if (d2 <= r2 && d2 < bestDist) {
                        bestDist = d2;
                        best = entry.getKey();
                    }
                }
            }

            return best;
        }

        return null;
    }

    void notePlayerShot(UUID playerId, long now) {
        if (playerId != null) {
            this.playerShots.put(playerId, now + 100L);
        }
    }

    boolean recentlyShot(UUID playerId, long now) {
        return this.playerShots.getOrDefault(playerId, 0L) > now;
    }

    long shotAge(UUID playerId, long now) {
        long expires = this.playerShots.getOrDefault(playerId, 0L);
        return expires > now ? Math.max(0L, now - (expires - 100L)) : Long.MAX_VALUE;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void flow(BlockFromToEvent event) {
        if (event.getBlock().getType() == Material.LAVA) {
            this.recordHeat(event.getToBlock(), Material.LAVA);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spread(BlockSpreadEvent event) {
        this.recordHeat(event.getBlock(), event.getNewState().getType());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void ignite(BlockIgniteEvent event) {
        this.recordHeat(event.getBlock(), Material.FIRE);
        if (event.getPlayer() != null) {
            Location loc = event.getBlock().getLocation().add(0.5, 0.5, 0.5);
            this.recordPlayerHazard(event.getPlayer(), loc, Material.FIRE);
            if (this.app != null && this.app.combat != null) {
                this.app.combat.onPlayerHazardPlaced(event.getPlayer(), loc, Material.FIRE);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bucket(PlayerBucketEmptyEvent event) {
        if (event.getBucket() == Material.LAVA_BUCKET) {
            Block b = event.getBlock();
            Location loc = b.getLocation().add(0.5, 0.5, 0.5);
            this.recordHeat(b, Material.LAVA);
            this.recordPlayerHazard(event.getPlayer(), loc, Material.LAVA);
            this.pours.put(event.getPlayer().getUniqueId(), this.tick);
            if (this.app != null && this.app.combat != null) {
                this.app.combat.onPlayerHazardPlaced(event.getPlayer(), loc, Material.LAVA);
            }
        } else if (event.getBucket() == Material.WATER_BUCKET || event.getBucket() == Material.POWDER_SNOW_BUCKET) {
            this.recordPlayerHazard(event.getPlayer(), event.getBlock().getLocation().add(0.5, 0.5, 0.5), event.getBucket());
        }
    }

    static boolean indexedRange(double x, double y, double z) {
        return Math.abs(x) <= 40.0 && Math.abs(y) <= 36.0 && Math.abs(z) <= 40.0;
    }

    void tick(long now) {
        this.tick = now;
        if (now % 20L == 0L) {
            if (!this.heat.isEmpty()) {
                this.heat.values().removeIf(group -> {
                    group.values().removeIf(expires -> expires <= now);
                    return group.isEmpty();
                });
            }

            this.playerHazards.values().removeIf(
                    h -> h.expires + (h.type == Material.WATER_BUCKET ? RETURN : 0) <= now);
            this.pours.values().removeIf(at -> now - at > POURER);
            this.playerShots.values().removeIf(end -> end <= now);
        }

        this.cache.clear();
        this.bombs.clear();
        this.spears.clear();
        this.burningArrows.clear();
        this.carts.reset();
        this.missiles.tick();
        if (now % 40L == 0L) {
            this.dragons.values().removeIf(s -> now - s.tick > 40L);
        }
    }

    List<Hazards.Zone> scan(Location pos) {
        World world = pos.getWorld();
        Hazards.Cell cell = cell(pos);
        return this.cache.computeIfAbsent(cell, k -> {
            Location origin = new Location(world, 16 * k.x + 8, 16 * k.y + 8, 16 * k.z + 8);
            List<Hazards.Zone> list = new ArrayList<>();
            Set<Entity> moving = this.special.getOrDefault(k.world, Set.of());
            if (moving.size() <= 48) {
                for (Entity entity : moving) {
                    if (entity.isValid() && !entity.isDead() && entity.getWorld() == world) {
                        Location loc = entity.getLocation();
                        if (indexedRange(loc.getX() - origin.getX(), loc.getY() - origin.getY(), loc.getZ() - origin.getZ())) {
                            this.observe(k, entity, list);
                        }
                    }
                }
            } else {
                Set<UUID> seen = new HashSet<>();

                for (Entity found : world.getNearbyEntities(origin, 36.0, 32.0, 36.0, e -> !(e instanceof Creeper) && relevant(e))) {
                    Entity entityx = (Entity)(found instanceof EnderDragonPart part ? part.getParent() : found);
                    if (entityx.isValid() && !entityx.isDead() && seen.add(entityx.getUniqueId())) {
                        this.observe(k, entityx, list);
                    }
                }
            }

            if (this.creepers.containsKey(k.world)) {
                for (Creeper c : world.getNearbyEntitiesByType(Creeper.class, origin, 19.0, 19.0)) {
                    if (!c.isValid() || c.isDead()) continue;
                    this.observeSpear(k, c);
                    if (c.getFuseTicks() > 0 || c.isIgnited()) {
                        Hazards.Zone zone = this.project(c);
                        if (zone != null) {
                            this.bombs.computeIfAbsent(k, id -> new ArrayList<>()).add(c);
                            list.add(zone);
                        }
                    }
                }
            }

            LinkedHashMap<Hazards.Hot, Long> recent = this.heat.get(k);
            if (recent != null) {
                for (Entry<Hazards.Hot, Long> entry : recent.entrySet()) {
                    Hazards.Hot h = entry.getKey();
                    if (entry.getValue() > this.tick && world.isChunkLoaded(h.x >> 4, h.z >> 4)) {
                        Material type = world.getBlockAt(h.x, h.y, h.z).getType();
                        double radius = heatRadius(type);
                        if (radius > 0.0) {
                            list.add(new Hazards.Zone(Hazards.Kind.HEAT, new Vector(h.x + 0.5, h.y + 0.5, h.z + 0.5), new Vector(), radius, 0.0));
                        }
                    }
                }
            }

            return List.copyOf(list);
        });
    }

    // Both a plunge and a horizontal charge can catch a bystander.
    private void observeSpear(Cell cell, Mob m) {
        if (this.app.cfg.meleeEntry && SpearSpace.armed(m))
            this.spears.computeIfAbsent(cell, key -> new ArrayList<>()).add(m);
    }

    private void observe(Cell cell, Entity e, List<Zone> zones) {
        if (e instanceof Mob m && m instanceof Enemy) {
            this.observeSpear(cell, m);
            if (!intrinsic(m)) return;
        }
        Zone zone = this.project(e);
        if (zone != null) zones.add(zone);
    }

    private static boolean relevant(Entity e) {
        return intrinsic(e) || e instanceof Mob m && m instanceof Enemy && SpearSpace.armed(m);
    }

    private static boolean intrinsic(Entity e) {
        return e instanceof LargeFireball
            || e instanceof DragonFireball
            || e instanceof WitherSkull
            || e instanceof AbstractWindCharge
            || e instanceof ThrownPotion
            || e instanceof AreaEffectCloud
            || e instanceof EnderDragon
            || e instanceof EnderDragonPart
            || e instanceof Warden
            || e instanceof EnderCrystal
            || e instanceof TNTPrimed
            || e instanceof ExplosiveMinecart
            || e instanceof Creeper
            || e instanceof EvokerFangs;
    }

    static boolean harmfulEffect(PotionEffectType type) {
        return type != null && type.getEffectCategory() == Category.HARMFUL;
    }

    static boolean harmfulPotion(ThrownPotion potion) {
        for (PotionEffect effect : potion.getEffects()) {
            if (harmfulEffect(effect.getType())) {
                return true;
            }
        }

        return false;
    }

    static boolean harmfulCloud(AreaEffectCloud cloud) {
        if (cloud.getParticle() != Particle.DRAGON_BREATH && !(cloud.getSource() instanceof EnderDragon)) {
            PotionType base = cloud.getBasePotionType();
            if (base != null) {
                for (PotionEffect effect : base.getPotionEffects()) {
                    if (harmfulEffect(effect.getType())) {
                        return true;
                    }
                }
            }

            if (cloud.hasCustomEffects()) {
                for (PotionEffect effectx : cloud.getCustomEffects()) {
                    if (harmfulEffect(effectx.getType())) {
                        return true;
                    }
                }
            }

            return false;
        }

        return true;
    }

    static boolean avoidDragon(Phase phase) {
        return phase != null && phase != Phase.DYING;
    }

    static boolean explosiveKind(Hazards.Kind kind) {
        return kind == Hazards.Kind.TNT || kind == Hazards.Kind.CREEPER;
    }

    static Hazards.Zone explosiveThreat(List<Hazards.Zone> zones, Vector pos) {
        Hazards.Zone worst = null;
        double best = Double.POSITIVE_INFINITY;

        for (Hazards.Zone z : zones) {
            if (explosiveKind(z.kind)) {
                double space = z.clearance(pos);
                if (!(space > 0.0) && space < best) {
                    best = space;
                    worst = z;
                }
            }
        }

        return worst;
    }

    static Hazards.Zone localHeatZone(Location at) {
        World world = at.getWorld();
        if (world == null) {
            return null;
        }

        int bx = at.getBlockX();
        int by = at.getBlockY();
        int bz = at.getBlockZ();
        double bestDist = Double.MAX_VALUE;
        Hazards.Zone best = null;

        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int x = bx + dx;
                int z = bz + dz;
                if (world.isChunkLoaded(x >> 4, z >> 4)) {
                    for (int dy = -1; dy <= 1; dy++) {
                        int y = by + dy;
                        if (y >= world.getMinHeight() && y < world.getMaxHeight()) {
                            Material m = world.getBlockAt(x, y, z).getType();
                            double r = heatRadius(m);
                            if (!(r <= 0.0) || GuardDuty.escape(m)) {
                                if (r <= 0.0) {
                                    r = 1.05;
                                }

                                double cx = x + 0.5;
                                double cy = y + 0.5;
                                double cz = z + 0.5;
                                double d2 = (cx - at.getX()) * (cx - at.getX()) + (cy - at.getY()) * (cy - at.getY()) + (cz - at.getZ()) * (cz - at.getZ());
                                double detect = r + 0.25;
                                if (d2 <= detect * detect && d2 < bestDist) {
                                    bestDist = d2;
                                    best = new Hazards.Zone(Hazards.Kind.HEAT, new Vector(cx, cy, cz), new Vector(), r + 0.35, 0.0);
                                }
                            }
                        }
                    }
                }
            }
        }

        return best;
    }

    static Location fallbackExit(Wolf wolf, List<Hazards.Zone> zones) {
        return fallbackExit(wolf,zones,null);
    }

    static Location fallbackExit(Wolf wolf, List<Hazards.Zone> zones,BlastExit plan) {
        Location here = wolf.getLocation();
        World world = here.getWorld();
        if (world == null) {
            return null;
        }

        double startMargin = margin(zones, body(here));
        int bx = here.getBlockX();
        int by = here.getBlockY();
        int bz = here.getBlockZ();
        Location best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int r = 1; r <= 10; r++) {
            for (int i = 0; i < 16; i++) {
                double ang = i * (Math.PI / 8);
                int x = bx + (int)Math.round(Math.cos(ang) * r);
                int z = bz + (int)Math.round(Math.sin(ang) * r);
                if ((x != bx || z != bz) && world.isChunkLoaded(x >> 4, z >> 4)) {
                    for (int dy : new int[]{0, 1, -1, 2, -2}) {
                        Location cand = new Location(world, x + 0.5, by + dy, z + 0.5);
                        if (Landing.platform(cand) && !wolf.collidesAt(cand) && !Footing.heat(world, cand.getX(), cand.getY(), cand.getZ(), 0.42)) {
                            double space = margin(zones, body(cand));
                            if (!(space <= startMargin + 0.2) || !(space <= 0.0)) {
                                double score = Math.min(3.0, space) * 4.0 - r * 0.3;
                                if (plan != null && score > bestScore) score -= plan.penalty(cand);
                                if (score > bestScore) {
                                    bestScore = score;
                                    best = cand;
                                }
                                break;
                            }
                        }
                    }
                }
            }

            if (best != null && margin(zones, body(best)) >= 1.0) {
                break;
            }
        }

        return best;
    }

    static double blastRadius(double yield) {
        return Math.clamp(yield * 2.0 + 1.0, 5.0, 24.0);
    }

    static double cloudRadius(double radius, double growth) {
        return radius + 1.25 + Math.max(0.0, growth) * 15.0;
    }

    static Vector flight(Vector velocity, Vector acceleration) {
        Vector v = velocity.clone();
        Vector delta = new Vector();

        for (int i = 0; i < 14; i++) {
            delta.add(v);
            v.add(acceleration).multiply(0.95);
        }

        return delta;
    }

    // A parked cart has no ticking fuse. Fast impacts, a fall and fire
    // remain dangerous even before the next positive fuse reading.
    static boolean cartDanger(boolean ignited, boolean burning, Vector velocity, double fall) {
        return ignited || burning || fall >= 2.0 || velocity.getY() < -.18
            || velocity.getX()*velocity.getX() + velocity.getZ()*velocity.getZ() >= .0099999997;
    }

    private boolean incomingFire(ExplosiveMinecart cart) {
        // A row of parked carts needs one cell query per tick, even if
        // several nearby wolves inspect it from different cells.
        var arrows = this.burningArrows.computeIfAbsent(cell(cart.getLocation()), k -> {
            var world = cart.getWorld();
            var center = new Location(world,16*k.x+8,16*k.y+8,16*k.z+8);
            return new ArrayList<>(world.getNearbyEntitiesByType(AbstractArrow.class,center,20.0,
                    a -> a.getFireTicks()>0 && !a.isInBlock() && !a.isDead()));
        });
        if (arrows.isEmpty()) return false;
        var box = cart.getBoundingBox().expand(.35);
        for (var arrow : arrows) {
            var v = arrow.getVelocity();
            if (v.lengthSquared() < .0001) continue;
            var start = arrow.getLocation().toVector();
            if (box.contains(start) || box.rayTrace(start, v, Math.min(12, 4*v.length())) != null) return true;
        }
        return false;
    }

    private Hazards.Zone project(Entity e) {
        Vector from = e.getLocation().toVector();
        if (e instanceof AreaEffectCloud cloud) {
            return !harmfulCloud(cloud)
                ? PackRelations.project(null, e)
                : PackRelations.project(
                    new Hazards.Zone(Hazards.Kind.CLOUD, from, new Vector(), cloudRadius(cloud.getRadius(), cloud.getRadiusPerTick()), 0.0), e
                );
        } else if (e instanceof EvokerFangs fangs) {
            int delay = fangs.getAttackDelay();
            return delay <= 0 && fangs.getTicksLived() > 10
                ? PackRelations.project(null, e)
                : PackRelations.project(new Hazards.Zone(Hazards.Kind.FANGS, from, new Vector(), 1.65, Math.max(1, delay)), e);
        } else if (e instanceof AbstractWindCharge wind) {
            return PackRelations.project(new Hazards.Zone(Hazards.Kind.SHOT, from, wind.getVelocity().clone().multiply(12), 3.2, 12.0), e);
        } else if (e instanceof ThrownPotion potion) {
            return !harmfulPotion(potion)
                ? PackRelations.project(null, e)
                : PackRelations.project(new Hazards.Zone(Hazards.Kind.SHOT, from, flight(potion.getVelocity(), new Vector(0.0, -0.05, 0.0)), 4.5, 14.0), e);
        } else if (e instanceof Fireball ball) {
            double radius = ball instanceof DragonFireball ? 5.5 : (ball instanceof WitherSkull ? 3.2 : Math.max(3.5, blastRadius(ball.getYield())));
            return PackRelations.project(new Hazards.Zone(Hazards.Kind.SHOT, from, flight(ball.getVelocity(), ball.getAcceleration()), radius, 14.0), e);
        } else if (e instanceof EnderCrystal) {
            return BlastRisk.source(PackRelations.project(new Hazards.Zone(Hazards.Kind.TNT, from, new Vector(), 9.5, 0.0), e), e);
        } else if (e instanceof Warden warden) {
            if (warden.isDead()) {
                return PackRelations.project(null, e);
            }

            Vector vel = warden.getVelocity();
            Vector travel = vel.lengthSquared() > 0.01 ? vel.clone().multiply(6) : new Vector();
            return PackRelations.project(new Hazards.Zone(Hazards.Kind.CHARGE, from, travel, 9.0, travel.lengthSquared() > 0.01 ? 6.0 : 0.0), e);
        } else if (e instanceof Creeper c) {
            return c.getFuseTicks() <= 0 && !c.isIgnited()
                ? PackRelations.project(null, e)
                : PackRelations.project(
                    new Hazards.Zone(Hazards.Kind.CREEPER, from, new Vector(), c.isPowered() ? 12.0 : 7.0, c.getMaxFuseTicks() - c.getFuseTicks()), e
                );
        } else if (e instanceof ExplosiveMinecart cart) {
            boolean primed = cart.isIgnited();
            Vector speed = cart.getVelocity();
            boolean burning = cart.getFireTicks() > 0 || cart.isInLava();
            boolean impact = cartDanger(primed, burning, speed, cart.getFallDistance());
            boolean positional = !primed && !burning && cart.getFallDistance()<2 && speed.getY()>=-.18;
            boolean arrow = positional && incomingFire(cart);
            if (!impact && !arrow) {
                if (speed.lengthSquared()<.0016) this.carts.still(cart,from);
                return null;
            }
            int fuse = primed ? cart.getFuseTicks() : 4;
            Vector travel = speed.multiply(Math.clamp((long)fuse, 0, 8));
            double radius = Math.max(7.5, blastRadius(cart.getYield()));
            var zone = BlastRisk.source(PackRelations.project(new Hazards.Zone(Hazards.Kind.TNT, from, travel, radius, fuse), e), e);
            if (positional && !arrow) this.carts.moving(zone,cart);
            return zone;
        } else if (e instanceof Explosive explosive) {
            int fuse = e instanceof TNTPrimed t ? t.getFuseTicks() : 0;
            Vector travel = e.getVelocity().multiply(Math.clamp((long)fuse, 0, 8));
            return BlastRisk.source(PackRelations.project(new Hazards.Zone(Hazards.Kind.TNT, from, travel, blastRadius(explosive.getYield()), fuse), e), e);
        } else if (e instanceof EnderDragon dragon) {
            Hazards.Seen old = this.dragons.get(e.getUniqueId());
            Vector velocity = dragon.getVelocity();
            if (old != null && this.tick - old.tick <= 5L) {
                Vector measured = this.tick == old.tick ? old.velocity : from.clone().subtract(old.pos).multiply(1.0 / (this.tick - old.tick));
                if (measured.lengthSquared() > 0.01 && measured.lengthSquared() < 25.0) {
                    velocity = measured;
                }
            }

            this.dragons.put(e.getUniqueId(), new Hazards.Seen(from, velocity.clone(), this.tick));
            if (dragon.getPhase() == Phase.BREATH_ATTACK) {
                Optional<ComplexEntityPart> head = dragon.getParts().stream().min(Comparator.comparingDouble(Entity::getWidth));
                if (head.isEmpty()) {
                    return PackRelations.project(new Hazards.Zone(Hazards.Kind.CHARGE, from, new Vector(), 9.0, 0.0), e);
                }

                Vector mouth = head.get().getLocation().toVector();
                Vector outward = mouth.clone().subtract(from).setY(0);
                if (outward.lengthSquared() > 0.01) {
                    mouth.add(outward.normalize().multiply(2.5));
                }

                return PackRelations.project(new Hazards.Zone(Hazards.Kind.CLOUD, mouth, new Vector(0, -5, 0), 6.0, 0.0), e);
            } else if (!avoidDragon(dragon.getPhase())) {
                return PackRelations.project(null, e);
            } else if (dragon.getPhase() == Phase.CHARGE_PLAYER) {
                if (velocity.lengthSquared() < 0.01) {
                    velocity = dragon.getLocation().getDirection().multiply(1.4);
                }

                return PackRelations.project(new Hazards.Zone(Hazards.Kind.CHARGE, from, velocity.multiply(14), 8.5, 14.0), e);
            }

            Vector travel = velocity.lengthSquared() > 0.01 ? velocity.clone().multiply(6) : new Vector();
            return PackRelations.project(new Hazards.Zone(Hazards.Kind.CHARGE, from, travel, 9.0, travel.lengthSquared() > 0.01 ? 6.0 : 0.0), e);
        } else {
            return PackRelations.project(null, e);
        }
    }

    static Vector body(Location pos) {
        return pos.toVector().add(new Vector(0.0, 0.45, 0.0));
    }

    static double margin(List<Hazards.Zone> zones, Vector pos) {
        double min = Double.POSITIVE_INFINITY;

        for (Hazards.Zone z : zones) {
            min = Math.min(min, z.clearance(pos));
        }

        return min;
    }

    static Hazards.Zone threat(List<Hazards.Zone> zones, Vector pos) {
        return threat(zones, pos, false);
    }

    static Hazards.Zone threat(List<Hazards.Zone> zones, Vector pos, boolean ignoreHeatBubble) {
        Hazards.Zone worst = null;
        double best = Double.POSITIVE_INFINITY;

        for (Hazards.Zone z : zones) {
            if (z.kind != Hazards.Kind.CREEPER && (!ignoreHeatBubble || z.kind != Hazards.Kind.HEAT)) {
                double space = z.clearance(pos);
                if (!(space > 0.0)) {
                    double cost = space + 0.5 * Math.max(0.0, z.eta(pos));
                    if (cost < best) {
                        best = cost;
                        worst = z;
                    }
                }
            }
        }

        return worst;
    }

    static boolean safeProgress(List<Hazards.Zone> zones, Vector from, Vector to) {
        for (Hazards.Zone z : zones) {
            if (z.kind != Hazards.Kind.CREEPER) {
                double end = z.clearance(to);
                if (end <= 0.0 && end < Math.min(0.0, z.clearance(from)) - 0.08) {
                    return false;
                }
            }
        }

        return true;
    }

    static boolean safeCombatProgress(List<Hazards.Zone> zones, Vector from, Vector to) {
        for (Hazards.Zone z : zones) {
            if (z.kind != Hazards.Kind.CREEPER && z.kind != Hazards.Kind.HEAT) {
                double end = z.clearance(to);
                if (end <= 0.0 && end < Math.min(0.0, z.clearance(from)) - 0.08) {
                    return false;
                }
            }
        }

        return true;
    }

    static Location exit(Wolf wolf, List<Hazards.Zone> zones, Hazards.Zone worst) {
        return exit(wolf,zones,worst,null);
    }

    static Location exit(Wolf wolf,List<Hazards.Zone> zones,Hazards.Zone worst,BlastExit plan) {
        Location here = wolf.getLocation();
        World world = here.getWorld();
        Vector body = body(here);
        boolean inHeatStart = world != null && (wolf.isInLava() || Footing.heat(world, here.getX(), here.getY(), here.getZ(), 0.38));
        double start = margin(zones, body);
        double heading = worst.heading(body);
        double best = start;
        Location result = null;

        for (int angle : ANGLES) {
            double a = heading + Math.toRadians(angle);
            double x = Math.cos(a);
            double z = Math.sin(a);
            Location previous = here;
            Vector last = body;

            for (int step = 1; step <= 10; step++) {
                Location base = here.clone().add(step * x, 0.0, step * z).toBlockLocation().add(0.5, 0.0, 0.5);
                base.setY(previous.getBlockY());
                Location next = null;

                for (int dy : new int[]{0, 1, -1}) {
                    Location cand = dy == 0 ? base : base.clone().add(0.0, dy, 0.0);
                    if (Landing.platform(cand)) {
                        next = cand;
                        break;
                    }
                }

                if (next == null) {
                    if (!inHeatStart || step > 3) {
                        break;
                    }
                } else {
                    if (wolf.collidesAt(next) || (!inHeatStart || step > 3) && !Footing.clear(previous, next)) {
                        break;
                    }

                    if (world != null && Footing.heat(world, next.getX(), next.getY(), next.getZ(), 0.38)) {
                        if (!inHeatStart || step > 3) {
                            break;
                        }
                    } else {
                        Vector point = body(next);
                        if (!safeProgress(zones, last, point)) {
                            break;
                        }

                        last = point;
                        previous = next;
                        double space = margin(zones, point);
                        double score = Math.min(1.5, space) - step * 0.035 - Math.abs(angle) * 8.0E-4;
                        if (score > start && score > best && space > start + 0.1) {
                            if (plan != null) score -= plan.penalty(next);
                            if (result == null || score > best) {
                                result = next;
                                best = score;
                            }
                        }

                        if (space >= 1.5) {
                            break;
                        }
                    }
                }
            }
        }

        return result;
    }

    private record Cell(UUID world, int x, int y, int z) {
    }

    private record Hot(int x, int y, int z, Material type) {
    }

    static enum Kind {
        SHOT,
        CLOUD,
        CHARGE,
        TNT,
        CREEPER,
        HEAT,
        FANGS;
    }

    private record PlayerHazard(Location loc, Material type, long expires) {
    }

    private record Seen(Vector pos, Vector velocity, long tick) {
    }

    record Zone(Hazards.Kind kind, Vector from, Vector travel, double radius, double ticks) {
        double fraction(Vector pos) {
            double length = this.travel.lengthSquared();
            return length < 1.0E-8
                ? 0.0
                : Math.clamp(
                    (
                            (pos.getX() - this.from.getX()) * this.travel.getX()
                                + (pos.getY() - this.from.getY()) * this.travel.getY()
                                + (pos.getZ() - this.from.getZ()) * this.travel.getZ()
                        )
                        / length,
                    0.0,
                    1.0
                );
        }

        double clearance(Vector pos) {
            double t = this.fraction(pos);
            double x = pos.getX() - this.from.getX() - this.travel.getX() * t;
            double y = pos.getY() - this.from.getY() - this.travel.getY() * t;
            double z = pos.getZ() - this.from.getZ() - this.travel.getZ() * t;
            if (this.kind != Hazards.Kind.CLOUD && this.kind != Hazards.Kind.FANGS) {
                return Math.sqrt(x * x + y * y + z * z) - this.radius;
            }

            return Math.abs(y) > 2.0 ? Math.abs(y) - 2.0 : Math.hypot(x, z) - this.radius;
        }

        double eta(Vector pos) {
            return this.kind != Hazards.Kind.SHOT && this.kind != Hazards.Kind.CHARGE ? this.ticks : this.fraction(pos) * this.ticks;
        }

        double heading(Vector pos) {
            double t = this.fraction(pos);
            double x = pos.getX() - this.from.getX() - this.travel.getX() * t;
            double z = pos.getZ() - this.from.getZ() - this.travel.getZ() * t;
            return x * x + z * z < 0.04 && this.travel.lengthSquared() > 0.01 ? Math.atan2(this.travel.getX(), -this.travel.getZ()) : Math.atan2(z, x);
        }
    }
}
