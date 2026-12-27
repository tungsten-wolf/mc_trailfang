package probe;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Real Paper wolves, controlled state changes in a single tick. No measurements from this fixture
 * enter the fight comparisons. A member in last tick's census is not a promise of help. */
public final class PackChecks extends DuelChecks {
    private boolean transitions;
    private long now;
    private int checks;
    private Object me, mate, role, ward;
    private Wolf helper;
    private Method support, holds;
    private List<Object> positions;

    @Override void prepare() {
        resetScene();
        fill(-12, 12, FLOOR, FLOOR + 5, -12, 12, Material.AIR);
        fill(-12, 12, FLOOR - 2, FLOOR - 1, -12, 12, Material.GRASS_BLOCK);
        owner.place(.5, FLOOR, .5, true);
        try {
            field(field(fang, "cfg"), "wardShieldRelease");
            transitions = true;
        } catch (NoSuchFieldException older) {
            transitions = false;
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
        if (transitions) {
            owner.bukkit.getInventory().setItemInMainHand(org.bukkit.inventory.ItemStack.of(Material.SHIELD));
            owner.draw();
        }
        enemy.place(7.5, FLOOR, .5, true);
        for (int i=0; i<4; i++) {
            boolean other = i == 2;
            pack.add(world.spawn(new Location(world, i == 0 ? 4.5 : 3.5, FLOOR, i == 0 ? 1.7 : other ? -1 : i == 3 ? 3.5 : .5),
                    Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(other ? enemy.bukkit : owner.bukkit);
            }));
        }
    }

    private static void set(Object object, String name, Object value) throws Exception {
        var f = object.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(object, value);
    }

    private Method method(String name, String method, Class<?>... args) throws Exception {
        Method m = type(name).getDeclaredMethod(method, args);
        m.setAccessible(true);
        return m;
    }

    private void check(boolean expected, String reason) {
        if (!expected) throw new AssertionError(reason);
        checks++;
    }

    private void expect(String value, String reason) throws Exception {
        Object result = support.invoke(null, me, role, enemy.bukkit, enemy.bukkit.getLocation(), owner.bukkit.getLocation(), now);
        check(result.toString().equals(value), reason + ": expected " + value + ", got " + result);
    }

    private void waitForAngle(boolean value, String reason) throws Exception {
        check((Boolean) holds.invoke(ward, me, enemy.bukkit, now) == value, reason);
    }

    // The test owns this fresh server and its temporary config. Exercise the real reload path.
    private void reload(boolean master, boolean cooperation) throws Exception {
        reload(master, cooperation, true, true);
    }

    private void reload(boolean master, boolean cooperation, boolean release, boolean rush) throws Exception {
        fang.getConfig().set("combat.ward", master);
        fang.getConfig().set("combat.ward-cooperation", cooperation);
        if (transitions) {
            fang.getConfig().set("combat.ward-shield-release", release);
            fang.getConfig().set("combat.ward-rush", rush);
        }
        fang.saveConfig();
        method("TrailFang", "reloadPluginConfig").invoke(fang);
        Object cfg = field(fang, "cfg");
        check((Boolean) field(cfg, "ward") == master, "Ward master switch");
        if (transitions) {
            check((Boolean) field(cfg, "wardShieldRelease") == (master && release), "shield release reload");
            check((Boolean) field(cfg, "wardRush") == (master && rush), "rush reload");
        }
        check((Boolean) field(cfg, "wardCooperation") == (master && cooperation), "cooperation reload");
        check((Boolean) field(cfg, "wardIntent") == master && (Boolean) field(cfg, "wardPrediction") == master,
                "independent intent and prediction switches");
    }

    private boolean guard(long at) throws Exception {
        Method guard = method("WardTurn", "guard", type("Companion"), Player.class, Player.class,
                Location.class, Location.class, long.class);
        return (Boolean) guard.invoke(field(role, "wardTurn"), me, owner.bukkit, enemy.bukkit,
                owner.bukkit.getLocation(), enemy.bukkit.getLocation(), at);
    }

    private void guardChecks(Wolf self) throws Exception {
        check(owner.bukkit.isBlocking(), "actual server shield, past warm-up");
        reload(true, true, true, false);
        guard(now);
        long ready = (long) field(me, "nextAttack");
        owner.loose();
        check(!owner.bukkit.isBlocking() && guard(now+1), "release without requiring an enemy charge");
        check(guard(now+1), "the next observer reads the same transition");
        check((long) field(me, "nextAttack") == ready, "a transition cannot shorten the bite interval");
        reload(true, true, false, false);
        check(!guard(now+2), "disable both in combat");
        reload(true, true, true, true);
        check(!guard(now+2), "rapid re-enable cannot revive an old block");
        reload(true, true, false, true);
        Location start = self.getLocation();
        double x = start.getX(), z = start.getZ();
        owner.place(x-1, FLOOR, z, true);
        enemy.place(x+4, FLOOR, z, true);
        enemy.look(owner.bukkit.getEyeLocation());
        check(!guard(now+10), "first fresh sighting");
        enemy.place(x+3.76, FLOOR, z, true);
        enemy.look(owner.bukkit.getEyeLocation());
        check(guard(now+11), "visible approach");
        int wall = start.getBlockX()+2;
        int side = start.getBlockZ();
        fill(wall, wall, FLOOR, FLOOR+2, side-1, side-1, Material.STONE);
        check(guard(now+12), "a single post still leaves room");
        fill(wall, wall, FLOOR, FLOOR+2, side+1, side+1, Material.STONE);
        check(self.hasLineOfSight(enemy.bukkit) && !guard(now+13), "ordinary approach through a visible one-wide gap");
        fill(wall, wall, FLOOR, FLOOR+2, side-1, side+1, Material.AIR);
        check(guard(now+14), "spread again on open ground");
        Method file = method("NarrowLane", "singleFile", Location.class, Location.class);
        Location north = new Location(world, .5, FLOOR, -4.5);
        Location south = new Location(world, .5, FLOOR, 2.5);
        fill(-1, -1, FLOOR, FLOOR+2, -2, -2, Material.STONE);
        fill(1, 1, FLOOR, FLOOR+2, -2, -2, Material.STONE);
        check((Boolean) file.invoke(null, north, south) && (Boolean) file.invoke(null, south, north),
                "one-wide opening on the other axis in either direction");
        fill(-1, 1, FLOOR, FLOOR+2, -2, -2, Material.AIR);
        fill(wall, wall, FLOOR, FLOOR+3, -6, 6, Material.STONE);
        check(!guard(now+15), "wall blocks an ongoing reaction");
        fill(wall, wall, FLOOR, FLOOR+3, -6, 6, Material.AIR);
        check(!guard(now+20), "do not extrapolate the hidden steps");
        enemy.place(x+3.52, FLOOR, z, true);
        enemy.look(owner.bukkit.getEyeLocation());
        check(guard(now+21), "reacquire the returning player");
        method("Campaign", "update", Player.class, List.class).invoke(null, owner.bukkit, List.of(me));
        method("Campaign", "confirm", Player.class, Player.class, boolean.class, long.class)
                .invoke(null, owner.bukkit, enemy.bukkit, false, now+21);
        check((Boolean) method("Campaign", "ordered", Player.class, long.class)
                .invoke(null, owner.bukkit, now+21), "confirmed owner attack");
        check(!guard(now+21), "an actual attack takes precedence in the very same tick");
        method("Campaign", "clear", Player.class).invoke(null, owner.bukkit);
        reload(true, true);
    }

    private Object member(Wolf wolf, Location at) throws Exception {
        var ctor = type("Pack$Role$Member").getDeclaredConstructor(UUID.class, Location.class);
        ctor.setAccessible(true);
        return ctor.newInstance(wolf.getUniqueId(), at);
    }

    @Override @SuppressWarnings("unchecked") void play() throws Exception {
        if (t != 6) return;
        now = (long) field(fang, "time");
        Wolf self = pack.get(0);
        helper = pack.get(1);
        me = Objects.requireNonNull(pet(self));
        mate = Objects.requireNonNull(pet(helper));
        var hostile = method("Companion", "makeHostile", UUID.class);
        for (Wolf w : List.of(self, helper, pack.get(3))) {
            hostile.invoke(pet(w), enemy.bukkit.getUniqueId());
            w.setTarget(enemy.bukkit);
        }
        role = method("Pack", "role", Player.class, UUID.class).invoke(null, enemy.bukkit, owner.bukkit.getUniqueId());
        ward = field(method("Pack", "state", type("Companion")).invoke(null, me), "ward");
        positions = (List<Object>) field(role, "positions");
        support = method("Ward", "support", type("Companion"), type("Pack$Role"), Player.class,
                Location.class, Location.class, long.class);
        holds = method("Ward", "holds", type("Companion"), Player.class, long.class);
        // Keep one wolf slightly on the owner's side, at a poor but usable angle.
        Location a = self.getLocation(), b = helper.getLocation();
        double x = a.getX()+.14, z = b.getZ();
        enemy.place(x, FLOOR, z, true);
        owner.place(x-3, FLOOR, z, true);
        set(role, "checked", now);
        set(role, "flung", now);
        set(ward, "coming", enemy.bukkit.getUniqueId());
        set(ward, "came", now);
        set(mate, "nextAttack", now+3);
        positions.clear();
        positions.add(member(self, a));
        expect("NONE", "alone");
        waitForAngle(true, "solo patience");
        positions.add(member(pack.get(2), b));
        expect("NONE", "another owner");
        positions.set(1, member(helper, b));
        expect("COVERED", "a bite in three ticks");
        waitForAngle(true, "leave a square bite to the helper");
        Wolf third = pack.get(3);
        Object reserve = Objects.requireNonNull(pet(third));
        set(reserve, "nextAttack", now+9);
        positions.add(member(third, third.getLocation()));
        expect("COVERED", "another wolf still recovering");
        java.util.Collections.swap(positions, 1, 2);
        expect("COVERED", "ready wolf is last in the list");
        waitForAngle(true, "the third wolf can still make the square bite");
        set(mate, "recallUntil", now+8);
        expect("NEARBY", "the only ready wolf was called off");
        waitForAngle(false, "change roles immediately without resampling the pack");
        set(reserve, "recallUntil", now+8);
        expect("NONE", "two recalled wolves are not support");
        waitForAngle(true, "the last active wolf is alone again");
        set(mate, "recallUntil", now);
        expect("COVERED", "helper back before the next plan");
        positions.remove(1);
        set(mate, "nextAttack", now+4);
        expect("NEARBY", "a bite in four ticks");
        waitForAngle(false, "side bite when the helper is late");
        check((long) field(mate, "nextAttack") == now+4, "do not spend or reset a companion's bite");
        owner.place(x-5.6, FLOOR, z, true);
        waitForAngle(true, "no early side bite beyond immediate pressure");
        owner.place(x-5.4, FLOOR, z, true);
        waitForAngle(false, "a close threat with no square bite available");
        owner.place(x-3, FLOOR, z, true);
        reload(true, false);
        waitForAngle(true, "cooperation off restores the old wait");
        reload(false, true);
        waitForAngle(false, "Ward off must not leave a stale hold");
        reload(true, true);
        waitForAngle(false, "cooperation restored during this fight");
        set(me, "sitHome", a);
        waitForAngle(false, "a posted wolf keeps its assignment");
        set(me, "sitHome", null);
        enemy.place(a.getX()-.6, FLOOR, z, true);
        waitForAngle(true, "do not release a bite towards the owner");
        enemy.place(x, FLOOR, z, true);
        set(ward, "coming", owner.bukkit.getUniqueId());
        waitForAngle(false, "never delay a new target");
        set(ward, "coming", enemy.bukkit.getUniqueId());
        set(role, "flung", now-41);
        waitForAngle(false, "never wait for a push that was not observed recently");
        set(role, "flung", now);
        set(ward, "came", now-26);
        waitForAngle(false, "the opponent is no longer coming");
        set(ward, "came", now);
        set(mate, "nextAttack", now);
        set(role, "checked", now-3);
        expect("NONE", "stale plan");
        set(role, "checked", now-2);
        expect("COVERED", "last movement decision");
        set(role, "checked", now);
        positions.set(1, member(helper, new Location(null, x, FLOOR, z)));
        expect("NONE", "stale world");
        positions.set(1, member(helper, b));
        set(mate, "sitHome", b);
        expect("NONE", "on guard");
        set(mate, "sitHome", null);
        set(mate, "recallUntil", now+10);
        expect("NONE", "recalled");
        set(mate, "recallUntil", now);
        for (String flag : List.of("restricted", "retreating", "returningToOwner", "returningHome", "transferring", "emergencyRescue")) {
            set(mate, flag, true);
            expect("NONE", flag);
            set(mate, flag, false);
        }
        Object maneuvers = method("PvpManeuvers", "state", type("Companion")).invoke(null, mate);
        set(maneuvers, "restUntil", now+1);
        expect("NONE", "attack lock");
        set(maneuvers, "restUntil", now);
        enemy.place(b.getX()+2.6, FLOOR, z, true);
        expect("NEARBY", "moved outside real reach");
        fill(5, 5, FLOOR, FLOOR+3, -2, 2, Material.STONE);
        expect("NONE", "wall");
        fill(5, 5, FLOOR, FLOOR+3, -2, 2, Material.AIR);
        enemy.place(b.getX()+6.5, FLOOR, z, true);
        expect("NONE", "outside the local fight");
        enemy.place(x, FLOOR, z, true);
        owner.place(x+3, FLOOR, z, true);
        expect("NEARBY", "wrong side");
        owner.place(x-3, FLOOR, z, true);
        expect("COVERED", "clear line restored");
        set(ward, "waiting", now-10);
        set(ward, "asked", now-1);
        waitForAngle(false, "never extend patience");
        helper.setSitting(true);
        expect("NONE", "sitting");
        helper.setSitting(false);
        helper.setTarget(null);
        expect("NONE", "stopped pursuing");
        helper.remove();
        expect("NONE", "gone");
        if (transitions) guardChecks(self);
        log("result " + scene + "," + checks + "," + ports);
        cleanUp();
    }
}
