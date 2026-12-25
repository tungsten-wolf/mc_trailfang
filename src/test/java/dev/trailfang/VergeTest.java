package dev.trailfang;

import java.lang.reflect.Proxy;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** Pushes that nothing holds up, sides of an opponent without a drop behind them, and room between wolves against a sweeping sword. */
public final class VergeTest {
    private static final int FLOOR = 100;
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Function<String, Object> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            if (method.getName().equals("hashCode")) return System.identityHashCode(self);
            if (method.getName().equals("equals")) return self == args[0];
            return answers.apply(method.getName());
        });
    }

    private interface Ground {
        Material at(int x, int y, int z);
    }

    private static World world(Ground ground) {
        return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class}, (self, method, args) -> switch (method.getName()) {
            case "isChunkLoaded" -> true;
            case "getMinHeight" -> 0;
            case "getMaxHeight" -> 320;
            case "getBlockAt" -> {
                Material type = ground.at((int) args[0], (int) args[1], (int) args[2]);
                yield fake(Block.class, name -> name.equals("getType") ? type : name.equals("isPassable") ? type == Material.AIR || type == Material.LAVA || type == Material.WATER : null);
            }
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            default -> null;
        });
    }

    private static Verge look(Ground ground, double x, double z) {
        Verge verge = new Verge();
        verge.look(new Location(world(ground), x, FLOOR, z), 0);
        return verge;
    }

    private static final double EAST = 0, SOUTH = Math.PI / 2, WEST = Math.PI, NORTH = -Math.PI / 2;

    private static void sides() {
        Verge flat = look((x, y, z) -> y < FLOOR ? Material.STONE : Material.AIR, .5, .5);
        check(!flat.any() && !flat.risky(EAST, 1), "nothing to fear on flat ground");

        // A cliff two blocks east of the opponent.
        Verge cliff = look((x, y, z) -> x < 3 && y < FLOOR ? Material.STONE : Material.AIR, .5, .5);
        check(cliff.risky(EAST, 1) && !cliff.risky(WEST, 1) && !cliff.risky(NORTH, 1) && !cliff.risky(SOUTH, 1), "only the side with the drop");
        double safe = cliff.safe(EAST, 1);
        check(!Double.isNaN(safe) && !cliff.risky(safe, 1) && Math.abs(safe) < Math.PI * 0.75, "the nearest side with ground: " + safe);
        check(cliff.safe(WEST, 1) == WEST, "a safe place is kept");
        check(cliff.risk(NORTH, Math.PI, 1) > cliff.risk(NORTH, -Math.PI, 1), "the way round past the drop is the worse one");

        // Eight blocks away it does not matter.
        check(!look((x, y, z) -> x < 9 && y < FLOOR ? Material.STONE : Material.AIR, .5, .5).any(), "too far for one hit");
        check(!look((x, y, z) -> y < (x < 3 ? FLOOR : FLOOR - 3) ? Material.STONE : Material.AIR, .5, .5).any(), "a drop of three blocks is a step down");
        check(look((x, y, z) -> y < FLOOR - 1 ? Material.STONE : y == FLOOR - 1 ? x < 3 ? Material.STONE : Material.LAVA : Material.AIR, .5, .5).risky(EAST, 1), "lava");
        check(!look((x, y, z) -> y < FLOOR - 1 ? Material.STONE : y == FLOOR - 1 ? x < 3 ? Material.STONE : Material.WATER : Material.AIR, .5, .5).any(), "water is soft");
        check(!look((x, y, z) -> x < 3 && y < FLOOR || x == 2 && y < FLOOR + 2 ? Material.STONE : Material.AIR, .5, .5).any(), "a wall in front of the drop stops the wolf");

        // On a post nobody has a better place.
        Verge post = look((x, y, z) -> x == 0 && z == 0 && y < FLOOR ? Material.STONE : Material.AIR, .5, .5);
        check(post.risky(EAST, 1) && Double.isNaN(post.safe(EAST, 1)), "no side is safe on a pillar");
        check(Verge.push(1) > Verge.push(0) && Verge.push(9) == Verge.push(8), "knockback sends it further, up to a limit");
    }

    private static void places() {
        Verge cliff = look((x, y, z) -> x < 3 && y < FLOOR ? Material.STONE : Material.AIR, .5, .5), none = new Verge();
        for (int n = 1; n <= 4; n++) {
            double[] plain = Cling.places(n, EAST, none, false), moved = Cling.places(n, EAST, cliff, false);
            for (int i = 0; i < n; i++) {
                check(plain[i] == Cling.place(i, n), "as before without a drop");
                check(!cliff.risky(EAST + moved[i], 0.95), "nobody holds on with its back to the drop");
            }
        }
        double[] apart = Cling.places(2, 1.1, none, true);
        for (int i = 0; i < 64; i++) {
            double back = i * Math.PI / 32;
            Location a = new Location(null, Berth.ROUND * Math.cos(back + apart[0]), 0, Berth.ROUND * Math.sin(back + apart[0]));
            Location b = new Location(null, Berth.ROUND * Math.cos(back + apart[1]), 0, Berth.ROUND * Math.sin(back + apart[1]));
            check(!Berth.together(a, b), "one swing never reaches both, whichever way the opponent looks");
        }
    }

    private static void sweeping() {
        Berth berth = new Berth();
        check(!berth.on(0), "crowding in is the rule");
        berth.cut(1, 100);
        check(!berth.on(101), "half a heart is no reason to stay away");
        berth.cut(6.25, 200);
        check(berth.on(201) && berth.on(900) && !berth.on(5000), "a deep cut is remembered for a while");
        Location a = new Location(null, 0, 0, 0);
        check(Berth.together(a, new Location(null, 1.5, 0, 1.5)) && !Berth.together(a, new Location(null, 1.7, 0, 0)), "the box of a swing");
    }

    private static void pushes() {
        boolean[] ground = {true}, wet = {false};
        Vector[] speed = {new Vector()};
        Wolf w = fake(Wolf.class, name -> switch (name) {
            case "isOnGround" -> ground[0];
            case "isInWater" -> wet[0];
            case "isInLava" -> false;
            case "getVelocity" -> speed[0].clone();
            default -> null;
        });
        Shoved shoved = new Shoved();
        check(!shoved.on(w, 10), "nobody pushed it");
        shoved.push(new Vector(0.02, 0.4, 0), 10);
        check(!shoved.on(w, 10), "straight up is no push");
        shoved.push(new Vector(0.4, 0.36, 0), 10);
        ground[0] = false;
        for (int t = 10; t < 22; t++) check(shoved.on(w, t), "all the way through the air");
        ground[0] = true;
        speed[0] = new Vector(0.2, 0, 0);
        check(shoved.on(w, 23), "it still slides");
        speed[0] = new Vector(0.02, 0, 0);
        check(!shoved.on(w, 24) && !shoved.on(w, 25), "then it walks on its own again");
        shoved.push(new Vector(0.4, 0.36, 0), 30);
        ground[0] = false;
        check(shoved.on(w, 60) && !shoved.on(w, 200), "not for ever");
        shoved.push(new Vector(0.4, 0.36, 0), 300);
        wet[0] = true;
        check(!shoved.on(w, 302), "water takes the push away");
    }

    public static void main(String[] args) {
        sides();
        places();
        sweeping();
        pushes();
        System.out.println("VergeTest PASSED (" + checks + " checks)");
    }
}
