package dev.trailfang;

import java.lang.reflect.Proxy;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;

/** What counts as a door, on small plans drawn as text. */
public final class DoorwayTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    /** Rows run along z, columns along x. # is wall, D an open door, _ a block one can jump on, anything else is free. */
    private static World world(String... plan) {
        var world = new World[1];
        world[0] = fake(World.class, (name, args) -> switch (name) {
            case "getBlockAt" -> args[0] instanceof Location at ? block(world[0], plan, at.getBlockX(), at.getBlockY(), at.getBlockZ())
                : block(world[0], plan, (int) args[0], (int) args[1], (int) args[2]);
            case "isChunkLoaded" -> true;
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            default -> null;
        });
        return world[0];
    }

    private static Block block(World world, String[] plan, int x, int y, int z) {
        char c = z < 0 || z >= plan.length || x < 0 || x >= plan[z].length() ? '.' : plan[z].charAt(x);
        if (c == '_' && y > 64 || y > 66) c = '.';
        char kind = c;
        return fake(Block.class, (name, args) -> switch (name) {
            case "getRelative" -> block(world, plan, x + (int) args[0], y + (int) args[1], z + (int) args[2]);
            case "getType" -> kind == 'D' ? Material.OAK_DOOR : kind == '.' ? Material.AIR : Material.STONE;
            case "isPassable" -> kind == '.';
            case "isLiquid" -> false;
            case "getLocation" -> new Location(world, x, y, z);
            case "getCollisionShape" -> fake(VoxelShape.class, (n, a) -> n.equals("getBoundingBoxes") ? List.of(new BoundingBox(0, 0, 0, kind == 'D' ? 0.19 : 1, 1, 1)) : null);
            default -> null;
        });
    }

    private interface Answer {
        Object to(String name, Object[] args);
    }

    private static <T> T fake(Class<T> type, Answer answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> switch (method.getName()) {
            case "equals" -> self == args[0];
            case "hashCode" -> System.identityHashCode(self);
            case "toString" -> type.getSimpleName();
            default -> answer.to(method.getName(), args);
        }));
    }

    private static Doorway.Gap at(World world, int x, int z, int dx, int dz) {
        return Doorway.at(new Location(world, x + 0.5, 64, z + 0.5), dx, dz);
    }

    public static void main(String[] args) {
        World house = world(
            "..........",
            "..........",
            "..........",
            "###D##.###",
            "..........",
            "..........",
            "..........");
        var door = at(house, 3, 3, 0, 1);
        check(door != null, "an open door in a wall");
        check(door.past(new Location(house, 3.5, 64, 1.5)) == -2 && door.past(new Location(house, 3.5, 64, 5.5)) == 2, "in front of it and behind it");
        check(at(house, 6, 3, 0, 1) != null, "a gap without a leaf");
        check(at(house, 3, 3, 1, 0) == null, "nobody goes through it sideways");
        check(at(house, 4, 3, 0, 1) == null, "the wall beside it is no door");
        check(at(house, 3, 1, 0, 1) == null, "nor is the open ground in front");

        World wide = world("........", "........", "........", "###DD###", "........", "........", "........");
        check(at(wide, 3, 3, 0, 1).middle().getX() == 4 && at(wide, 4, 3, 0, 1).middle().getX() == 4, "both leaves of a double door are one door");
        check(at(world("........", "........", "........", "##...###", "........", "........", "........"), 3, 3, 0, 1) == null, "three blocks are room enough");
        check(at(world("#.#", "#.#", "#.#", "#.#", "#.#", "#.#", "#.#"), 1, 3, 0, 1) == null, "a passage is not a door");
        check(at(world(".....", ".....", ".....", "__.__", ".....", ".....", "....."), 2, 3, 0, 1) == null, "a gap between steps can be jumped beside");
        System.out.println("DoorwayTest PASSED (" + checks + " checks)");
    }
}
