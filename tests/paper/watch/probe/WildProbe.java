package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Cow;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Guards that hunt and raise pups without their owner (personality.wild). Every scene has a place of its own along z on the flat world.
 * -Dwild=false runs the same scenes with the setting off, where nothing may happen.
 */
public final class WildProbe extends JavaPlugin implements org.bukkit.event.Listener {
    private static final java.util.Set<UUID> DEAD = new java.util.HashSet<>();
    private static final int Y = -60, START = 100, GAP = 160, END = START + 3400;
    private static final boolean ON = !"false".equals(System.getProperty("wild"));
    private final List<Lane> lanes = new ArrayList<>();
    private World world;
    private Fake somebody;
    private int tick, most;

    private static final String GEAR = System.getProperty("gear");
    private static final int MOST = Integer.getInteger("most", 5);

    /** HUNT: a hungry team and animals, some of which belong to somebody. ENEMY: an enemy comes while they hunt. LOSS: one of three is killed.
     * OWNER: one of three is killed by its owner. AWAY: a hungry team where no chunk is kept loaded by anybody else.
     * GATHER: food and other things lie about, some of it next to a player, some out of reach.
     * FLEE: an enemy that they cannot beat kills one of four, hunts the others, finds them once and then waits at their posts. */
    private enum Kind { HUNT, ENEMY, LOSS, OWNER, AWAY, FLEE, GATHER }

    private static final class Lane {
        final Kind kind;
        final double z;
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> seats = new ArrayList<>();
        final List<Animals> prey = new ArrayList<>(), others = new ArrayList<>();
        final UUID owner;
        Fake foe;
        Wolf pup;
        int out, hunters, sent = -1, foeAt = -1, deadAtFoe, chased, born = -1, grown = -1, pups;
        String lastTargets = "";
        long food;

        Lane(Kind kind, double z) { this.kind = kind; this.z = z; this.owner = new UUID(9, (long) z); }
        long dead() { return this.prey.stream().filter(a -> DEAD.contains(a.getUniqueId())).count(); }
    }

    @Override public void onLoad() {
        Config.write("personality.wild.enabled", ON, "personality.wild.hunt-range", 24, "personality.wild.max-loaded-chunks", 25, "personality.wild.max-pack", MOST);
    }

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 100));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    @org.bukkit.event.EventHandler public void death(org.bukkit.event.entity.EntityDeathEvent e) { DEAD.add(e.getEntity().getUniqueId()); }

    private void step() {
        try {
            if (++this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setDifficulty(Difficulty.EASY);
                this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                for (String kind : System.getProperty("kinds", "HUNT,ENEMY,LOSS,OWNER,AWAY").split(",")) this.ground(Kind.valueOf(kind));
                // The server sleeps without a player.
                this.somebody = new Fake(new UUID(6, 1), "Somebody", this.world, 3000, Y, 0);
            }
            if (this.tick == 40) for (Lane l : this.lanes) this.build(l);
            this.somebody.tick();
            if (this.tick >= START) for (Lane l : this.lanes) this.play(l, this.tick - START);
            this.most = Math.max(this.most, this.chunks());
            if (this.tick == END) this.report();
        } catch (Throwable e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void ground(Kind kind) {
        Lane l = new Lane(kind, this.lanes.size() * GAP + 8.5);
        this.lanes.add(l);
        this.tickets(l, true);
    }

    private void tickets(Lane l, boolean on) {
        int k = (int) l.z >> 4;
        int wide = l.kind == Kind.FLEE ? 11 : 4;
        for (int x = -wide; x <= wide; x++) for (int z = k - wide; z <= k + wide; z++)
            if (on) this.world.getChunkAt(x, z).addPluginChunkTicket(this); else this.world.removePluginChunkTicket(x, z, this);
    }

    private <T extends Animals> T animal(Lane l, Class<T> type, double x, double z, Consumer<T> how) {
        return this.world.spawn(new Location(this.world, x, Y, l.z + z), type, a -> { a.setAdult(); how.accept(a); });
    }

    private void build(Lane l) throws Exception {
        for (LivingEntity e : this.world.getNearbyLivingEntities(new Location(this.world, 0, Y, l.z), 80)) if (e instanceof Animals) e.remove();
        int count = l.kind == Kind.HUNT || l.kind == Kind.FLEE ? 4 : 3;
        for (int i = 0; i < count; i++) {
            Location seat = new Location(this.world, .5 + 2 * (i % 2), Y, l.z + 2 * (i / 2), -90, 0);
            l.seats.add(seat);
            l.wolves.add(this.world.spawn(seat, Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(Bukkit.getOfflinePlayer(l.owner));
                w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
                w.setSitting(true);
                w.getPersistentDataContainer().set(new NamespacedKey("trailfang", "sit_level"), PersistentDataType.INTEGER, 2);
            }));
        }
        if (l.kind == Kind.GATHER) {
            this.scatter(l);
            return;
        }
        if (l.kind == Kind.LOSS || l.kind == Kind.OWNER || l.kind == Kind.FLEE) return;
        for (int i = 0; i < 6; i++) l.prey.add(this.animal(l, Cow.class, l.kind == Kind.HUNT ? -12 : 17, i * 2 - 6, a -> {
            if (l.kind == Kind.HUNT && Boolean.getBoolean("fixedHerd"))
                a.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
        }));
        if (l.kind != Kind.HUNT) return;
        // A pen with two cows, closer than all the others.
        for (int x = 6; x <= 10; x++) for (int z = -10; z <= -6; z++) if (x == 6 || x == 10 || z == -10 || z == -6)
            this.world.getBlockAt(x, Y, (int) Math.floor(l.z) + z).setType(Material.OAK_FENCE);
        for (int i = 0; i < 3; i++) l.others.add(this.animal(l, Cow.class, 8.5, -8, a -> {}));
        for (int i = 0; i < 3; i++) l.others.add(this.animal(l, Cow.class, 7 + i, 7, a -> a.customName(net.kyori.adventure.text.Component.text("Bessie"))));
        for (int i = 0; i < 3; i++) l.others.add(this.animal(l, Cow.class, 7 + i, 9, a -> a.setBaby()));
        for (int i = 0; i < 3; i++) l.others.add(this.animal(l, Sheep.class, 7 + i, 11, a -> a.setColor(DyeColor.RED)));
        var post = this.world.getBlockAt(4, Y, (int) Math.floor(l.z) - 4);
        post.setType(Material.OAK_FENCE);
        LeashHitch knot = this.world.spawn(post.getLocation(), LeashHitch.class);
        for (int i = 0; i < 3; i++) {
            Cow c = this.animal(l, Cow.class, 5, -3, a -> {});
            if (!c.setLeashHolder(knot)) throw new IllegalStateException("no leash");
            l.others.add(c);
        }
    }

    /** What may be taken, and what has to stay. */
    private final List<org.bukkit.entity.Item> meals = new ArrayList<>(), left = new ArrayList<>();
    private int gathered = -1;

    private org.bukkit.entity.Item drop(Lane l, Material m, int n, double x, double z, double y, boolean take) {
        var item = this.world.dropItem(new Location(this.world, x, Y + y, l.z + z), new ItemStack(m, n), i -> { i.setVelocity(new org.bukkit.util.Vector()); i.setUnlimitedLifetime(true); i.setPickupDelay(0); });
        (take ? this.meals : this.left).add(item);
        return item;
    }

    private void scatter(Lane l) throws Exception {
        this.drop(l, Material.BEEF, 5, 9, 3, 0, true);
        this.drop(l, Material.COOKED_CHICKEN, 3, -14, -8, 0, true);
        this.drop(l, Material.PORKCHOP, 1, 24, 10, 0, true);
        this.drop(l, Material.ROTTEN_FLESH, 4, 12, -12, 0, true);
        // Not food, next to a player, on a pillar, behind a wall, in lava, too far away, of somebody else.
        this.drop(l, Material.BREAD, 5, 5, 5, 0, false);
        this.drop(l, Material.DIAMOND, 5, 5, 6, 0, false);
        this.drop(l, Material.BEEF, 5, -17, 9, 0, false);
        l.foe = new Fake(new UUID(8, 3), "Guest", this.world, -19, Y, l.z + 9);
        for (int y = 0; y < 5; y++) this.world.getBlockAt(16, Y + y, (int) Math.floor(l.z) + 4).setType(Material.STONE);
        this.drop(l, Material.BEEF, 5, 16.5, 4, 5, false);
        for (int x = 15; x <= 19; x++) for (int z = -5; z <= -1; z++) if (x == 15 || x == 19 || z == -5 || z == -1) for (int y = 0; y < 3; y++) this.world.getBlockAt(x, Y + y, (int) Math.floor(l.z) + z).setType(Material.STONE);
        this.drop(l, Material.BEEF, 5, 17.5, -3, 0, false);
        this.drop(l, Material.BEEF, 5, 45, 0, 0, false);
        this.drop(l, Material.BEEF, 5, 6, -6, 0, false).setOwner(new UUID(8, 4));
    }

    // -------------------------------------------------------------- TrailFang from inside

    private static Object field(Object of, String name) throws Exception {
        var f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private static Object app() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }

    private static Object companion(Wolf w) throws Exception { return ((Map<?, ?>) field(app(), "pets")).get(w.getUniqueId()); }

    private int chunks() throws Exception {
        return this.world.getPluginChunkTickets().getOrDefault(app(), List.of()).size();
    }

    private static int food(Wolf w) throws Exception {
        Object bag = field(companion(w), "bag");
        var count = bag.getClass().getDeclaredMethod("count");
        count.setAccessible(true);
        return (int) count.invoke(bag);
    }

    private String secrets(Wolf w) throws Exception {
        Object c = companion(w), row = c == null ? null : field(c, "exile"), errand = c == null ? null : field(c, "errand");
        return (row == null ? "" : " hides, needs " + field(row, "need")) + (errand == null || field(errand, "place") == null ? "" : " to " + ((Location) field(errand, "place")).toVector()) + (w.isDead() ? " dead" : "") + (w.isAdult() ? "" : " pup") + " hp " + Math.round(w.getHealth());
    }

    private static void feed(Wolf w, int beef) throws Exception {
        Object bag = field(companion(w), "bag");
        var accept = bag.getClass().getDeclaredMethod("accept", ItemStack.class, boolean.class);
        accept.setAccessible(true);
        accept.invoke(bag, new ItemStack(Material.BEEF, beef), false);
    }

    private static void hostile(Wolf w, Fake f) throws Exception {
        Object c = companion(w);
        var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
        foe.setAccessible(true);
        foe.invoke(c, f.bukkit.getUniqueId());
    }

    // -------------------------------------------------------------- scenes

    private void play(Lane l, int t) throws Exception {
        int out = 0;
        for (Wolf w : l.wolves) if (w.isValid() && !w.isSitting()) out++;
        if (l.foeAt < 0) l.out = Math.max(l.out, out);
        if (out > 0 && l.sent < 0) l.sent = t;
        switch (l.kind) {
            case HUNT -> { }
            case GATHER -> {
                l.foe.tick();
                if (this.gathered < 0 && this.meals.stream().noneMatch(org.bukkit.entity.Item::isValid)) this.gathered = t;
            }
            case AWAY -> {
                // From now on nobody else keeps these chunks.
                if (t == 0) this.tickets(l, false);
            }
            case ENEMY -> {
                if (l.foeAt < 0 && l.sent >= 0 && t == l.sent + 40) {
                    l.foeAt = t;
                    l.deadAtFoe = (int) l.dead();
                    l.foe = new Fake(new UUID(8, 1), "Foe", this.world, -10, Y, l.z);
                    for (Wolf w : l.wolves) hostile(w, l.foe);
                }
                if (l.foe != null) {
                    l.foe.place(-10, Y, l.z, true);
                    l.foe.bukkit.setHealth(20);
                    l.foe.tick();
                    for (Wolf w : l.wolves) if (w.getTarget() == l.foe.bukkit) { l.chased++; break; }
                }
            }
            case FLEE -> this.flee(l, t);
            case LOSS, OWNER -> {
                if (t == 0) for (Wolf w : l.wolves) feed(w, 8);
                if (t == 20) {
                    if (l.kind == Kind.OWNER) {
                        l.foe = new Fake(l.owner, "Owner", this.world, -4, Y, l.z);
                        l.foe.bukkit.setSneaking(true);
                        l.wolves.getFirst().damage(1000, l.foe.bukkit);
                    } else l.wolves.getFirst().damage(1000);
                }
                // They would pick up what was in its bag. This is about pups.
                if (t == 21) for (var item : this.world.getNearbyEntitiesByType(org.bukkit.entity.Item.class, l.seats.getFirst(), 12)) item.remove();
                if (t == 60 && l.foe != null) l.foe.bukkit.kick();
                for (Wolf w : this.world.getNearbyEntitiesByType(Wolf.class, l.seats.getFirst(), 24)) {
                    if (l.wolves.contains(w) || w == l.pup) continue;
                    l.pups++;
                    l.pup = w;
                    l.born = t;
                    l.food = food(l.wolves.get(1)) + food(l.wolves.get(2));
                }
                if (l.born >= 0 && t == l.born + 600) { l.pup.setAdult(); l.grown = t; }
            }
        }
        if (l.kind == Kind.HUNT && Boolean.getBoolean("herd")) trackHunt(l, t, out);
        if (Boolean.getBoolean("trace") && t % 20 == 0) for (Wolf w : l.wolves) if (w.isValid()) this.getLogger().info(String.format(Locale.ROOT, "note %s %d wolf %.1f %.1f %s %s food %d chunks %d %s",
            l.kind, t, w.getX(), w.getZ() - l.z, w.isSitting() ? "sits" : "up", w.getTarget() == null ? "-" : w.getTarget().getName(), food(w), this.chunks(),
            Bukkit.getMobGoals().getRunningGoals(w).stream().map(g -> g.getKey().getNamespacedKey().getKey()).toList() + (w.getPathfinder().hasPath() ? " path" : "") + this.secrets(w)
                + (l.foe == null ? "" : " foe at " + Math.round(l.foe.bukkit.getX()) + " " + Math.round(l.foe.bukkit.getZ() - l.z))));
    }

    private void trackHunt(Lane l, int t, int out) throws Exception {
        int active = 0, walking = 0;
        StringBuilder targets = new StringBuilder();
        for (int i=0; i<l.wolves.size(); i++) {
            Wolf w=l.wolves.get(i);
            if (!w.isValid()) continue;
            var pet=companion(w);
            var task=pet == null ? null : field(pet,"errand");
            if (task != null && Boolean.TRUE.equals(field(task,"hunt"))) {
                active++;
                targets.append(i).append('>').append(l.prey.indexOf(field(task, "to"))).append(' ');
            }
            else if (!w.isSitting() && w.getLocation().distanceSquared(l.seats.get(i))>1) walking++;
        }
        l.hunters = Math.max(l.hunters, active);
        String selected=targets.toString();
        if (!l.lastTargets.equals(selected)) {
            l.lastTargets=selected;
            List<String> nearby=new ArrayList<>();
            Location post=l.seats.getFirst();
            for (Cow a:world.getNearbyEntitiesByType(Cow.class, post, 24, 12, 24)) {
                if (l.prey.contains(a)) nearby.add(l.prey.indexOf(a) + "=" + Math.round(a.getLocation().distance(post)*10)
                    + (a.isDead()?"d":"") + (a.isTicking()?"t":"") + (a.isValid()?"v":""));
            }
            getLogger().info("PICK " + (int)l.z + " " + t + " dead " + l.dead() + " selected " + selected + nearby);
        }
        if (t % 100 == 0 || out > 2 && t % 10 == 0) {
            var remaining = l.prey.stream().filter(Animals::isValid)
                    .map(a -> Math.round(l.seats.stream().mapToDouble(p -> p.distance(a.getLocation())).min().orElseThrow() * 10))
                    .sorted().toList();
            getLogger().info("HERD " + (int)l.z + " " + t + " " + out + " " + l.dead() + " " + remaining
                    + " hunting " + active + " walking " + walking + " peak " + l.hunters);
        }
    }

    /** Hidden: when all were seated far away. Found: when the enemy walked up to them. Moved: when they had hidden again. Back: when all sat at their posts or fought there. */
    private int hidden = -1, found = -1, moved = -1, back = -1, bitten, loud;
    private double nearest = 999;

    private boolean away(Lane l) throws Exception {
        for (Wolf w : l.wolves) if (!w.isDead() && (!w.isSitting() || w.getLocation().distance(l.seats.getFirst()) < 24 || w.getLocation().distance(l.foe.bukkit.getLocation()) < 24)) return false;
        return true;
    }

    private void flee(Lane l, int t) throws Exception {
        if (t == 0) {
            for (Wolf w : l.wolves) feed(w, 16);
            // All that live wear this. Their young do not.
            if (GEAR != null) for (Wolf w : l.wolves) {
                Object armor = field(app(), "armor");
                var create = armor.getClass().getDeclaredMethod("createByKey", String.class);
                create.setAccessible(true);
                w.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY, (ItemStack) create.invoke(armor, GEAR));
            }
            l.foe = new Fake(new UUID(8, 2), "Knight", this.world, -5, Y, l.z);
            var kit = l.foe.bukkit.getInventory();
            var sword = new ItemStack(Material.NETHERITE_SWORD);
            sword.addEnchantment(org.bukkit.enchantments.Enchantment.SHARPNESS, 5);
            kit.setItemInMainHand(sword);
            String metal = System.getProperty("foe", "NETHERITE");
            Material[] plates = {Material.valueOf(metal + "_BOOTS"), Material.valueOf(metal + "_LEGGINGS"), Material.valueOf(metal + "_CHESTPLATE"), Material.valueOf(metal + "_HELMET")};
            ItemStack[] armor = new ItemStack[4];
            for (int i = 0; i < 4; i++) { armor[i] = new ItemStack(plates[i]); armor[i].addEnchantment(org.bukkit.enchantments.Enchantment.PROTECTION, Integer.getInteger("foe-protection", 4)); }
            kit.setArmorContents(armor);
        }
        Location at = l.foe.bukkit.getLocation();
        if (t == 20) for (Wolf w : l.wolves) hostile(w, l.foe);
        if (t == 100) l.wolves.getFirst().damage(1000, l.foe.bukkit);
        for (Wolf w : this.world.getNearbyEntitiesByType(Wolf.class, l.wolves.get(1).getLocation(), 24)) if (!l.wolves.contains(w) && companion(w) != null) {
            l.wolves.add(w);
            l.pups++;
            l.born = t;
        }
        for (Wolf w : l.wolves) if (!w.isDead()) {
            if (this.hidden >= 0 && this.back < 0) {
                if (!w.isSilent() && field(companion(w), "exile") != null) this.loud++;
                // Growing up and being ready again take too long to wait for.
                if (l.born >= 0 && t == l.born + 100) w.setAdult();
                else if (w.isAdult() && w.getAge() > 0) w.setAge(0);
            }
        }
        double x = at.getX(), z = at.getZ();
        if (t > 100 && this.hidden < 0) {
            Wolf prey = l.wolves.stream().filter(w -> !w.isDead()).min(java.util.Comparator.comparingDouble(w -> w.getLocation().distance(at))).orElseThrow();
            double gap = prey.getLocation().distance(at);
            // Runs after them as fast as a player can, for ten seconds.
            if (t < 300 && gap > 1.5) { x += (prey.getX() - x) / gap * .28; z += (prey.getZ() - z) / gap * .28; }
            if (gap < 2.5 && t % 13 == 0) l.foe.bukkit.attack(prey);
            if (t > 160 && this.away(l)) {
                this.hidden = t;
                this.getLogger().info("PROBE ok hidden, wolves needed: " + field(field(companion(l.wolves.get(1)), "exile"), "need"));
            }
        } else if (this.hidden >= 0 && this.found < 0) {
            x = -5; z = l.z;
            if (t == this.hidden + 100) { this.found = t; Location w = l.wolves.get(1).getLocation(); x = w.getX() - 7; z = w.getZ(); }
        } else if (this.found >= 0 && this.moved < 0) {
            if (t > this.found + 100 && this.away(l)) { this.moved = t; this.tickets(l, false); }
        } else if (this.moved >= 0) { x = -5; z = l.z; }
        l.foe.place(x, Y, z, true);
        l.foe.look(l.wolves.get(1).getLocation());
        if (l.foe.bukkit.getHealth() < 20) { if (this.moved >= 0) this.bitten++; l.foe.bukkit.setHealth(20); }
        l.foe.tick();
        if (this.moved >= 0 && this.back < 0) {
            this.nearest = Math.min(this.nearest, l.wolves.stream().filter(w -> !w.isDead()).mapToDouble(w -> w.getLocation().distance(l.seats.getFirst())).min().orElse(999));
            if (l.wolves.stream().filter(w -> !w.isDead()).allMatch(w -> w.getTarget() == l.foe.bukkit)) this.back = t;
        }
    }

    private boolean seated(Lane l) {
        for (int i = 0; i < l.wolves.size(); i++) {
            Wolf w = l.wolves.get(i);
            if (!w.isDead() && (!w.isSitting() || w.getLocation().distance(l.seats.get(i)) > 1)) return false;
        }
        return true;
    }

    private void report() throws Exception {
        for (Lane l : this.lanes) {
            int food = 0;
            // A wolf in a chunk that is not loaded any more keeps its bag.
            for (Wolf w : l.wolves) if (w.isValid()) food += food(w);
            long dead = l.dead(), others = l.others.stream().filter(a -> DEAD.contains(a.getUniqueId())).count();
            boolean loaded = this.world.isChunkLoaded(0, (int) l.z >> 4);
            if (l.kind == Kind.HUNT && dead != 4)
                getLogger().info("Hunt at z " + l.z + ", distance to nearest post for each survivor "
                        + l.prey.stream().filter(Animals::isValid)
                                .map(a -> l.seats.stream().mapToDouble(p -> p.distance(a.getLocation())).min().orElseThrow())
                                .sorted().toList());
            // With the setting off a cow may still push a seated wolf, which then walks back.
            boolean ok = !ON ? dead == 0 && others == 0 && l.pups == 0 && this.seated(l) : switch (l.kind) {
                case GATHER -> this.gathered > 0 && this.left.stream().allMatch(org.bukkit.entity.Item::isValid) && food == 13 && l.out == 1 && this.seated(l);
                case HUNT -> dead == 4 && others == 0 && l.out > 0 && l.out <= 2 && food >= 4 && this.seated(l);
                case ENEMY -> l.foeAt > 0 && dead == l.deadAtFoe && l.chased > 500;
                case LOSS -> l.pups == 1 && l.food == 14 && l.grown > 0 && l.pup.isSitting() && l.pup.getLocation().distance(l.seats.getFirst()) < 1 && this.seated(l);
                case OWNER -> l.wolves.getFirst().isDead() && l.pups == 0 && l.sent < 0;
                // Some of them wander off before it is their turn.
                case AWAY -> dead >= 1 && dead <= 4 && food > 0 && l.sent > 0 && this.seated(l);
                case FLEE -> this.hidden > 0 && this.moved > 0 && this.loud == 0 && this.back > 0 && this.bitten > 0 && l.wolves.stream().filter(w -> !w.isDead()).count() == 5;
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: sent %d, at once %d, killed %d of %d, protected killed %d of %d, food %d, home %s, enemy at %d (killed %d, chased %d), pups %d born %d food then %d at %s, chunk loaded %s",
                ok ? "ok" : "FAIL", l.kind, l.sent, l.out, dead, l.prey.size(), others, l.others.size(), food, this.seated(l), l.foeAt, l.deadAtFoe, l.chased, l.pups, l.born, l.food,
                l.pup == null ? "-" : l.pup.getLocation().toVector() + (l.pup.isSitting() ? " sits" : " up"), loaded));
        }
        if (this.lanes.stream().anyMatch(l -> l.kind == Kind.GATHER)) this.getLogger().info("PROBE " + (this.gathered > 0 ? "ok" : "FAIL") + " gathered " + this.gathered + ", left " + this.left.stream().map(i -> i.isValid() + " " + i.getItemStack().getType() + " " + i.getLocation().getBlockX()).toList());
        if (this.hidden != -1 || this.lanes.stream().anyMatch(l -> l.kind == Kind.FLEE)) this.getLogger().info("PROBE " + (this.hidden > 0 ? "ok" : "FAIL") + " hidden " + this.hidden + ", found " + this.found + ", hidden again " + this.moved + ", back " + this.back
            + ", bites then " + this.bitten + ", heard " + this.loud + ", dead " + this.lanes.getLast().wolves.stream().filter(Wolf::isDead).count() + " of " + this.lanes.getLast().wolves.size());
        boolean limit = ON ? this.most > 0 && this.most <= 25 : this.most == 0;
        this.getLogger().info("PROBE " + (limit ? "ok" : "FAIL") + " chunks: at most " + this.most + ", at the end " + this.chunks());
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
