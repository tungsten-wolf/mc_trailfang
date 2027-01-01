package dev.trailfang;

import com.destroystokyo.paper.entity.PaperPathfinder;
import com.destroystokyo.paper.entity.Pathfinder;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.bukkit.util.VoxelShape;
import org.objenesis.ObjenesisStd;

/**
 * Plays seeded fights in a tiny simulated world and records every order the wolves give: targets,
 * bites, paths, jumps, looks and sounds. The digest of each fight is compared with
 * combat-golden.txt, so a refactor that changes a decision is caught.
 *
 * <p>This is not Minecraft: movement, line of sight and damage are simplified. It proves that
 * behaviour did not change, not that it is good. After a deliberate balance change, rerun with
 * {@code --update} to accept the new decisions. {@code --dump DIR} writes the full traces.
 */
public final class CombatScenarioTest {
    private static final int SCENARIOS = 120;
    private static final int TICKS = 160;
    private static final Path GOLDEN = Path.of("src/test/resources/combat-golden.txt");
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd();

    private final Random random;
    final StringBuilder trace = new StringBuilder();
    private final Map<UUID, Actor> actors = new LinkedHashMap<>();
    final Map<Long, Material> blocks = new HashMap<>();
    final Map<Long, Integer> levels = new HashMap<>();
    /** Entities other than living ones, such as arrows in flight. */
    final Map<Entity, Location> loose = new LinkedHashMap<>();
    private final TreeMap<String, Integer> actions;
    final World world;
    /** Wolves take direct steering and move by vanilla's formulas in {@link Actor#glide}. Set before adding wolves. */
    boolean physics;
    /** Doors, chests and other blocks with a front. */
    final Map<Long, BlockFace> facings = new HashMap<>();
    TrailFang app;
    private int nextId = 1;

    CombatScenarioTest(int seed, TreeMap<String, Integer> actions) {
        this.random = new Random(seed * 7919L + 17L);
        this.actions = actions;
        this.world = this.world();
    }

    static <T> T proxy(Class<T> type, Handler handler) {
        return proxy(type, 0, handler);
    }

    interface Handler {
        Object call(String name, Object[] args);
    }

    static final Object UNSET = new Object();

    /** The part of a server's wolf that PlatformBridge looks up to steer it. */
    public interface Steered {
        Handle getHandle();
    }

    public interface Handle {
        Mover getMoveControl();
    }

    public interface Mover {
        void setWantedPosition(double x, double y, double z, double speed);
    }

    private static <T> T proxy(Class<T> type, int id, Handler handler, Class<?>... more) {
        InvocationHandler invoke = (self, method, args) -> switch (method.getName()) {
            case "equals" -> self == args[0];
            case "hashCode" -> id == 0 ? type.getName().hashCode() : id;
            case "toString" -> type.getSimpleName() + "#" + id;
            default -> {
                Object value = handler.call(method.getName(), args == null ? new Object[0] : args);
                if (value == UNSET && method.isDefault()) yield InvocationHandler.invokeDefault(self, method, args);
                yield convert(value == UNSET ? null : value, method.getReturnType());
            }
        };
        List<Class<?>> types = new ArrayList<>(List.of(more));
        types.addFirst(type);
        return type.cast(Proxy.newProxyInstance(CombatScenarioTest.class.getClassLoader(), types.toArray(Class<?>[]::new), invoke));
    }

    private static Object convert(Object value, Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return value;
        if (type == boolean.class) return value != null && (Boolean) value;
        Number number = value == null ? 0 : (Number) value;
        if (type == int.class) return number.intValue();
        if (type == long.class) return number.longValue();
        if (type == double.class) return number.doubleValue();
        if (type == float.class) return number.floatValue();
        if (type == short.class) return number.shortValue();
        if (type == byte.class) return number.byteValue();
        return '\0';
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException next) {
                // Look in the superclass.
            }
        }
        throw new NoSuchFieldException(name);
    }

    private void log(String actor, String action, Object... args) {
        this.actions.merge(action, 1, Integer::sum);
        this.trace.append(this.app == null ? 0 : this.app.time).append(' ').append(actor).append(' ').append(action);
        for (Object arg : args) this.trace.append(' ').append(text(arg));
        this.trace.append('\n');
    }

    private static String text(Object value) {
        return switch (value) {
            case null -> "null";
            case Double d -> String.format(Locale.ROOT, "%.5f", d);
            case Float f -> String.format(Locale.ROOT, "%.5f", f);
            case Location l -> String.format(Locale.ROOT, "(%.4f,%.4f,%.4f)", l.getX(), l.getY(), l.getZ());
            case Vector v -> String.format(Locale.ROOT, "<%.4f,%.4f,%.4f>", v.getX(), v.getY(), v.getZ());
            default -> value.toString();
        };
    }

    // ---- world -------------------------------------------------------------------------------

    static long cell(int x, int y, int z) {
        return (x & 0x1FFFFFL) << 42 | (y & 0x1FFFFFL) << 21 | z & 0x1FFFFFL;
    }

    private Material type(int x, int y, int z) {
        Material placed = this.blocks.get(cell(x, y, z));
        return placed != null ? placed : y < 64 ? Material.STONE : Material.AIR;
    }

    private Material typeAt(Location at) {
        return this.type(at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    private static boolean solid(Material type) {
        return type == Material.STONE || type == Material.GLASS || type == Material.MAGMA_BLOCK;
    }

    private Block block(int x, int y, int z) {
        Material type = this.type(x, y, z);
        boolean honey = type == Material.HONEY_BLOCK;
        boolean solid = solid(type) || honey;
        // Honey is measured at the actual inset. The simple physics below only
        // drives wolves on the bank. Paper exercises the seam and the crossing.
        double lo = honey ? .0625 : 0, hi = 1-lo;
        VoxelShape shape = proxy(VoxelShape.class, (name, args) -> switch (name) {
            case "getBoundingBoxes" -> solid ? List.of(new BoundingBox(lo, 0, lo, hi, hi, hi)) : List.of();
            case "overlaps" -> solid && new BoundingBox(lo, 0, lo, hi, hi, hi).overlaps((BoundingBox) args[0]);
            default -> UNSET;
        });
        BlockData data = type == Material.WATER || type == Material.LAVA
            ? proxy(org.bukkit.block.data.Levelled.class, (name, args) -> switch (name) {
                case "getMaterial" -> type;
                case "getLevel" -> levels.getOrDefault(cell(x, y, z), 0);
                default -> UNSET;
            })
            : proxy((Class<? extends BlockData>) (this.facings.containsKey(cell(x, y, z)) ? org.bukkit.block.data.type.Door.class : BlockData.class), (name, args) -> switch (name) {
                case "getMaterial" -> type;
                case "getFacing" -> this.facings.get(cell(x, y, z));
                case "getHalf" -> org.bukkit.block.data.Bisected.Half.BOTTOM;
                case "isFaceSturdy" -> solid && !honey;
                default -> UNSET;
            });
        return proxy(Block.class, (name, args) -> switch (name) {
            case "getWorld" -> this.world;
            case "getX" -> x;
            case "getY" -> y;
            case "getZ" -> z;
            case "getType" -> type;
            case "isPassable" -> !solid;
            case "isSolid", "isCollidable" -> solid;
            case "isEmpty" -> type == Material.AIR;
            case "isLiquid" -> type == Material.WATER || type == Material.LAVA;
            // The reference scenes are open daylight. An unset byte proxy
            // would mark *all* fights pitch-black. Night has separate Paper lanes.
            case "getLightLevel" -> (byte)15;
            case "getCollisionShape" -> shape;
            case "getBoundingBox" -> solid ? new BoundingBox(x+lo, y, z+lo, x+hi, y+hi, z+hi) : new BoundingBox();
            case "getBlockData" -> data;
            case "getLocation" -> new Location(this.world, x, y, z);
            case "getRelative" -> {
                if (args.length == 3) yield this.block(x + (int) args[0], y + (int) args[1], z + (int) args[2]);
                BlockFace face = (BlockFace) args[0];
                int distance = args.length == 2 ? (int) args[1] : 1;
                yield this.block(x + face.getModX() * distance, y + face.getModY() * distance, z + face.getModZ() * distance);
            }
            default -> UNSET;
        });
    }

    private io.papermc.paper.block.fluid.FluidData fluid(Material type) {
        org.bukkit.Fluid fluid = type == Material.WATER ? org.bukkit.Fluid.WATER : type == Material.LAVA ? org.bukkit.Fluid.LAVA : org.bukkit.Fluid.EMPTY;
        return proxy(io.papermc.paper.block.fluid.FluidData.class, (name, args) -> switch (name) {
            case "getFluidType" -> fluid;
            case "computeFlowDirection" -> new Vector();
            case "computeHeight", "getHeight" -> fluid == org.bukkit.Fluid.EMPTY ? 0.0F : 0.88F;
            case "isSource" -> fluid != org.bukkit.Fluid.EMPTY;
            case "getLevel" -> fluid == org.bukkit.Fluid.EMPTY ? 0 : 8;
            default -> UNSET;
        });
    }

    /** The nearest body or solid block on a line. */
    private org.bukkit.util.RayTraceResult trace(Location from, Vector way, double reach, java.util.function.Predicate<Entity> filter) {
        org.bukkit.util.RayTraceResult best = null;
        double nearest = reach;
        for (Actor actor : this.actors.values()) {
            if (actor.dead || !filter.test(actor.entity)) continue;
            var hit = actor.entity.getBoundingBox().rayTrace(from.toVector(), way, nearest);
            if (hit == null) continue;
            nearest = hit.getHitPosition().distance(from.toVector());
            best = new org.bukkit.util.RayTraceResult(hit.getHitPosition(), actor.entity);
        }
        for (double d = 0; d < nearest; d += 0.05) {
            Location at = from.clone().add(way.clone().multiply(d));
            if (solid(this.typeAt(at))) return new org.bukkit.util.RayTraceResult(at.toVector(), at.getBlock(), BlockFace.UP);
        }
        return best;
    }

    @SuppressWarnings("unchecked")
    private World world() {
        UUID id = new UUID(9, 9);
        WorldBorder border = proxy(WorldBorder.class, (name, args) -> "isInside".equals(name) ? true : UNSET);
        PersistentDataContainer data = data();
        return proxy(World.class, (name, args) -> switch (name) {
            case "getUID" -> id;
            case "getName" -> "arena";
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            case "isChunkLoaded", "getPVP" -> true;
            case "getEnvironment" -> World.Environment.NORMAL;
            case "getDifficulty" -> org.bukkit.Difficulty.NORMAL;
            case "getWorldBorder" -> border;
            case "getPersistentDataContainer" -> data;
            case "getGameRuleValue" -> null;
            case "getEntity" -> this.physics && this.actors.get(args[0]) instanceof Actor actor ? actor.entity : null;
            case "getBlockAt" -> args[0] instanceof Location at
                ? this.block(at.getBlockX(), at.getBlockY(), at.getBlockZ())
                : this.block((int) args[0], (int) args[1], (int) args[2]);
            case "getFluidData" -> args[0] instanceof Location at
                ? this.fluid(this.typeAt(at))
                : this.fluid(this.type((int) args[0], (int) args[1], (int) args[2]));
            case "rayTrace" -> this.trace((Location) args[0], (Vector) args[1], (double) args[2], (java.util.function.Predicate<Entity>) args[6]);
            case "getPlayers" -> this.actors.values().stream().filter(a -> a.entity instanceof Player).map(a -> a.entity).toList();
            case "getNearbyLivingEntities", "getNearbyPlayers", "getNearbyEntitiesByType", "getNearbyEntities" -> this.near(name, args);
            case "playSound", "spawnParticle" -> {
                this.log("world", name, name.equals("playSound") ? args[0] : text(args[1]));
                yield null;
            }
            default -> UNSET;
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object near(String name, Object[] args) {
        Location center = null;
        double radius = 0;
        java.util.function.Predicate filter = entity -> true;
        Class<?> type = name.contains("Player") ? Player.class : name.contains("Living") ? LivingEntity.class : Entity.class;
        for (Object arg : args) {
            if (arg instanceof Location at) center = at;
            else if (arg instanceof Class<?> wanted) type = wanted;
            else if (arg instanceof BoundingBox box) {
                center = box.getCenter().toLocation(this.world);
                radius = box.getWidthX() / 2;
            } else if (arg instanceof Number n && radius == 0) radius = n.doubleValue();
            else if (arg instanceof java.util.function.Predicate given) filter = given;
        }
        LinkedHashSet<Entity> found = new LinkedHashSet<>();
        for (Actor actor : this.actors.values()) {
            if (type.isInstance(actor.entity) && !actor.dead && actor.at.distanceSquared(center) <= radius * radius && filter.test(actor.entity)) {
                found.add(actor.entity);
            }
        }
        for (Map.Entry<Entity, Location> thing : this.loose.entrySet()) {
            if (type.isInstance(thing.getKey()) && thing.getValue().distanceSquared(center) <= radius * radius && filter.test(thing.getKey())) {
                found.add(thing.getKey());
            }
        }
        return found;
    }

    private static PersistentDataContainer data() {
        Map<NamespacedKey, Object> values = new HashMap<>();
        return proxy(PersistentDataContainer.class, (name, args) -> switch (name) {
            case "get" -> values.get(args[0]);
            case "has" -> values.containsKey(args[0]);
            case "getOrDefault" -> values.getOrDefault(args[0], args[2]);
            case "set" -> {
                values.put((NamespacedKey) args[0], args[2]);
                yield null;
            }
            case "remove" -> {
                values.remove(args[0]);
                yield null;
            }
            case "isEmpty" -> values.isEmpty();
            default -> UNSET;
        });
    }

    // ---- entities ----------------------------------------------------------------------------

    final class Actor {
        final int id = CombatScenarioTest.this.nextId++;
        final UUID uuid = new UUID(77, this.id);
        final String name;
        final LivingEntity entity;
        final PersistentDataContainer data = data();
        final Map<String, AttributeInstance> attributes = new HashMap<>();
        Location at;
        Vector velocity = new Vector();
        double health;
        final double maxHealth;
        double width = 0.6;
        double height = 1.8;
        LivingEntity target;
        boolean dead;
        boolean angry;
        boolean sitting;
        org.bukkit.DyeColor collar = org.bukkit.DyeColor.RED; // As in the game.
        java.util.Set<String> tags = java.util.Set.of();
        boolean blocking;
        boolean sprinting;
        boolean sneaking;
        boolean silent;
        int fire;
        int fuse;
        Material held = Material.AIR;
        UUID owner;
        List<Location> route = List.of();
        int step;
        double routeSpeed = 1.0;
        /** Ticks this player has been drawing the held weapon, or -1. */
        int draw = -1;
        boolean invisible;
        private Location wanted;
        private double wantedSpeed;

        Actor(Class<? extends LivingEntity> type, String name, double x, double z, double health) {
            this.name = name + this.id;
            this.at = new Location(CombatScenarioTest.this.world, x, 64, z);
            this.health = this.maxHealth = health;
            if (type == Wolf.class) this.height = 0.85;
            this.entity = CombatScenarioTest.this.physics && type == Wolf.class
                ? proxy(type, this.id, this::call, Steered.class) : proxy(type, this.id, this::call);
            CombatScenarioTest.this.actors.put(this.uuid, this);
        }

        boolean in(Material liquid) {
            return CombatScenarioTest.this.typeAt(this.at) == liquid;
        }

        Object call(String method, Object[] args) {
            return switch (method) {
                case "getUniqueId" -> this.uuid;
                case "getScoreboardTags" -> tags;
                case "getEntityId" -> this.id;
                case "getName" -> this.name;
                case "getWorld" -> CombatScenarioTest.this.world;
                case "getServer" -> Bukkit.getServer();
                case "getLocation" -> this.at.clone();
                case "getEyeLocation" -> this.at.clone().add(0, this.height * 0.85, 0);
                case "getX" -> this.at.getX();
                case "getY" -> this.at.getY();
                case "getZ" -> this.at.getZ();
                case "getYaw" -> this.at.getYaw();
                case "getPitch" -> this.at.getPitch();
                case "getEyeHeight" -> this.height * 0.85;
                case "getWidth" -> this.width;
                case "getHeight" -> this.height;
                case "getBoundingBox" -> BoundingBox.of(this.at.clone().add(0, this.height / 2, 0), this.width / 2, this.height / 2, this.width / 2);
                case "getVelocity" -> this.velocity.clone();
                case "setVelocity" -> {
                    this.velocity = ((Vector) args[0]).clone();
                    this.note(method, this.velocity);
                    yield null;
                }
                case "isValid", "isTicking" -> !this.dead;
                case "isDead" -> this.dead;
                case "getHandle" -> (Handle) () -> (x, y, z, speed) -> {
                    this.wanted = new Location(CombatScenarioTest.this.world, x, y, z);
                    this.wantedSpeed = speed;
                };
                case "isOnGround" -> !CombatScenarioTest.this.physics || !this.in(Material.WATER);
                case "isInvisible" -> this.invisible;
                case "hasActiveItem" -> this.draw >= 0;
                case "getActiveItem" -> item(this.draw >= 0 ? this.held : Material.AIR);
                case "getActiveItemUsedTime" -> Math.max(0, this.draw);
                case "isOnline", "hasAI", "isAware", "isAdult", "isPersistent", "canSee", "isAggressive" -> true;
                case "getHealth" -> this.health;
                case "getAbsorptionAmount" -> 0.0;
                case "getMaximumNoDamageTicks" -> 20;
                case "getRemainingAir", "getMaximumAir" -> 300;
                case "getGameMode" -> GameMode.SURVIVAL;
                case "getFireTicks" -> this.fire;
                case "getFuseTicks" -> this.fuse;
                case "getMaxFuseTicks" -> 30;
                case "getExplosionRadius" -> 3;
                case "getSoundPitch" -> 1.0F;
                case "isInWater", "isInWaterOrBubbleColumn" -> this.in(Material.WATER);
                case "isInLava" -> this.in(Material.LAVA);
                case "getPersistentDataContainer" -> this.data;
                case "getTarget" -> this.target;
                case "setTarget" -> {
                    this.target = (LivingEntity) args[0];
                    this.note(method, this.target);
                    yield null;
                }
                case "isTamed" -> this.owner != null;
                case "getOwnerUniqueId", "getOwnerUUID" -> this.owner;
                case "getCollarColor" -> this.collar;
                case "isAngry" -> this.angry;
                case "setAngry" -> {
                    this.angry = (boolean) args[0];
                    this.note(method, this.angry);
                    yield null;
                }
                case "isSitting" -> this.sitting;
                case "setSitting" -> {
                    this.sitting = (boolean) args[0];
                    this.note(method, this.sitting);
                    yield null;
                }
                case "isSilent" -> this.silent;
                case "setSilent" -> {
                    this.silent = (boolean) args[0];
                    yield null;
                }
                case "isBlocking", "isHandRaised" -> this.blocking;
                case "isSprinting" -> this.sprinting;
                case "isSneaking" -> this.sneaking;
                case "hasLineOfSight" -> CombatScenarioTest.this.clear(this.at, args[0] instanceof Entity e ? e.getLocation() : (Location) args[0]);
                case "getType" -> this.entity instanceof Wolf ? EntityType.WOLF
                    : this.entity instanceof Player ? EntityType.PLAYER
                    : this.entity instanceof Creeper ? EntityType.CREEPER
                    : this.entity instanceof Skeleton ? EntityType.SKELETON : EntityType.ZOMBIE;
                case "getAttribute" -> this.attribute(((org.bukkit.Keyed) args[0]).getKey().getKey());
                case "getPassengers", "getActivePotionEffects", "getMetadata" -> List.of();
                case "getTrackedBy" -> java.util.Set.of();
                case "getInventory" -> this.inventory();
                case "getEquipment" -> this.equipment();
                case "getPathfinder" -> this.pathfinder();
                case "attack", "lookAt", "setRotation", "setJumping", "swingMainHand", "knockback", "heal", "addPotionEffect", "leaveVehicle" -> {
                    this.note(method, args);
                    if (method.equals("attack")) CombatScenarioTest.this.bite(this, (LivingEntity) args[0]);
                    if (method.equals("heal")) this.health = Math.min(this.maxHealth, this.health + ((Number) args[0]).doubleValue());
                    if (method.equals("setJumping") && (boolean) args[0]) this.velocity.setY(0.42);
                    yield false;
                }
                case "teleport" -> {
                    this.at = ((Location) args[0]).clone();
                    this.note(method, this.at);
                    yield true;
                }
                default -> UNSET;
            };
        }

        void note(String method, Object... args) {
            CombatScenarioTest.this.log(this.name, method, args);
        }

        AttributeInstance attribute(String key) {
            double base = switch (key) {
                case "max_health" -> this.maxHealth;
                case "attack_damage" -> this.entity instanceof Wolf ? 4.0 : 3.0;
                case "movement_speed" -> this.entity instanceof Wolf ? 0.3 : 0.23;
                case "entity_interaction_range" -> 3.0;
                case "step_height" -> 0.6;
                case "scale" -> 1.0;
                case "follow_range" -> 32.0;
                default -> 0.0;
            };
            return this.attributes.computeIfAbsent(key, k -> {
                Map<Object, Object> modifiers = new LinkedHashMap<>();
                return proxy(AttributeInstance.class, (name, args) -> switch (name) {
                    case "getValue", "getBaseValue", "getDefaultValue" -> base;
                    case "getModifier" -> modifiers.get(args[0]);
                    case "getModifiers" -> List.copyOf(modifiers.values());
                    case "addModifier", "addTransientModifier" -> {
                        org.bukkit.attribute.AttributeModifier modifier = (org.bukkit.attribute.AttributeModifier) args[0];
                        modifiers.put(modifier.getKey(), modifier);
                        this.note("modifier", k, modifier.getKey(), modifier.getAmount());
                        yield null;
                    }
                    case "removeModifier" -> {
                        Object modifierKey = args[0] instanceof org.bukkit.attribute.AttributeModifier m ? m.getKey() : args[0];
                        if (modifiers.remove(modifierKey) != null) this.note("unmodify", k, modifierKey);
                        yield null;
                    }
                    default -> UNSET;
                });
            });
        }

        ItemStack hand() {
            return item(this.held);
        }

        Object slot(String method) {
            return switch (method) {
                case "getItemInMainHand" -> this.hand();
                case "getItemInOffHand", "getItem", "getHelmet", "getChestplate", "getLeggings", "getBoots" -> item(Material.AIR);
                case "getArmorContents", "getContents", "getStorageContents" -> new ItemStack[0];
                case "firstEmpty" -> 0;
                default -> UNSET;
            };
        }

        PlayerInventory inventory() {
            return proxy(PlayerInventory.class, (name, args) -> this.slot(name));
        }

        EntityEquipment equipment() {
            return proxy(EntityEquipment.class, (name, args) -> this.slot(name));
        }

        Pathfinder pathfinder() {
            return proxy(Pathfinder.class, (name, args) -> switch (name) {
                case "getEntity" -> this.entity;
                case "findPath" -> CombatScenarioTest.this.path(this, args[0] instanceof Entity e ? e.getLocation() : (Location) args[0]);
                case "getCurrentPath" -> this.route.isEmpty() ? null : CombatScenarioTest.this.result(this, this.route);
                case "hasPath" -> !this.route.isEmpty();
                case "stopPathfinding" -> {
                    if (!this.route.isEmpty()) this.note(name);
                    this.route = List.of();
                    yield null;
                }
                case "moveTo" -> {
                    Pathfinder.PathResult path = args[0] instanceof Pathfinder.PathResult given ? given
                        : CombatScenarioTest.this.path(this, args[0] instanceof Entity e ? e.getLocation() : (Location) args[0]);
                    if (path == null || path.getPoints().isEmpty()) yield false;
                    this.route = path instanceof PaperPathfinder.PaperPathResult real ? real.steps() : path.getPoints();
                    this.step = 0;
                    this.routeSpeed = args.length > 1 ? ((Number) args[1]).doubleValue() : 1.0;
                    this.note(name, this.route.getLast(), args.length > 1 ? args[1] : 1.0);
                    yield true;
                }
                default -> UNSET;
            });
        }

        void walk(double speed) {
            Location before = this.at.clone();
            if (!this.route.isEmpty() && !this.sitting) {
                Location next = this.route.get(this.step);
                Vector gap = next.toVector().subtract(this.at.toVector());
                double distance = gap.length();
                if (distance <= speed) {
                    this.at.set(next.getX(), next.getY(), next.getZ());
                    if (++this.step >= this.route.size()) this.route = List.of();
                } else {
                    this.at.add(gap.multiply(speed / distance));
                }
            }
            this.velocity = this.at.toVector().subtract(before.toVector());
        }

        /**
         * Moves one tick by vanilla's formulas for flat ground and for the surface of deep water. The
         * wolf turns up to 90 degrees, then accelerates the way it faces. Walls stop it.
         */
        void glide(int depthStrider) {
            Location next = this.wanted;
            double pace = this.wantedSpeed;
            this.wanted = null;
            if (!this.route.isEmpty()) {
                next = this.route.get(this.step);
                pace = this.routeSpeed;
                if (Math.hypot(next.getX() - this.at.getX(), next.getZ() - this.at.getZ()) < 0.5 && ++this.step >= this.route.size()) this.route = List.of();
            }

            double dx = next == null ? 0 : next.getX() - this.at.getX(), dz = next == null ? 0 : next.getZ() - this.at.getZ();
            double bonus = 1;
            for (var m : this.attribute("movement_speed").getModifiers())
                if (m.getOperation() != org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER) bonus += m.getAmount();
            double speed = Math.hypot(dx, dz) < 0.02 ? 0 : 0.3 * bonus * pace;
            if (speed > 0) {
                double turn = Math.IEEEremainder(Math.toDegrees(Math.atan2(-dx, dz)) - this.at.getYaw(), 360);
                this.at.setYaw((float) (this.at.getYaw() + Math.clamp(turn, -90, 90)));
            }
            boolean wet = this.in(Material.WATER);
            // Each fixture with physics enabled is floating in deep water.
            // Paper caps the attribute at 1 before halving it off the bed.
            double equipment = depthStrider / 3.0;
            double stroke = wet ? this.attribute("water_movement_efficiency").getModifiers().stream()
                    .mapToDouble(org.bukkit.attribute.AttributeModifier::getAmount).sum() : 0;
            double grip = wet ? Math.clamp(equipment + stroke, 0, 1) * .5 : 1.0;
            // Paper applies .30 × .30 on dry ground, .02 × .30 in water
            // without equipment or a swimming modifier.
            double push = (wet ? 0.02 + (speed - 0.02) * grip : speed) * speed;
            double yaw = Math.toRadians(this.at.getYaw());
            double vx = this.velocity.getX() - Math.sin(yaw) * push, vz = this.velocity.getZ() + Math.cos(yaw) * push;
            int y = 64;
            if (solid(CombatScenarioTest.this.type((int) Math.floor(this.at.getX() + vx + Math.signum(vx) * 0.3), y, this.at.getBlockZ()))) vx = 0;
            if (solid(CombatScenarioTest.this.type(this.at.getBlockX(), y, (int) Math.floor(this.at.getZ() + vz + Math.signum(vz) * 0.3)))) vz = 0;
            this.at.add(vx, 0, vz);
            this.at.setY(CombatScenarioTest.this.type(this.at.getBlockX(), 63, this.at.getBlockZ()) == Material.WATER ? 63.4 : 64);
            double drag = wet ? 0.8 + (0.546 - 0.8) * grip : 0.546;
            this.velocity = new Vector(vx * drag, 0, vz * drag);
        }
    }

    private static ItemStack item(Material type) {
        return new ItemStack() {
            @Override public Material getType() { return type; }
            @Override public int getAmount() { return type == Material.AIR ? 0 : 1; }
            @Override public boolean isEmpty() { return type == Material.AIR; }
            @Override public int getEnchantmentLevel(org.bukkit.enchantments.Enchantment e) { return 0; }
            @Override public boolean containsEnchantment(org.bukkit.enchantments.Enchantment e) { return false; }
            @Override public boolean hasItemMeta() { return false; }
            @Override public boolean hasData(io.papermc.paper.datacomponent.DataComponentType type) { return false; }
            @Override public <T> T getData(io.papermc.paper.datacomponent.DataComponentType.Valued<T> type) { return null; }
        };
    }

    private boolean clear(Location from, Location to) {
        int steps = (int) Math.ceil(from.distance(to) * 2);
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            if (solid(this.type(
                (int) Math.floor(from.getX() + (to.getX() - from.getX()) * t),
                (int) Math.floor(from.getY() + 0.6 + (to.getY() - from.getY()) * t),
                (int) Math.floor(from.getZ() + (to.getZ() - from.getZ()) * t)))) {
                return false;
            }
        }
        return true;
    }

    /** Straight line in one-block steps that ends before the first wall. */
    /** 0 = no way, 1 = dry ground, 2 = the surface of water. */
    private int ground(int x, int z) {
        Location feet = new Location(this.world, x + 0.5, 64, z + 0.5);
        if (solid(this.typeAt(feet))) return 0;
        Material floor = this.typeAt(feet.subtract(0, 1, 0));
        return floor == Material.WATER ? 2 : solid(floor) ? 1 : 0;
    }

    /** The cheapest way over the cells of this flat world, with vanilla's rules for corners and its dislike of water. */
    private Pathfinder.PathResult search(Actor actor, Location to) {
        record Cell(int x, int z) {
        }
        record Open(Cell cell, double cost, double total) {
        }
        Cell start = new Cell(actor.at.getBlockX(), actor.at.getBlockZ()), goal = new Cell(to.getBlockX(), to.getBlockZ());
        Map<Cell, Cell> parent = new HashMap<>();
        Map<Cell, Double> costs = new HashMap<>(Map.of(start, 0.0));
        java.util.PriorityQueue<Open> open = new java.util.PriorityQueue<>((a, b) -> Double.compare(a.total, b.total));
        open.add(new Open(start, 0, 0));
        Cell best = start;
        double nearest = Math.hypot(goal.x - start.x, goal.z - start.z);
        for (int visited = 0; visited < 800 && !open.isEmpty() && !best.equals(goal); visited++) {
            Open next = open.poll();
            if (next.cost > costs.get(next.cell)) continue;
            double left = Math.hypot(goal.x - next.cell.x, goal.z - next.cell.z);
            if (left < nearest) {
                nearest = left;
                best = next.cell;
            }
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                Cell cell = new Cell(next.cell.x + dx, next.cell.z + dz);
                int type = dx == 0 && dz == 0 ? 0 : this.ground(cell.x, cell.z);
                if (type == 0 || dx != 0 && dz != 0 && (this.ground(cell.x, next.cell.z) == 0 || this.ground(next.cell.x, cell.z) == 0)) continue;
                double cost = next.cost + Math.hypot(dx, dz) + (type == 2 ? 8 : 0);
                if (cost >= costs.getOrDefault(cell, Double.MAX_VALUE)) continue;
                costs.put(cell, cost);
                parent.put(cell, next.cell);
                open.add(new Open(cell, cost, cost + Math.hypot(goal.x - cell.x, goal.z - cell.z)));
            }
        }
        List<Location> points = new ArrayList<>();
        for (Cell cell = best; cell != null; cell = parent.get(cell)) points.addFirst(new Location(this.world, cell.x + 0.5, 64, cell.z + 0.5));
        // A mob does not turn back to the middle of the cell it stands in.
        if (points.size() > 1) points.removeFirst();
        return this.result(actor, points, best.equals(goal));
    }

    private Pathfinder.PathResult path(Actor actor, Location to) {
        if (this.physics) return this.search(actor, to);
        List<Location> points = new ArrayList<>();
        Location from = actor.at;
        int steps = Math.min(48, Math.max(1, (int) Math.ceil(from.distance(to))));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Location point = new Location(this.world, from.getX() + (to.getX() - from.getX()) * t, 64, from.getZ() + (to.getZ() - from.getZ()) * t);
            if (solid(this.typeAt(point))) {
                point.setY(65);
                if (solid(this.typeAt(point))) break;
            }
            points.add(point);
        }
        return points.isEmpty() ? null : this.result(actor, points, points.size() == steps);
    }

    private Pathfinder.PathResult result(Actor actor, List<Location> points) {
        return this.result(actor, points, true);
    }

    private Pathfinder.PathResult result(Actor actor, List<Location> points, boolean reaches) {
        if (this.physics) return new PaperPathfinder.PaperPathResult(points, points == actor.route ? actor.step : 0, reaches);
        return proxy(Pathfinder.PathResult.class, (name, args) -> switch (name) {
            case "getPoints" -> points;
            case "getNextPointIndex" -> points == actor.route ? actor.step : 0;
            case "getNextPoint" -> points.get(points == actor.route ? actor.step : 0).clone();
            case "getFinalPoint" -> points.getLast().clone();
            case "canReachFinalPoint" -> reaches;
            default -> UNSET;
        });
    }

    // ---- fight -------------------------------------------------------------------------------

    private Method landed;
    private Object listener;

    private void bite(Actor from, LivingEntity victim) {
        this.damage(from, this.actors.get(victim.getUniqueId()), 4.0);
    }

    void damage(Actor from, Actor to, double amount) {
        if (to == null || to.dead || from.dead) return;
        this.log(from.name, "hits", to.name, amount);
        try {
            this.landed.invoke(this.listener, new EntityDamageByEntityEvent(
                from.entity, to.entity, DamageCause.ENTITY_ATTACK, proxy(DamageSource.class, (name, args) -> UNSET), amount));
        } catch (ReflectiveOperationException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            this.log(from.name, "landed-error", cause.getClass().getSimpleName());
            FAILURES.putIfAbsent(where(cause), cause);
        }
        to.health -= amount;
        if (to.health <= 0) {
            if (to.entity instanceof Wolf || to.entity instanceof Player) to.health = to.maxHealth;
            else to.dead = true;
        }
    }

    static final Map<String, Throwable> FAILURES = new LinkedHashMap<>();

    private static String where(Throwable cause) {
        for (StackTraceElement frame : cause.getStackTrace()) {
            if (frame.getClassName().startsWith("dev.trailfang.") && !frame.getClassName().contains("Test")) {
                return cause.getClass().getSimpleName() + " in " + frame.getFileName() + "#" + frame.getMethodName();
            }
        }
        return cause.toString();
    }

    private void guarded(Actor actor, String phase, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError ex) {
            this.log(actor.name, phase + "-error", ex.getClass().getSimpleName());
            FAILURES.putIfAbsent(where(ex), ex);
        }
    }

    static FileConfiguration emptyConfig() {
        return new FileConfiguration() {
            @Override public String saveToString() { return ""; }
            @Override public void loadFromString(String contents) {}
        };
    }

    /** Builds a plugin instance without a server. */
    TrailFang boot(FileConfiguration config) throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        for (String map : List.of("digging", "shafts", "sitIntents", "lastInteractTick", "lastToggleTick")) set(app, map, new HashMap<>());
        set(app, "pluginMeta", proxy(io.papermc.paper.plugin.configuration.PluginMeta.class, (name, args) -> switch (name) {
            case "namespace" -> "trailfang";
            case "getName" -> "TrailFang";
            default -> UNSET;
        }));
        set(app, "pets", new LinkedHashMap<UUID, Companion>());
        set(app, "failed", new HashSet<UUID>());
        set(app, "hazards", new Hazards(app));
        set(app, "contact", new OwnerContact(app));
        set(app, "columns", new Column(app));
        set(app, "burrows", new Burrow(app));
        set(app, "meshes", new Patient(false));
        set(app, "boldMeshes", new Patient(true));
        set(app, "lookout", new WolfCare.Lookout());
        for (String key : List.of("swordKey", "foodKey", "bagKey", "grudgeKey", "waryKey", "sitHomeKey", "dummyKey", "lockKey", "quietKey", "burnKey")) {
            set(app, key, new NamespacedKey("trailfang", key.toLowerCase(Locale.ROOT)));
        }
        app.cfg = new Settings(config);
        app.terrain = new TerrainMaps();
        DummyOwner dummies = OBJENESIS.newInstance(DummyOwner.class);
        set(dummies, "bots", new LinkedHashMap<>());
        set(dummies, "app", app);
        app.dummies = dummies;
        app.armor = OBJENESIS.newInstance(Armor.class);
        app.roster = OBJENESIS.newInstance(Roster.class);
        for (Field field : Roster.class.getDeclaredFields()) {
            if (field.getType() == Map.class) set(app.roster, field.getName(), new HashMap<>());
        }
        set(app.roster, "app", app);
        app.visuals = OBJENESIS.newInstance(Visuals.class);
        set(app.visuals, "dirty", new LinkedHashSet<Companion>());
        app.forage = OBJENESIS.newInstance(Forage.class);
        set(app.forage, "app", app);
        set(app.forage, "items", new HashMap<>());
        app.combat = new Combat(app);
        this.listener = combatListener(app);
        this.landed = this.listener.getClass().getDeclaredMethod("landed", EntityDamageByEntityEvent.class);
        this.landed.setAccessible(true);
        app.time = 1000;
        RangedThreat.shots.clear();
        CollisionPlane.applySettings(app.cfg);
        CollisionPlane.clearAll();
        return app;
    }

    /** Finishes every search at once. How far a real one gets depends on the clock. */
    private static final class Patient extends HitboxMeshes {
        Patient(boolean bold) {
            super(bold);
        }

        @Override
        boolean available(long start) {
            return true;
        }
    }

    Companion recruit(TrailFang app, Actor wolf) throws Exception {
        Companion pet = new Companion(app, (Wolf) wolf.entity);
        pet.fireResponse = new Fire(pet);
        pet.checkArmor = false;
        set(Pack.state(pet), "random", new Random(wolf.id));
        app.pets.put(wolf.uuid, pet);
        return pet;
    }

    /** One server tick: shared state, then everyone else, then each wolf, then target assignment. */
    void tick(Actor owner, List<Companion> pack, List<Actor> wolves, Runnable others) {
        TrailFang app = this.app;
        app.time++;
        app.paths = app.surfacePlans = 0;
        CollisionPlane.beginTick(app.time);
        app.hazards.tick(app.time);
        app.lookout.reset(app.time);
        app.combat.tick();
        others.run();

        for (int i = 0; i < pack.size(); i++) {
            Companion pet = pack.get(i);
            Actor wolf = wolves.get(i);
            this.guarded(wolf, "tick", pet::tick);
            this.guarded(wolf, "hop", () -> Step.hop(pet));
            this.guarded(wolf, "goal", () -> {
                if (pet.fireResponse.shouldActivate()) pet.fireResponse.tick();
                else if (pet.pvpGoal.shouldActivate()) pet.pvpGoal.tick();
                else if (pet.goal.shouldActivate()) pet.goal.tick();
            });
        }

        app.terrain.tick(app.time);
        this.guarded(owner, "assign", () -> app.combat.assign((Player) owner.entity, new ArrayList<>(pack), !app.combat.takeRequests().isEmpty()));
        PursuitPolicy.afterTick(app);
    }

    private String play(List<String> options) throws Exception {
        FileConfiguration config = emptyConfig();
        if (options.contains("--old-entry") || options.contains("--legacy-ward")) config.set("combat.melee-entry", false);
        if (options.contains("--legacy-ward") || options.contains("--linear")) config.set("combat.ward-trajectory", "linear");
        if (options.contains("--legacy-ward") || options.contains("--legacy-intent")) config.set("combat.ward-intent", false);
        if (options.contains("--legacy-ward") || options.contains("--no-pack-ward")) config.set("combat.ward-cooperation", false);
        if (options.contains("--legacy-ward") || options.contains("--no-pack-ward") || options.contains("--no-ward-turns")) {
            config.set("combat.ward-shield-release", false);
            config.set("combat.ward-rush", false);
        }
        TrailFang app = this.boot(config);
        for (int i = this.random.nextInt(5) * 3; i > 0; i--) {
            int x = this.random.nextInt(-14, 15), z = this.random.nextInt(-14, 15);
            Material type = switch (this.random.nextInt(4)) {
                case 0 -> Material.WATER;
                case 1 -> Material.LAVA;
                default -> Material.STONE;
            };
            int size = type == Material.WATER ? 5 : 1;
            for (int dx = 0; dx < size; dx++) for (int dz = 0; dz < size; dz++) this.blocks.put(cell(x + dx, 64, z + dz), type);
            if (type == Material.STONE && this.random.nextBoolean()) this.blocks.put(cell(x, 65, z), type);
        }

        Actor owner = new Actor(Player.class, "owner", 0.5, 0.5, 20);
        if (this.random.nextInt(4) == 0) owner.health = 5;
        List<Actor> players = new ArrayList<>(List.of(owner));
        List<Actor> mobs = new ArrayList<>();
        List<Actor> wolves = new ArrayList<>();
        for (int i = this.random.nextInt(3); i > 0; i--) {
            Actor foe = this.spawn(Player.class, "foe", 20);
            foe.held = this.random.nextInt(3) == 0 ? Material.BOW : Material.IRON_SWORD;
            foe.blocking = this.random.nextInt(3) == 0;
            players.add(foe);
        }
        for (int i = this.random.nextInt(6); i > 0; i--) {
            int kind = this.random.nextInt(6);
            Actor mob = kind == 0 ? this.spawn(Creeper.class, "creeper", 20)
                : kind < 3 ? this.spawn(Skeleton.class, "skeleton", 20) : this.spawn(Zombie.class, "zombie", 20);
            if (mob.entity instanceof Skeleton) mob.held = Material.BOW;
            mobs.add(mob);
        }
        for (int i = 1 + this.random.nextInt(5); i > 0; i--) {
            Actor wolf = this.spawn(Wolf.class, "wolf", 40);
            wolf.owner = owner.uuid;
            wolf.health = 40 - this.random.nextInt(4) * 9;
            if (this.random.nextInt(8) == 0) wolf.fire = 100;
            wolves.add(wolf);
        }

        this.app = app;
        List<Companion> pack = new ArrayList<>();
        for (Actor wolf : wolves) {
            Companion pet = this.recruit(app, wolf);
            if (this.random.nextInt(7) == 0) pet.setSitHome(wolf.at.clone());
            for (Actor player : players) if (player != owner && this.random.nextInt(3) > 0) pet.makeHostile(player.uuid);
            pack.add(pet);
        }

        for (int tick = 0; tick < TICKS; tick++) {
            this.tick(owner, pack, wolves, () -> this.crowd(owner, players, mobs, wolves));
            for (int i = 0; i < pack.size(); i++) {
                Actor wolf = wolves.get(i);
                Companion pet = pack.get(i);
                wolf.walk(0.32);
                if (wolf.fire > 0) wolf.fire--;
                this.log(wolf.name, "state", wolf.at, wolf.health, pet.focus, pet.retreating, pet.restricted, pet.guardDuty, pet.urgent, pet.counter,
                    pet.escape, pet.kite, pet.nextAttack, pet.protectUntil, pet.escortUntil);
            }
        }
        return this.trace.toString();
    }

    private Actor spawn(Class<? extends LivingEntity> type, String name, double health) {
        double angle = this.random.nextDouble() * Math.PI * 2;
        double distance = type == Wolf.class ? 2 + this.random.nextDouble() * 6 : 3 + this.random.nextDouble() * 14;
        return new Actor(type, name, 0.5 + Math.cos(angle) * distance, 0.5 + Math.sin(angle) * distance, health);
    }

    /** Moves everyone who is not a wolf and lets them hit whatever they reach. */
    private void crowd(Actor owner, List<Actor> players, List<Actor> mobs, List<Actor> wolves) {
        for (Actor player : players) {
            if (this.random.nextInt(12) == 0) {
                player.at.setYaw(this.random.nextFloat() * 360);
                player.sprinting = this.random.nextBoolean();
                player.route = List.of(new Location(this.world, this.random.nextInt(-10, 11) + 0.5, 64, this.random.nextInt(-10, 11) + 0.5));
                player.step = 0;
            }
            if (this.random.nextInt(25) == 0) player.blocking = !player.blocking && player != owner;
            player.walk(player.sprinting ? 0.28 : 0.2);
            if (player.held == Material.BOW && this.random.nextInt(20) == 0) {
                RangedThreat.shots.add(player.uuid);
                this.app.hazards.notePlayerShot(player.uuid, this.app.time);
            }
            if (this.random.nextInt(10) == 0) {
                Actor victim = player == owner
                    ? closest(player, mobs, players)
                    : closest(player, wolves, players);
                if (victim != null) this.damage(player, victim, 3.0);
            }
        }
        for (Actor mob : mobs) {
            if (mob.dead) continue;
            if (mob.target == null || this.random.nextInt(40) == 0) {
                int pick = this.random.nextInt(3);
                mob.target = pick == 0 ? null : pick == 1 ? owner.entity : wolves.get(this.random.nextInt(wolves.size())).entity;
                if (mob.target != null) this.app.combat.urgency.track((org.bukkit.entity.Mob) mob.entity, mob.target);
            }
            if (mob.target == null) continue;
            Actor victim = this.actors.get(mob.target.getUniqueId());
            mob.route = List.of(victim.at.clone());
            mob.step = 0;
            if (mob.at.distanceSquared(victim.at) > 2.2) mob.walk(0.16);
            else if (mob.entity instanceof Creeper) mob.fuse = Math.min(28, mob.fuse + 1);
            else if (this.random.nextInt(15) == 0) this.damage(mob, victim, 3.0);
        }
    }

    @SafeVarargs
    private static Actor closest(Actor from, List<Actor>... groups) {
        Actor best = null;
        for (List<Actor> group : groups) {
            for (Actor actor : group) {
                if (actor != from && !actor.dead && actor.at.distanceSquared(from.at) < 12
                    && (best == null || actor.at.distanceSquared(from.at) < best.at.distanceSquared(from.at))) {
                    best = actor;
                }
            }
        }
        return best;
    }

    /** Uses reflection because the listener lived in Combat itself up to 3.36.0. */
    private static Object combatListener(TrailFang app) throws ReflectiveOperationException {
        try {
            Class<?> type = Class.forName("dev.trailfang.CombatEvents");
            var constructor = type.getDeclaredConstructor(TrailFang.class, Combat.class);
            constructor.setAccessible(true);
            return constructor.newInstance(app, app.combat);
        } catch (ClassNotFoundException old) {
            return app.combat;
        }
    }

    static void installServer(CombatScenarioTest game) throws ReflectiveOperationException {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, proxy(Server.class, (name, args) -> switch (name) {
            case "getPlayer" -> {
                Actor actor = game.actors.get(args[0]);
                yield actor != null && actor.entity instanceof Player ? actor.entity : null;
            }
            case "getEntity" -> {
                Actor actor = game.actors.get(args[0]);
                yield actor == null || actor.dead ? null : actor.entity;
            }
            case "getOnlinePlayers" -> game.world.getPlayers();
            case "getWorlds" -> List.of(game.world);
            case "getWorld" -> game.world;
            case "getScheduler" -> proxy(org.bukkit.scheduler.BukkitScheduler.class, (task, given) -> UNSET);
            case "getPluginManager" -> proxy(org.bukkit.plugin.PluginManager.class, (task, given) -> UNSET);
            default -> UNSET;
        }));
    }

    public static void main(String[] args) throws Exception {
        List<String> options = List.of(args);
        Path dump = options.contains("--dump") ? Path.of(options.get(options.indexOf("--dump") + 1)) : null;
        boolean oldWard = options.contains("--legacy-ward");
        if (dump == null && (options.contains("--linear") || options.contains("--legacy-intent")))
            throw new IllegalArgumentException("Partial ablations require --dump DIR");
        if ((oldWard || options.contains("--old-entry") || options.contains("--no-pack-ward") || options.contains("--no-ward-turns"))
                && options.contains("--update")) throw new IllegalArgumentException("The earlier references are frozen");
        Field seed = Thread.class.getDeclaredField("threadLocalRandomSeed");
        seed.setAccessible(true);
        TreeMap<String, Integer> actions = new TreeMap<>();
        List<String> digests = new ArrayList<>();
        for (int i = 0; i < SCENARIOS; i++) {
            ThreadLocalRandom.current();
            seed.setLong(Thread.currentThread(), 42L + i);
            CombatScenarioTest game = new CombatScenarioTest(i, actions);
            installServer(game);
            String trace = game.play(options);
            if (dump != null) Files.writeString(Files.createDirectories(dump).resolve(i + ".txt"), trace);
            digests.add(i + " " + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.getBytes("UTF-8")), 0, 8));
        }
        System.out.println("Recorded actions: " + actions);
        FAILURES.forEach((where, cause) -> {
            System.out.println("Error during simulation: " + where + ": " + cause.getMessage());
            if (options.contains("--stack")) cause.printStackTrace(System.out);
        });
        if (!FAILURES.isEmpty()) throw new AssertionError("Simulation errors in " + FAILURES.keySet());
        if (dump != null) return;
        if (options.contains("--update")) {
            Files.createDirectories(GOLDEN.getParent());
            Files.write(GOLDEN, digests);
            System.out.println("Updated " + GOLDEN);
            return;
        }
        // Earlier baselines predate the ground melee approach.
        Path reference = oldWard ? GOLDEN.resolveSibling("combat-golden-3.80.0-legacy-ward.txt")
            : options.contains("--old-entry") ? GOLDEN.resolveSibling("combat-golden-3.81.0.txt") : GOLDEN;
        List<String> expected = Files.readAllLines(reference);
        List<String> changed = new ArrayList<>();
        for (int i = 0; i < digests.size(); i++) {
            if (i >= expected.size() || !digests.get(i).equals(expected.get(i))) changed.add(digests.get(i).split(" ")[0]);
        }
        if (!changed.isEmpty() || expected.size() != digests.size()) {
            throw new AssertionError("FAILED: wolf decisions changed in fights " + changed
                + ". Use --dump DIR to review the traces before updating a reference.");
        }
        System.out.println("[PASS] " + digests.size() + " simulated fights match the recorded decisions");
    }
}
