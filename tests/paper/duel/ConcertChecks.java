package probe;

import io.papermc.paper.event.block.BlockBreakProgressUpdateEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** A pack against one swordsman who watches the nearest wolf, with a turn rate, a reaction delay and changing moods:
 * holding, backing off, walking at a wolf. On flat ground, in a pool and behind pits and cobwebs.
 * Here the swordsman always knows where every wolf is. In "view" scenes, flat ground too, it only knows
 * the wolves that were on its screen a moment ago or have just bitten it, and looks round when it sees none.
 * In the pool and trap scenes the swordsman stays in the bad ground for the first half and then steps out of it.
 * "human" and "dash" follow the recorded duels: such a swordsman sees every wolf a few ticks late, hits what it sees,
 * takes a while to find a wolf that bit it from behind,
 * and keeps out of reach until it sprints in for one blow. In "dash" it does little else.
 * In "magma" and "gap" it stands behind a ring of magma and campfires, or behind a trench too deep to climb out of.
 * In "cliff" there is a long drop three blocks beside it, "isle" is a round rock with the drop all round, and "lava" has
 * pools of it at two sides. "falls" counts the wolves that ended up there. They are put back after a while.
 * With -Dedge=3 the sword has that level of Sweeping Edge.
 * In "marsh", "lake", "webs" and "honey" it never leaves its bad ground: shallow water, deep water, cobwebs with soul sand, honey.
 * With -Dmortal=iron (or diamond, leather, none) the wolves have 40 health and the swordsman wears that armor, heals as
 * the game does and eats when it is left alone. Such a round ends when one side is dead, or after 80 seconds.
 * "best" is netherite with Protection IV and a netherite sword with Sharpness V.
 * In "work" it has come to dig through ore, three seconds for each piece. It turns to the wolves only when one bites or
 * stands in front of it, and goes back to work as soon as they leave it alone.
 * In "door" it stays in a room with one open door, and the wolves come from different distances outside.
 * In "snare" it stands on grass, and whenever it is left alone for a moment it puts up a web or digs a hole two blocks deep.
 * In "rebirth" it has a bed twelve blocks away. Two seconds after each death it sets out from there again in full armor.
 * -Dlength=3200 makes the rounds with real health last longer.
 * In "rescue" one wolf is caught in a web at its feet, with holes and cobwebs between it and the others. */
public final class ConcertChecks extends DuelChecks {
    private static final int COUNT = Integer.getInteger("wolves", 1), LENGTH = System.getProperty("mortal") == null ? 600 : Integer.getInteger("length", 1600), LEAVE = 300, MEMORY = 15;
    private static final double WALK = .2159, SPRINT = .2806;
    /** Ticks by which a client draws the wolves late, without counting the connection. */
    private static final int DRAWN = 3;
    private final Wolf[] wolves = new Wolf[COUNT];
    private final Location[][] path = new Location[COUNT][LENGTH + 2];
    private final boolean[] outside = new boolean[COUNT];
    private final int[] hits = new int[2], cuts = new int[2], bitten = new int[2];
    private String kind;
    private double x, z, kx, kz, limit, noise, phase, yaw, pitch, total, strafe;
    private int seed, delay, cooldown, swing, mood, moodUntil, entries, soloFront, lastEntry, stuck, rear, away;
    private int first, burns, falls, charge;
    /** Ticks for which the crosshair has been on a wolf, and how many of them it takes to press the button. */
    private int aimed, settle;
    private int held, since;
    private int[] entered = new int[COUNT], known = new int[COUNT], notice = new int[COUNT];
    private final int[] gone = new int[COUNT];
    private Random rng;
    private static final String ARMOR = System.getProperty("mortal");
    private static final boolean BEST = "best".equals(ARMOR);
    private int meals, eaten, sore;
    private boolean beaten;
    /** Pieces it has dug, how far it is with this one, and until when it looks at the wolves instead. */
    private int dug, digging, alarm;

    /** Holes and webs it has made, how far it is with this one, and how often it has died. */
    private int made, making, lives, asleep;
    private Block spot;
    /** Ticks at which each wolf came through the door, and the blows that fell while only one of them was inside. */
    private final List<int[]> crossings = new ArrayList<>();
    private final boolean[] indoors = new boolean[COUNT];
    private int alone;

    @Override boolean mortal() { return ARMOR != null; }
    private boolean alive(int i) { return wolves[i].isValid() && !wolves[i].isDead(); }
    private int left() { int n = 0; for (int i = 0; i < COUNT; i++) if (alive(i)) n++; return n; }

    @Override boolean guarding() { return true; }

    // Flat duels are staged above the superflat world. A player can kite as
    // far as X=19.5, leaving too little room for a knockback on the old pad.
    private static final boolean BROAD = Boolean.getBoolean("broadFloor");
    private boolean paved;
    private double lowest, furthest;

    /** Scene names are arm, kind and seed: offopen12, newpool12, newtrap12. */
    @Override void prepare() {
        resetScene();
        String arm = scene.substring(0, 3);
        kind = scene.substring(3).replaceAll("[0-9]", "");
        seed = Integer.parseInt(scene.replaceAll("[^0-9]", ""));
        try {
            var cfg = field(fang, "cfg");
            var on = cfg.getClass().getDeclaredField("concert");
            on.setAccessible(true);
            on.setBoolean(cfg, !arm.equals("off"));
        } catch (NoSuchFieldException e) {
            if (!arm.equals("off")) throw new IllegalStateException("Use a build with the concert", e);
        } catch (Exception e) { throw new IllegalStateException(e); }
        rng = new Random(77003L + seed * 1000033L);
        lowest = furthest = 0;
        if (BROAD && !paved) {
            for (int x = -3; x < 3; x++) for (int z = -3; z < 3; z++)
                world.addPluginChunkTicket(x, z, this);
            fill(-48, 47, FLOOR - 4, FLOOR - 1, -48, 47, Material.GRASS_BLOCK);
            paved = true;
        }
        fill(-24, 24, FLOOR, FLOOR + 4, -24, 24, Material.AIR);
        fill(-24, 24, FLOOR - 4, FLOOR - 1, -24, 24, Material.GRASS_BLOCK);
        if (kind.equals("pool")) fill(-4, 4, FLOOR - 2, FLOOR - 1, -4, 4, Material.WATER);
        if (kind.equals("trap")) for (int i = -4; i <= 4; i++) for (int k = -4; k <= 4; k++) {
            int ring = Math.max(Math.abs(i), Math.abs(k));
            if (ring < 2 || rng.nextDouble() > .5) continue;
            if (rng.nextDouble() < .35) fill(i, i, FLOOR, FLOOR, k, k, Material.COBWEB);
            else fill(i, i, FLOOR - 1 - rng.nextInt(2), FLOOR - 1, k, k, Material.AIR);
        }
        if (kind.equals("magma")) for (int i = -8; i <= 8; i++) for (int k = -8; k <= 8; k++) {
            int ring = Math.max(Math.abs(i), Math.abs(k));
            if (ring < 5 || ring > 5 + seed % 3) continue;
            if (rng.nextDouble() < .25) fill(i, i, FLOOR, FLOOR, k, k, Material.CAMPFIRE);
            else fill(i, i, FLOOR - 1, FLOOR - 1, k, k, Material.MAGMA_BLOCK);
        }
        if (kind.equals("gap")) for (int i = -9; i <= 9; i++) for (int k = -9; k <= 9; k++) {
            int ring = Math.max(Math.abs(i), Math.abs(k));
            if (ring >= 7 && ring <= 7 + seed % 2) fill(i, i, FLOOR - 3, FLOOR - 1, k, k, Material.AIR);
        }
        if (verge()) {
            boolean lava = kind.equals("lava");
            for (int i = -24; i <= 24; i++) for (int k = -24; k <= 24; k++) {
                boolean out = switch (kind) {
                    case "cliff" -> i >= 4;
                    case "isle" -> Math.hypot(i, k) > 6.6;
                    default -> i >= 3 && i <= 7 && k >= -3 && k <= 3 || i >= -8 && i <= -4 && k >= -7 && k <= 0;
                };
                fill(i, i, FLOOR - 13, FLOOR - 5, k, k, Material.STONE);
                if (out) fill(i, i, lava ? FLOOR - 2 : FLOOR - 12, FLOOR - 1, k, k, lava ? Material.LAVA : Material.AIR);
            }
        }
        if (kind.equals("marsh")) fill(-9, 9, FLOOR - 1, FLOOR - 1, -9, 9, Material.WATER);
        if (kind.equals("lake")) fill(-5, 5, FLOOR - 3, FLOOR - 1, -5, 5, Material.WATER);
        if (kind.equals("honey")) fill(-5, 5, FLOOR - 1, FLOOR - 1, -5, 5, Material.HONEY_BLOCK);
        if (kind.equals("webs")) for (int i = -5; i <= 5; i++) for (int k = -5; k <= 5; k++) {
            int ring = Math.max(Math.abs(i), Math.abs(k));
            if (ring < 2) continue;
            if (rng.nextDouble() < .3) fill(i, i, FLOOR, FLOOR, k, k, Material.COBWEB);
            else if (rng.nextDouble() < .4) fill(i, i, FLOOR - 1, FLOOR - 1, k, k, Material.SOUL_SAND);
        }
        if (kind.equals("work")) fill(-1, 1, FLOOR, FLOOR + 1, -2, -2, Material.DEEPSLATE_DIAMOND_ORE);
        if (kind.equals("door")) {
            for (int i = 0; i < 4; i++) {
                fill(-5, 5, FLOOR + i, FLOOR + i, -5, -5, Material.STONE_BRICKS);
                fill(-5, 5, FLOOR + i, FLOOR + i, 5, 5, Material.STONE_BRICKS);
                fill(-5, -5, FLOOR + i, FLOOR + i, -5, 5, Material.STONE_BRICKS);
                fill(5, 5, FLOOR + i, FLOOR + i, -5, 5, Material.STONE_BRICKS);
            }
            for (int i = 0; i < 2; i++) {
                var leaf = (org.bukkit.block.data.type.Door) Material.OAK_DOOR.createBlockData();
                leaf.setFacing(BlockFace.NORTH);
                leaf.setHalf(i == 0 ? org.bukkit.block.data.Bisected.Half.BOTTOM : org.bukkit.block.data.Bisected.Half.TOP);
                leaf.setOpen(true);
                world.getBlockAt(0, FLOOR + i, 5).setBlockData(leaf, false);
            }
        }
        if (kind.equals("rescue")) {
            for (int i = -5; i <= 5; i++) for (int k = -5; k <= 5; k++) {
                int ring = Math.max(Math.abs(i), Math.abs(k));
                if (ring < 2 || ring > 4 || rng.nextDouble() > .6) continue;
                if (rng.nextDouble() < .2) fill(i, i, FLOOR, FLOOR, k, k, Material.COBWEB);
                else fill(i, i, FLOOR - 1, FLOOR - 1, k, k, Material.AIR);
            }
            fill(2, 2, FLOOR, FLOOR, 0, 0, Material.AIR);
            fill(2, 2, FLOOR - 1, FLOOR - 1, 0, 0, Material.COBWEB);
        }
        if (kind.equals("fort")) {
            // Built by the player in a recorded duel: a corner behind composters, with a way in that no wolf took.
            fill(-1, -1, FLOOR, FLOOR + 3, -2, 20, Material.GLASS);
            fill(-1, 20, FLOOR, FLOOR + 3, -2, -2, Material.GLASS);
            for (int[] c : new int[][] {{3, -1}, {4, -1}, {2, 0}, {3, 0}, {4, 0}, {2, 1}, {3, 2}, {0, 3}, {1, 3}}) fill(c[0], c[0], FLOOR, FLOOR, c[1], c[1], Material.COMPOSTER);
        }
        if (kind.equals("rim")) {
            // The top of a wall, one block wide, with steps up at both ends.
            fill(0, 0, FLOOR, FLOOR + 3, -16, 16, Material.GLASS);
            for (int i = 0; i < 4; i++) for (int end : new int[] {-1, 1}) fill(0, 0, FLOOR, FLOOR + 2 - i, end * (17 + i), end * (17 + i), Material.GLASS);
        }
        x = z = .5;
        // Every other opponent is quick: it reacts and turns like a practised player.
        boolean quick = seed % 2 == 0;
        delay = quick ? 1 + rng.nextInt(2) : 2 + rng.nextInt(4);
        limit = quick ? 32 + rng.nextDouble() * 20 : 14 + rng.nextDouble() * 20;
        noise = rng.nextDouble() * (quick ? .8 : 2.4);
        if (human()) {
            delay = DRAWN + (quick ? 3 : 5) + rng.nextInt(2);
            limit = quick ? 26 : 16;
            noise = quick ? 5 : 9;
            settle = quick ? 1 : 2;
        }
        phase = rng.nextDouble() * Math.PI * 2;
        cooldown = 13;
        kx = kz = total = 0;
        first = -1;
        burns = falls = 0;
        charge = 20;
        aimed = since = 0;
        held = -1;
        mood = moodUntil = entries = soloFront = stuck = rear = away = 0;
        lastEntry = -100;
        swing = 7;
        Arrays.fill(hits, 0);
        Arrays.fill(cuts, 0);
        Arrays.fill(bitten, 0);
        Arrays.fill(outside, true);
        Arrays.fill(entered, -100);
        Arrays.fill(known, 0);
        Arrays.fill(notice, -1);
        Arrays.fill(gone, -1);
        owner.place(-23, FLOOR, -23, true);
        enemy.place(x, height(), z, true);
        enemy.bukkit.getInventory().setItemInMainHand(sword());
        meals = eaten = 0;
        sore = -100;
        beaten = false;
        dug = digging = alarm = 0;
        made = making = lives = asleep = alone = 0;
        spot = null;
        crossings.clear();
        Arrays.fill(indoors, false);
        try {
            var forget = Class.forName("dev.trailfang.Comeback", true, fang.getClass().getClassLoader()).getDeclaredMethod("clear");
            forget.setAccessible(true);
            forget.invoke(null);
        } catch (ClassNotFoundException e) {
            // A build that does not remember anyone.
        } catch (Exception e) { throw new IllegalStateException(e); }
        if (kind.equals("rebirth")) enemy.bukkit.setRespawnLocation(new Location(world, 12.5, FLOOR, .5), true);
        if (mortal()) {
            enemy.bukkit.setHealth(20);
            enemy.fed = false;
            enemy.bukkit.setFoodLevel(20);
            enemy.bukkit.setSaturation(5);
            enemy.bukkit.setExhaustion(0);
            var parts = new String[] {"BOOTS", "LEGGINGS", "CHESTPLATE", "HELMET"};
            var suit = new ItemStack[4];
            for (int i = 0; i < 4; i++) suit[i] = ARMOR.equals("none") ? null : ItemStack.of(Material.valueOf((BEST ? "NETHERITE" : ARMOR.toUpperCase(Locale.ROOT)) + "_" + parts[i]));
            if (BEST) for (var piece : suit) piece.addUnsafeEnchantment(Enchantment.PROTECTION, 4);
            enemy.bukkit.getInventory().setArmorContents(suit);
        }
        double side = rng.nextDouble() * Math.PI * 2;
        for (int i = 0; i < COUNT; i++) {
            double from = kind.equals("magma") || kind.equals("gap") ? 12.5 : 8;
            var at = new Location(world, .5 + from * Math.cos(side) + 1.3 * (i % 2), FLOOR, .5 + from * Math.sin(side) + 1.3 * (i / 2));
            // On this side of the drop, and with solid ground under every one of them.
            if (kind.equals("cliff")) at = new Location(world, -3.5 - 1.3 * (i % 2), FLOOR, .5 + 5 * Math.sin(side) + 1.3 * (i / 2));
            if (kind.equals("isle")) at = back(i);
            if (kind.equals("lava")) at = new Location(world, 1.3 * (i % 2) - 1, FLOOR, side < Math.PI ? 7.5 + 1.3 * (i / 2) : -7.5 - 1.3 * (i / 2));
            if (kind.equals("rescue") && i == 0) at = new Location(world, 2.5, FLOOR - 1, .5);
            if (kind.equals("fort")) at = new Location(world, new double[] {2.5, 1.6, 4.4, 5.8}[i % 4], FLOOR, new double[] {-.5, 6.4, 3.7, 2.5}[i % 4]);
            if (kind.equals("rim")) at = new Location(world, .5, FLOOR + 4, 7.5 + 1.5 * i);
            if (kind.equals("door")) at = new Location(world, .5 + (seed % 2 == 0 ? 1 : -1) * (i - 1) * 2.5, FLOOR, 9.5 + 3 * ((i + seed) % COUNT));
            wolves[i] = world.spawn(at, Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(Bukkit.getOfflinePlayer(guardOwner));
                w.setSitting(true);
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(mortal() ? 40 : 400);
                w.setHealth(mortal() ? 40 : 400);
            });
            pack.add(wolves[i]);
        }
    }

    private boolean verge() { return kind.equals("cliff") || kind.equals("isle") || kind.equals("lava"); }

    private Location back(int i) {
        double a = Math.atan2(.5 - z, .5 - x) + .35 * (i - (COUNT - 1) * .5), d = kind.equals("isle") ? 4.5 : 6;
        if (kind.equals("cliff")) a = Math.PI + .3 * (i - (COUNT - 1) * .5);
        if (kind.equals("lava")) a = (z < .5 ? 1 : -1) * Math.PI / 2 + .2 * (i - (COUNT - 1) * .5);
        return new Location(world, .5 + d * Math.cos(a), FLOOR, .5 + d * Math.sin(a));
    }

    private static ItemStack sword() {
        var sword = ItemStack.of(BEST ? Material.NETHERITE_SWORD : Material.DIAMOND_SWORD);
        if (BEST) sword.addUnsafeEnchantment(Enchantment.SHARPNESS, 5);
        int edge = Integer.getInteger("edge", 0), knock = Integer.getInteger("knock", 0);
        if (edge > 0) sword.addUnsafeEnchantment(Enchantment.SWEEPING_EDGE, edge);
        if (knock > 0) sword.addUnsafeEnchantment(Enchantment.KNOCKBACK, knock);
        return sword;
    }

    /** A wolf that went over the edge or into the lava is out for five seconds. */
    private void overboard() {
        for (int i = 0; i < COUNT; i++) {
            if (gone[i] < 0 && (wolves[i].isInLava() || wolves[i].getLocation().getY() < FLOOR - 1.5)) {
                gone[i] = t;
                falls++;
                if (Boolean.getBoolean("trace")) log("over " + scene + " " + t + " " + i);
            }
            if (gone[i] >= 0 && t - gone[i] >= 60) {
                gone[i] = -1;
                wolves[i].setFireTicks(0);
                wolves[i].setVelocity(new Vector());
                wolves[i].teleport(back(i));
                path[i][t] = wolves[i].getLocation();
            }
        }
    }

    private boolean human() { return !kind.equals("open") && !kind.equals("view") && !kind.equals("pool") && !kind.equals("trap"); }
    private boolean flat() { return kind.equals("open") || kind.equals("view") || human(); }
    private boolean inside() { return !flat() && t < LEAVE; }
    private double bound() {
        return switch (kind) {
            case "magma", "gap" -> 3;
            case "rescue" -> .8;
            case "marsh" -> 4;
            case "lake", "honey" -> 2.5;
            case "webs", "work", "snare" -> 1;
            case "door" -> 3;
            case "rebirth" -> asleep > 0 || x > 6.5 ? 12 : 6;
            case "isle" -> 4.5;
            case "fort" -> .3;
            default -> inside() ? 1.2 : 19;
        };
    }
    private double height() {
        if (kind.equals("rim")) return FLOOR + 4;
        if (kind.equals("marsh")) return FLOOR - 1;
        if (kind.equals("lake")) return FLOOR - 1.2;
        return kind.equals("pool") && Math.abs(x - .5) < 4.4 && Math.abs(z - .5) < 4.4 ? FLOOR - 1.2 : FLOOR;
    }
    private double gap(Location at) { return Math.hypot(at.getX() - x, at.getZ() - z); }

    private void engage(Wolf w) throws Exception {
        Object c = pet(w);
        var home = c.getClass().getDeclaredMethod("setSitHome", Location.class);
        home.setAccessible(true);
        home.invoke(c, w.getLocation());
        foe(w);
    }

    @Override void play() throws Exception {
        if (beaten && kind.equals("rebirth")) reborn();
        // Once the wolves are dead it digs on in peace, and that counts.
        if (t >= LENGTH || beaten || left() == 0 && !kind.equals("work")) {
            if (BROAD) log(String.format(Locale.ROOT,"margin %s,%.3f,%.3f",scene,furthest,lowest));
            if (mortal()) log("mortal " + String.join(",", scene, kind, "" + COUNT, "" + seed, beaten ? "wolves" : left() == 0 ? "player" : "none", "" + t, "" + left(),
                    String.format(Locale.ROOT, "%.1f", beaten ? 0 : enemy.bukkit.getHealth()), "" + (kind.equals("work") ? dug : kind.equals("snare") ? made : kind.equals("rebirth") ? lives : meals)));
            log("result " + String.join(",", scene, "" + seed, kind, "" + COUNT, "" + hits[0], "" + cuts[0], "" + bitten[0],
                    "" + hits[1], "" + cuts[1], "" + bitten[1], "" + rear, "" + entries, "" + soloFront, "" + stuck,
                    String.format(Locale.ROOT, "%.2f", total / LENGTH), "" + away, "" + ports, "" + (first < 0 ? LENGTH : first), "" + burns, "" + falls));
            if (kind.equals("door")) log("door " + String.join(",", scene, "" + COUNT, "" + seed, doors(), "" + alone));
            cleanUp();
            return;
        }
        for (int i = 0; i < COUNT; i++) path[i][t] = alive(i) ? wolves[i].getLocation() : new Location(world, 90 + i, FLOOR, 90);
        if (BROAD) for (int i = 0; i < COUNT; i++) if (alive(i)) {
            Location pos = path[i][t];
            furthest = Math.max(furthest, Math.max(Math.abs(pos.getX()), Math.abs(pos.getZ())));
            lowest = Math.min(lowest, pos.getY() - FLOOR);
        }
        if (verge()) overboard();
        if (t == 5) for (Wolf w : wolves) engage(w);
        if (swing > 0) swing--;
        if (kind.equals("door")) doorway();
        if (asleep > 0) {
            // Away from the fight until it has got up and dressed.
            if (--asleep == 0) for (Wolf w : wolves) if (w.isValid() && !w.isDead()) foe(w);
            enemy.place(x, height(), z, true);
            return;
        }
        int near = 0;
        for (int i = 0; i < COUNT; i++) if (gap(path[i][t]) < gap(path[near][t])) near = i;
        boolean lost = false;
        if (kind.equals("view") || human()) {
            // A screen shows about 50 degrees to either side.
            int first = -1;
            for (int i = 0; i < COUNT; i++) {
                if (notice[i] == t) known[i] = t;
                if (facing(path[i][Math.max(0, t - (human() ? DRAWN : 0))]) > .64) known[i] = t;
                if (t - known[i] <= MEMORY && (first < 0 || gap(path[i][t]) < gap(path[first][t]))) first = i;
            }
            lost = first < 0;
            // Someone who fights one wolf does not turn to another that is hardly closer.
            if (!lost && human() && held >= 0 && t - known[held] <= MEMORY && t - since < 25 && gap(path[held][t]) < gap(path[first][t]) + 1.2) first = held;
            if (first != held) since = t;
            held = first;
            if (!lost) near = first;
        }
        var seen = path[near][Math.max(0, t - delay)];
        if (human() && t > delay + 3) {
            // It sees the way a wolf runs and leads it a little.
            var before = path[near][t - delay - 3];
            seen = seen.clone().add((seen.getX() - before.getX()) * delay / 6, 0, (seen.getZ() - before.getZ()) * delay / 6);
        }
        double d = Math.max(.01, gap(seen));
        if (t >= moodUntil) {
            mood = !human() ? rng.nextInt(4) : kind.equals("rescue") || kind.equals("fort") ? 0 : kind.equals("dash") || kind.equals("rim") || rng.nextInt(3) == 0 ? 4 : rng.nextInt(4);
            strafe = rng.nextBoolean() ? 1 : -1;
            moodUntil = t + 40 + rng.nextInt(80);
        }
        if (kind.equals("rebirth") && Math.hypot(x - .5, z - .5) > 6) mood = 2;
        double mx = 0, mz = 0, ux = (seen.getX() - x) / d, uz = (seen.getZ() - z) / d;
        boolean leaving = !flat() && !inside() && Math.max(Math.abs(x - .5), Math.abs(z - .5)) < 10 && t < LEAVE + 90;
        if (leaving) {
            // Out of the bad ground and on to open grass, still watching the wolves.
            mx = Math.cos(phase) * WALK * .8;
            mz = Math.sin(phase) * WALK * .8;
        } else if (mood == 1 && d < 5) { mx = -ux * WALK * .75; mz = -uz * WALK * .75; }
        else if (mood == 2 && d > 2) { mx = ux * WALK; mz = uz * WALK; }
        else if (mood == 3) { mx = uz * strafe * WALK * .6; mz = -ux * strafe * WALK * .6; }
        else if (mood == 4) {
            // In for one blow when the sword is about to be ready, and out again. The recorded dashes took about ten ticks.
            boolean in = t >= charge && swing <= 8 && !lost;
            double pace = in ? d > 2.4 ? SPRINT : 0 : d < 6 ? -WALK : 0;
            mx = ux * pace;
            mz = uz * pace;
            if (in && t - charge > 40) charge = t + 10 + rng.nextInt(25);
        }
        // It stays inside a patch of about three blocks while it uses the ground.
        double bound = bound(), slow = height() < FLOOR ? .5 : kind.equals("honey") || kind.equals("webs") ? .5 : eaten > 0 ? .2 : 1;
        double sides = kind.equals("cliff") ? 2.8 : kind.equals("lava") ? 2 : bound;
        x = kind.equals("rim") ? .5 : Math.clamp(x + mx * slow + kx, .5 - bound, .5 + sides);
        z = Math.clamp(z + mz * slow + kz, .5 - Math.min(bound, 15), .5 + Math.min(bound, 15));
        double off = Math.hypot(x - .5, z - .5);
        if (kind.equals("isle") && off > 5) {
            x = .5 + (x - .5) * 5 / off;
            z = .5 + (z - .5) * 5 / off;
        }
        if (kind.equals("lava")) x = Math.max(x, -2);
        kx *= .8;
        kz *= .8;
        enemy.place(x, height(), z, true);
        total += gap(path[near][t]);
        if (lost) {
            double a = Math.toRadians(yaw + strafe * 60);
            seen = new Location(world, x - 4 * Math.sin(a), FLOOR, z + 4 * Math.cos(a));
        }
        boolean busy = kind.equals("work") && t > 5 && eaten == 0 && works(lost ? 99 : gap(path[near][t]));
        boolean traps = kind.equals("snare") && t > 5 && eaten == 0 && made < 12 && works(lost ? 99 : gap(path[near][t])) && plot();
        if (traps) seen = spot.getLocation().add(.5, -.4, .5);
        if (busy) seen = ore().getLocation().add(.5, .07, .5);
        aim(seen);
        watch();
        if (busy) {
            mine();
            return;
        }
        if (traps) {
            make();
            return;
        }
        if (mortal() && eats(gap(path[near][t]))) return;
        if (swing > 0 || t <= 5) return;
        var eye = enemy.bukkit.getEyeLocation();
        double best = Double.POSITIVE_INFINITY;
        Wolf victim = null;
        for (Wolf w : wolves) {
            if (!w.isValid() || w.isDead()) continue;
            var body = w.getBoundingBox();
            if (human()) {
                var drawn = path[pack.indexOf(w)][Math.max(0, t - DRAWN)];
                if (drawn.distanceSquared(eye) > 36) continue;
                body.shift(drawn.clone().subtract(w.getLocation()));
            }
            var hit = body.rayTrace(eye.toVector(), eye.getDirection(), 3);
            if (hit == null || hit.getHitPosition().distanceSquared(eye.toVector()) >= best || !enemy.bukkit.hasLineOfSight(w)) continue;
            best = hit.getHitPosition().distanceSquared(eye.toVector());
            victim = w;
        }
        aimed = victim == null ? 0 : aimed + 1;
        if (victim == null || human() && aimed <= settle) return;
        aimed = 0;
        swing = cooldown;
        charge = t + 8 + rng.nextInt(12);
        new PlayerArmSwingEvent(enemy.bukkit, EquipmentSlot.HAND).callEvent();
        enemy.bukkit.attack(victim);
    }

    private void foe(Wolf w) throws Exception {
        Object c = pet(w);
        var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
        foe.setAccessible(true);
        foe.invoke(c, enemy.bukkit.getUniqueId());
    }

    /** What the server and a chest beside the bed do for it. The bot cannot go through the screen of the client. */
    private void reborn() {
        beaten = false;
        lives++;
        DamageSource by = DamageSource.builder(DamageType.MOB_ATTACK).build();
        List<ItemStack> drops = new ArrayList<>();
        new PlayerDeathEvent(enemy.bukkit, by, drops, 0, Component.empty(), true).callEvent();
        x = 12.5;
        z = .5;
        kx = kz = 0;
        eaten = 0;
        enemy.bukkit.clearActiveItem();
        enemy.bukkit.setHealth(20);
        enemy.bukkit.setFoodLevel(20);
        enemy.bukkit.setSaturation(5);
        enemy.bukkit.getInventory().setItemInMainHand(sword());
        enemy.place(x, height(), z, true);
        asleep = 40;
        sore = -100;
    }

    private void doorway() {
        int inside = 0;
        for (int i = 0; i < COUNT; i++) {
            boolean in = alive(i) && path[i][t].getZ() < 5.2;
            if (in && !indoors[i]) crossings.add(new int[] {t, i});
            indoors[i] = in;
            if (in) inside++;
        }
        lone = inside == 1;
    }
    private boolean lone;

    /** First crossing, ticks until half and until all of the wolves had come through, and how many came through with nobody else. */
    private String doors() {
        int begin = crossings.isEmpty() ? LENGTH : crossings.getFirst()[0], half = LENGTH, all = LENGTH, solo = 0;
        var seen = new HashSet<Integer>();
        for (int[] c : crossings) {
            seen.add(c[1]);
            if (seen.size() * 2 >= COUNT) half = Math.min(half, c[0] - begin);
            if (seen.size() == COUNT) all = Math.min(all, c[0] - begin);
            boolean near = false;
            for (int[] o : crossings) near |= o[1] != c[1] && Math.abs(o[0] - c[0]) <= 15;
            if (!near) solo++;
        }
        return begin + "," + half + "," + all + "," + solo + "," + crossings.size();
    }

    /** The next place for a trap, two or three blocks away. */
    private boolean plot() {
        if (spot != null) return true;
        for (int n = 0; n < 12; n++) {
            double a = rng.nextDouble() * Math.PI * 2, r = 2.2 + rng.nextDouble();
            var b = world.getBlockAt((int) Math.floor(x + r * Math.cos(a)), FLOOR, (int) Math.floor(z + r * Math.sin(a)));
            if (!b.isEmpty() || b.getRelative(0, -1, 0).isEmpty() || !world.getNearbyEntities(BoundingBox.of(b)).isEmpty()) continue;
            spot = b;
            making = 0;
            return true;
        }
        return false;
    }

    private void make() {
        boolean web = made % 2 == 0;
        var below = spot.getRelative(0, making < 9 ? -1 : -2, 0);
        if (++making == 1) enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(web ? Material.COBWEB : Material.NETHERITE_SHOVEL, 1));
        if (web) {
            if (making < 8) return;
            var before = spot.getState();
            spot.setType(Material.COBWEB, false);
            new BlockPlaceEvent(spot, before, spot.getRelative(0, -1, 0), ItemStack.of(Material.COBWEB), enemy.bukkit, true, EquipmentSlot.HAND).callEvent();
        } else {
            if (making % 9 == 1) new BlockDamageEvent(enemy.bukkit, below, BlockFace.UP, enemy.bukkit.getInventory().getItemInMainHand(), false).callEvent();
            if (making % 9 != 0) return;
            new BlockBreakEvent(below, enemy.bukkit).callEvent();
            below.setType(Material.AIR, false);
            if (making < 18) return;
        }
        made++;
        spot = null;
        enemy.bukkit.getInventory().setItemInMainHand(sword());
        swing = Math.max(swing, cooldown);
    }

    private Block ore() { return world.getBlockAt(0, (int) FLOOR + 1, -2); }

    private boolean works(double seen) {
        if (t - sore < 2) alarm = t + 30;
        else if (seen < 3.4) alarm = Math.max(alarm, t + 10);
        if (t >= alarm) return true;
        if (spot != null) {
            // Half a hole stays half a hole.
            spot = null;
            enemy.bukkit.getInventory().setItemInMainHand(sword());
            swing = Math.max(swing, cooldown);
        }
        if (digging > 0) enemy.bukkit.getInventory().setItemInMainHand(sword());
        // The crack in the block is gone, and the sword is not ready at once.
        if (digging > 0) swing = Math.max(swing, cooldown);
        digging = 0;
        return false;
    }

    private void mine() {
        var tool = enemy.bukkit.getInventory().getItemInMainHand();
        if (digging++ == 0) {
            tool = ItemStack.of(Material.NETHERITE_PICKAXE);
            enemy.bukkit.getInventory().setItemInMainHand(tool);
            new BlockDamageEvent(enemy.bukkit, ore(), BlockFace.SOUTH, tool, false).callEvent();
        }
        new BlockBreakProgressUpdateEvent(ore(), digging / 60f, enemy.bukkit).callEvent();
        if (digging < 60) return;
        new BlockBreakEvent(ore(), enemy.bukkit).callEvent();
        dug++;
        digging = 0;
    }

    /** Eats when hurt and left alone for a moment. It cannot strike meanwhile. */
    private boolean eats(double nearest) {
        if (eaten > 0) {
            if (--eaten > 0 && enemy.bukkit.hasActiveItem()) return true;
            if (eaten <= 1) meals++;
            eaten = 0;
            enemy.bukkit.clearActiveItem();
            enemy.bukkit.getInventory().setItemInMainHand(sword());
            return true;
        }
        if (enemy.bukkit.getHealth() > 13 || enemy.bukkit.getFoodLevel() > 19 || t - sore < 30 || nearest < 3.8 || meals >= 12) return false;
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.COOKED_BEEF, 8));
        enemy.draw();
        eaten = 40;
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void last(EntityDamageEvent e) {
        if (!mortal() || scene == null || e.getEntity() != enemy.bukkit) return;
        sore = t;
        if (e.getFinalDamage() < enemy.bukkit.getHealth()) return;
        e.setDamage(0);
        beaten = true;
    }

    private void aim(Location seen) {
        var eye = enemy.bukkit.getEyeLocation();
        var target = eye.clone().setDirection(seen.clone().add(0, .43, 0).toVector().subtract(eye.toVector()));
        if (t == 0) { yaw = target.getYaw(); pitch = target.getPitch(); }
        // A hand turns fast at first and slows down before it gets there.
        yaw += Math.clamp(Math.IEEEremainder(target.getYaw() + noise * Math.sin(t * .307 + phase) - yaw, 360) * (human() ? .45 : 1), -limit, limit);
        pitch += Math.clamp(target.getPitch() + noise * Math.cos(t * .251 + phase) - pitch, -limit, limit);
        eye.setYaw((float) yaw);
        eye.setPitch((float) pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(6)));
    }

    /** Observe the existing role without creating a tactical order or a new opponent. */
    private void traceGuards() {
        try {
            var packClass = Class.forName("dev.trailfang.Pack", false, fang.getClass().getClassLoader());
            var index = packClass.getDeclaredField("roles");
            index.setAccessible(true);
            var teams = (java.util.Map<?,?>)((java.util.Map<?,?>)index.get(null)).get(enemy.bukkit);
            Object role = teams == null ? null : teams.get(guardOwner);
            Object siege = role == null ? null : field(role,"siege");
            String policy = "-";
            if (siege != null) {
                try {
                    policy = String.format(Locale.ROOT, "%.2f %s %s", field(siege,"guardCost"),
                            field(siege,"skirmish"),field(siege,"nag"));
                } catch (NoSuchFieldException earlier) {
                    policy = "legacy";
                }
            }
            StringBuilder line = new StringBuilder("guards " + scene + " " + t + " " + policy);
            line.append(String.format(Locale.ROOT," health %.2f",enemy.bukkit.getHealth()));
            for (Wolf wolf : pack)
                line.append(String.format(Locale.ROOT, " %.2f", wolf.isValid() && !wolf.isDead() ? wolf.getHealth() : 0d));
            log(line.toString());
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private double facing(Location at) {
        double d = Math.max(.01, gap(at)), a = Math.toRadians(yaw);
        return (-(at.getX() - x) * Math.sin(a) + (at.getZ() - z) * Math.cos(a)) / d;
    }

    /** An entry comes from beyond 4.2 blocks to within 3, as counted in the recorded duels. */
    private void watch() {
        double least = 99;
        for (int i = 0; i < COUNT; i++) {
            var at = path[i][t];
            double d = gap(at);
            least = Math.min(least, d);
            if (t > 20 && d < 4.2 && gap(path[i][t - 20]) < 4.2 && at.distanceSquared(path[i][t - 20]) < .16) stuck++;
            if (d > 4.2) outside[i] = true;
            else if (d < 3 && outside[i]) {
                outside[i] = false;
                entries++;
                entered[i] = t;
                boolean alone = true;
                for (int k = 0; k < COUNT; k++) if (k != i && (t - entered[k] <= 8 || gap(path[k][t]) < 3)) alone = false;
                if (alone && facing(at) > .7) soloFront++;
            }
        }
        if (least > 6.5) away++;
        if (Boolean.getBoolean("trace")) {
            var line = new StringBuilder("path " + scene + " " + t + String.format(Locale.ROOT, " %.2f,%.2f,%.0f", x, z, yaw));
            for (int i = 0; i < COUNT; i++) line.append(String.format(Locale.ROOT, " %.2f,%.2f,%.2f", path[i][t].getX(), path[i][t].getY() - FLOOR, path[i][t].getZ()));
            log(line.toString());
            if (mortal() && t % 5 == 0) traceGuards();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void ground(EntityDamageEvent e) {
        if (scene == null || t < 0 || t >= LENGTH || !pack.contains(e.getEntity())) return;
        if (e.getCause() == DamageCause.HOT_FLOOR || e.getCause() == DamageCause.CAMPFIRE || e.getCause() == DamageCause.CONTACT) burns++;
        if (e.getCause() == DamageCause.FALL && !verge()) falls++;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exchange(EntityDamageByEntityEvent e) {
        if (scene == null || t < 0 || t >= LENGTH || e.getFinalDamage() <= 0) return;
        int half = t < LEAVE ? 0 : 1;
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) {
            if (e.getCause() == DamageCause.ENTITY_SWEEP_ATTACK) cuts[half]++;
            else hits[half]++;
            if (kind.equals("door") && lone) alone++;
        } else if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            bitten[half]++;
            if (first < 0) first = t;
            var from = e.getDamager().getLocation();
            // In the recorded duels it took a median of 34 ticks to face a wolf that bit from behind, and 8 for one beside.
            if (human()) notice[pack.indexOf(e.getDamager())] = t + (facing(from) < 0 ? 10 + rng.nextInt(50) : 3 + rng.nextInt(10));
            else known[pack.indexOf(e.getDamager())] = t;
            if (facing(from) < .3) rear++;
            double d = Math.max(.01, gap(from));
            kx = .3 * (x - from.getX()) / d;
            kz = .3 * (z - from.getZ()) / d;
        }
        if (Boolean.getBoolean("trace")) log("hurt " + scene + " " + t + " " + (e.getEntity() == enemy.bukkit ? "bite " + pack.indexOf(e.getDamager()) : (e.getCause() == DamageCause.ENTITY_SWEEP_ATTACK ? "sweep " : "hit ") + pack.indexOf(e.getEntity())));
    }
}
