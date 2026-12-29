package probe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Husk;
import static probe.FieldProbe.Y;

/** Courses that a flat survey of 24 blocks cannot solve. Only the owner and the terrain are scripted. */
final class AtlasLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("LADDER", "LADDERDOWN", "VINES", "TOWER", "HOUSE", "MAZE", "BIGMAZE",
        "GAP3", "PIERS3", "DROPGAP", "DIVE", "LIFT", "BUBBLE", "SWITCHBACKS", "RAVINE", "CAVE", "TRAPDOOR",
        "SHALLOWDIVE", "LADDERCUT", "LADDERHUNT", "CAVEPACK", "MINE", "PLAINFAR", "SEALED");
    private final int sign;
    private final SplittableRandom random;
    private double ox = 17.5, oy, oz;
    private double wx = .4;
    private int groundY;
    private boolean fallScene;
    private double least = 1e9, travel, sinceDamage;
    private int closest = -1, onLadder;
    private Location before;
    private Husk enemy;
    private final List<org.bukkit.entity.Wolf> mates = new ArrayList<>();
    private int matesHome, matePorts;
    private final double top;

    AtlasLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = (run & 1) == 0 ? 1 : -1;
        random = new SplittableRandom(77123L + run * 0x9e3779b97f4a7c15L);
        top = 0;
    }

    @Override int length() { return 420; }

    private void solid(int x1, int x2, int y1, int y2, int z1, int z2, Material m) {
        for (int y = y1; y <= y2; y++) fill(x1, x2, y, Math.min(z1*sign,z2*sign), Math.max(z1*sign,z2*sign), m);
    }

    private void ladder(int x, int y1, int y2, int dz) {
        for (int y = y1; y <= y2; y++) {
            var d = (Ladder) Material.LADDER.createBlockData();
            d.setFacing(BlockFace.WEST);
            world.getBlockAt(x, Y+y, z+dz).setBlockData(d, false);
        }
    }

    private void stair(int x, int y, int dz, BlockFace up) {
        var d = (Stairs) Material.OAK_STAIRS.createBlockData();
        d.setFacing(up);
        d.setHalf(Bisected.Half.BOTTOM);
        world.getBlockAt(x, Y+y, z+dz).setBlockData(d, false);
    }

    /** Perfect maze with walls one block thick. Cells every second block. */
    private void maze(int x0, int w, int h) {
        int zlow = -h;
        solid(x0-1, x0+2*w-1, 0, 2, zlow, h, Material.STONE);
        boolean[][] seen = new boolean[w][h];
        var stack = new ArrayList<int[]>();
        int sz = h/2;
        stack.add(new int[]{0,sz});
        seen[0][sz] = true;
        hollow(x0, zlow+1+2*sz);
        while (!stack.isEmpty()) {
            int[] at = stack.getLast();
            int[][] ways = {{1,0},{-1,0},{0,1},{0,-1}};
            var free = new ArrayList<int[]>();
            for (int[] d : ways) {
                int a = at[0]+d[0], b = at[1]+d[1];
                if (a>=0 && b>=0 && a<w && b<h && !seen[a][b]) free.add(d);
            }
            if (free.isEmpty()) { stack.removeLast(); continue; }
            int[] d = free.get(random.nextInt(free.size()));
            int a = at[0]+d[0], b = at[1]+d[1];
            seen[a][b] = true;
            hollow(x0+2*at[0]+d[0], zlow+1+2*at[1]+d[1]);
            hollow(x0+2*a, zlow+1+2*b);
            stack.add(new int[]{a,b});
        }
        hollow(x0-1, zlow+1+2*sz);
        int ez = random.nextInt(h);
        hollow(x0+2*w-1, zlow+1+2*ez);
    }

    private void hollow(int x, int dz) {
        for (int y = 0; y <= 2; y++) block(x, y, dz, Material.AIR);
    }

    /** A winding tunnel through solid rock with side pockets, steps and single drops. */
    private void cave() {
        solid(4, 28, -6, 14, -11, 11, Material.STONE);
        int x = 4, y = 0, dz = 0;
        BlockFace face = BlockFace.EAST;
        var used = new HashSet<Long>();
        int guard = 0;
        for (int k = 0; k <= 3; k++) block(4, k, 0, Material.AIR);
        while (x < 28 && guard++ < 400) {
            int steps = 2 + random.nextInt(4);
            for (int i = 0; i < steps && x < 28; i++) {
                int rise = random.nextInt(4) == 0 ? (random.nextBoolean() ? 1 : -1) : 0;
                if (y+rise < -4 || y+rise > 9) rise = 0;
                int nx = x+face.getModX(), nz = dz+face.getModZ();
                if (nz < -9 || nz > 9 || nx < 5 && face != BlockFace.EAST) break;
                x = nx; dz = nz;
                y += rise;
                for (int k = 0; k <= 3; k++) block(x, y+k-(rise>0?1:0)+(rise>0?1:0), dz*sign, Material.AIR);
                if (rise != 0) block(x-face.getModX(), y+2, (dz-face.getModZ())*sign, Material.AIR);
            }
            int turn = random.nextInt(5);
            face = turn < 2 ? BlockFace.EAST : turn < 3 ? (random.nextBoolean() ? BlockFace.NORTH : BlockFace.SOUTH)
                : face == BlockFace.EAST ? BlockFace.SOUTH : BlockFace.EAST;
            if (random.nextInt(3) == 0) for (int i = 1; i <= 4; i++) {
                int side = dz + (random.nextBoolean() ? i : -i);
                if (Math.abs(side) < 10) for (int k = 0; k <= 2; k++) block(Math.min(x,27), y+k, side*sign, Material.AIR);
            }
        }
        solid(29, 35, y-1, y-1, -5+Math.clamp(dz,-6,6), 5+Math.clamp(dz,-6,6), Material.STONE);
        ox = 31.5; oy = y; oz = dz*sign;
    }

    @Override void build() {
        solid(-8, 3, -1, -1, -6, 6, Material.STONE);
        switch (kind) {
            case "PLAINFAR" -> { solid(4, 34, -1, -1, -6, 6, Material.STONE); ox = 31.5; }
            case "LADDER", "LADDERCUT", "LADDERHUNT", "TRAPDOOR", "SEALED" -> {
                int h = 6 + run % 5;
                solid(4, 8, -1, -1, -6, 6, Material.STONE);
                solid(9, 20, -1, h-1, -6, 6, Material.STONE);
                int side = (run % 5 - 2) * 2;
                if (!kind.equals("SEALED")) ladder(8, 0, h-1, side);
                if (kind.equals("TRAPDOOR")) {
                    // The shaft is closed on all sides but one, with an open hatch above the last rung.
                    solid(8, 8, 2, h-1, side*sign-1, side*sign-1, Material.STONE);
                    solid(8, 8, 2, h-1, side*sign+1, side*sign+1, Material.STONE);
                    solid(7, 7, 2, h-1, side*sign-1, side*sign+1, Material.STONE);
                }
                ox = 15.5; oy = h;
            }
            case "LADDERDOWN" -> {
                int h = 6 + run % 5;
                solid(-8, 8, -1, h-1, -6, 6, Material.STONE);
                solid(9, 20, -1, -1, -6, 6, Material.STONE);
                int side = (run % 5 - 2) * 2;
                for (int y = 0; y < h; y++) {
                    var d = (Ladder) Material.LADDER.createBlockData();
                    d.setFacing(BlockFace.EAST);
                    world.getBlockAt(9, Y+y, z+side).setBlockData(d, false);
                }
                ox = 16.5; oy = 0; groundY = h;
            }
            case "VINES" -> {
                int h = 8 + run % 4;
                solid(4, 8, -1, -1, -6, 6, Material.STONE);
                solid(9, 20, -1, h-1, -6, 6, Material.STONE);
                int mid = run % 7 - 3;
                for (int k = mid-1; k <= mid+1; k++) for (int y = 0; y < h; y++) {
                    var d = (MultipleFacing) Material.VINE.createBlockData();
                    d.setFace(BlockFace.EAST, true);
                    world.getBlockAt(8, Y+y, z+k).setBlockData(d, false);
                }
                ox = 15.5; oy = h;
            }
            case "TOWER" -> {
                // A square stairwell, two blocks wide round a solid core.
                int h = 12;
                solid(4, 18, -1, -1, -6, 6, Material.STONE);
                solid(6, 14, 0, h+3, -4, 4, Material.STONE);
                solid(7, 13, 0, h+3, -3, 3, Material.AIR);
                solid(9, 11, 0, h-1, -1, 1, Material.STONE);
                solid(6, 6, 0, 2, -3, -2, Material.AIR);
                // Four flights with landings in the corners.
                int[][] flights = {{9,-3,1,0},{13,-1,0,1},{11,3,-1,0},{7,1,0,-1}};
                int y = 0;
                for (int f = 0; f < 4; f++) {
                    int[] a = flights[f];
                    BlockFace up = a[2] == 1 ? BlockFace.EAST : a[2] == -1 ? BlockFace.WEST
                        : a[3]*sign == 1 ? BlockFace.SOUTH : BlockFace.NORTH;
                    for (int i = 0; i < 3; i++) for (int w = 0; w < 2; w++) {
                        int x = a[0]+a[2]*i, k = a[1]+a[3]*i;
                        if (a[2] != 0) k += a[1] < 0 ? w : -w; else x += a[0] > 10 ? -w : w;
                        for (int q = 0; q < y; q++) block(x, q, k*sign, Material.STONE);
                        stair(x, y+i, k*sign, up);
                        for (int q = y; q < y+i; q++) block(x, q, k*sign, Material.STONE);
                    }
                    y += 3;
                    int cx = f == 0 || f == 1 ? 12 : 7, cz = f == 0 || f == 3 ? -3 : 2;
                    if (f == 3) { cx = 7; cz = -3; }
                    solid(cx, cx+1, y-1, y-1, cz, cz+1, Material.STONE);
                }
                solid(9, 13, h-1, h-1, -3, 3, Material.STONE);
                ox = 11.5; oy = h; oz = 1.0*sign;
            }
            case "HOUSE" -> {
                solid(4, 24, -1, -1, -7, 7, Material.STONE);
                solid(6, 20, 0, 11, -6, 6, Material.OAK_PLANKS);
                for (int f = 0; f < 3; f++) solid(7, 19, 4*f, 4*f+2, -5, 5, Material.AIR);
                solid(6, 6, 0, 1, 0, 0, Material.AIR);
                // Partition walls with one opening each.
                solid(12, 12, 0, 2, -5, 5, Material.OAK_PLANKS);
                solid(12, 12, 0, 1, -4, -4, Material.AIR);
                solid(13, 13, 4, 6, -5, 5, Material.OAK_PLANKS);
                solid(13, 13, 4, 5, 3, 3, Material.AIR);
                for (int i = 0; i < 4; i++) {
                    solid(15+i, 15+i, i+1, 4, 4, 5, Material.AIR);
                    for (int k = 4; k <= 5; k++) stair(15+i, i, k*sign, BlockFace.EAST);
                }
                for (int i = 0; i < 4; i++) {
                    solid(11-i, 11-i, 4+i+1, 8, -5, -4, Material.AIR);
                    for (int k = -5; k <= -4; k++) stair(11-i, 4+i, k*sign, BlockFace.WEST);
                }
                ox = 17.5; oy = 8; oz = 0;
            }
            case "MAZE" -> {
                solid(4, 24, -1, -1, -12, 12, Material.STONE);
                maze(5, 7, 9);
                ox = 20.5;
            }
            case "BIGMAZE" -> {
                solid(4, 36, -1, -1, -13, 13, Material.STONE);
                maze(5, 13, 12);
                ox = 32.5;
            }
            case "GAP3" -> { solid(7, 22, -1, -1, -5, 5, Material.STONE); }
            case "PIERS3" -> {
                int a = random.nextInt(-2, 3);
                solid(7, 8, -1, -1, a, a+1, Material.STONE);
                int b = a + random.nextInt(-1, 2);
                solid(12, 13, -1, -1, b, b+1, Material.STONE);
                solid(17, 26, -1, -1, -5, 5, Material.STONE);
                ox = 21.5;
            }
            case "DROPGAP" -> {
                solid(7, 9, -3, -3, -3, 3, Material.STONE);
                solid(13, 22, -4, -4, -5, 5, Material.STONE);
                oy = -3;
            }
            case "DIVE", "SHALLOWDIVE" -> {
                int h = 12;
                solid(-8, 3, -1, h-1, -6, 6, Material.STONE);
                groundY = h;
                int deep = kind.equals("DIVE") ? 3 : 1;
                solid(4, 13, -1-deep, -1-deep, -7, 7, Material.STONE);
                solid(4, 13, -deep, -1, -7, 7, Material.STONE);
                solid(4, 12, -deep, -1, -6, 6, Material.WATER);
                solid(14, 24, -1, -1, -7, 7, Material.STONE);
                ox = 18.5;
            }
            case "LIFT", "BUBBLE" -> {
                int h = 7 + run % 3;
                solid(4, 7, -1, -1, -6, 6, Material.STONE);
                solid(8, 20, -1, h-1, -6, 6, Material.STONE);
                int k = run % 5 - 2;
                block(8, -1, k, kind.equals("BUBBLE") ? Material.SOUL_SAND : Material.STONE);
                for (int y = 0; y < h; y++) block(8, y, k, kind.equals("BUBBLE") ? Material.BUBBLE_COLUMN : Material.WATER);
                if (kind.equals("BUBBLE")) for (int y = 0; y < h; y++) {
                    var d = (org.bukkit.block.data.type.BubbleColumn) Material.BUBBLE_COLUMN.createBlockData();
                    d.setDrag(false);
                    world.getBlockAt(8, Y+y, z+k*sign).setBlockData(d, false);
                }
                // Signs would hold the water. Without updates it stays by itself.
                ox = 15.5; oy = h;
            }
            case "SWITCHBACKS" -> {
                // Ledges two blocks wide on a cliff. Eight blocks sideways, one up, and back again.
                solid(4, 24, -1, -1, -6, 6, Material.STONE);
                int h = 10;
                solid(8, 24, 0, h-1, -7, 7, Material.STONE);
                for (int level = 0; level < h; level++) {
                    int off = level;
                    // Carve a rising ramp along the face, turning at each end.
                    int pos = off % 12, row = off / 12;
                    int k = row % 2 == 0 ? -6+pos : 6-pos;
                    solid(8, 9, level, h+3, k, 7, Material.AIR);
                    solid(8, 9, 0, level-1, k, 7, Material.STONE);
                }
                ox = 17.5; oy = h;
            }
            case "RAVINE" -> {
                solid(4, 5, -1, -1, -13, 13, Material.STONE);
                solid(-8, 3, -1, -1, -13, 13, Material.STONE);
                solid(12, 34, -1, -1, -13, 13, Material.STONE);
                solid(6, 11, -1, -1, 11, 12, Material.STONE);
                solid(20, 21, 0, 2, -9, 13, Material.STONE);
                ox = 31.5;
            }
            case "CAVE", "CAVEPACK" -> cave();
            case "MINE" -> {
                // Two galleries joined by a ladder shaft, the way players dig them.
                solid(4, 28, -10, 4, -8, 8, Material.STONE);
                solid(4, 12, 0, 1, 0, 0, Material.AIR);
                solid(12, 13, 0, 1, 0, 4, Material.AIR);
                solid(12, 12, -8, 1, 4, 4, Material.AIR);
                for (int y = -8; y <= 0; y++) {
                    var d = (Ladder) Material.LADDER.createBlockData();
                    d.setFacing(BlockFace.WEST);
                    world.getBlockAt(12, Y+y, z+4*sign).setBlockData(d, false);
                }
                solid(13, 13, -8, -1, 4, 4, Material.STONE);
                solid(9, 11, -8, -7, 4, 4, Material.AIR);
                solid(9, 9, -8, -7, -4, 4, Material.AIR);
                solid(9, 24, -8, -7, -4, -4, Material.AIR);
                solid(21, 26, -8, -5, -7, 1, Material.AIR);
                ox = 23.5; oy = -8; oz = -3*sign;
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    @Override void clean() {
        for (int x = -12; x <= 43; x++) for (int k = -15; k <= 15; k++) for (int y = -12; y <= 20; y++) {
            var b = world.getBlockAt(x, Y+y, z+k);
            if (!b.getType().isAir()) b.setType(Material.AIR, false);
        }
    }

    @Override void spawn() throws Exception {
        owner = fake(0, 1.0, 0);
        owner.place(1.0, Y+groundY, z+.5, true);
        double x = .2 + (run % 7) * .1;
        wolf = pet(x, ((run*7 % 11)-5)*.065*sign);
        wolf.teleport(at(x, groundY, ((run*7 % 11)-5)*.065*sign));
        wolf.setAware(false);
        if (kind.equals("CAVEPACK")) for (int i : new int[]{-2,-1,1,2}) {
            var m = pet(-.5-Math.abs(i)*.5, i*.9);
            m.setAware(false);
            mates.add(m);
        }
    }

    @Override void play(int t) {
        if (t == 1) {
            wolf.setAware(true);
            for (var m : mates) m.setAware(true);
            before = wolf.getLocation();
            owner.place(ox, Y+oy, z+.5+oz, true);
            if (kind.equals("LADDERHUNT")) {
                enemy = EntryTrace.spawn(world, at(ox+2, oy, 0), Husk.class, run, 0, h -> {
                    h.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
                    h.getAttribute(org.bukkit.attribute.Attribute.FOLLOW_RANGE).setBaseValue(40);
                    h.setAdult();
                    h.getEquipment().clear();
                    h.setPersistent(true);
                });
                actors.add(enemy);
                enemy.setTarget(owner.bukkit);
            }
        }
        if (kind.equals("LADDERCUT") && wolf.getY() > Y+2.5 && shots == 0) {
            // The rungs above the wolf vanish while it climbs.
            int side = (run % 5 - 2) * 2;
            for (int y = 5; y < 14; y++) if (world.getBlockAt(8, Y+y, z+side).getType() == Material.LADDER)
                world.getBlockAt(8, Y+y, z+side).setType(Material.AIR, true);
            shots++;
        }
    }

    @Override void sample(int t) {
        double deepest = wolf.isValid() ? wolf.getY() - Y : 0;
        int fell = falls;
        super.sample(t);
        // Several courses lead downwards on purpose. Only the void below them counts as a fall.
        falls = fell + (deepest < -11 ? 1 : 0);
        if (!wolf.isValid()) return;
        Location p = wolf.getLocation();
        if (wolf.isClimbing()) onLadder++;
        if (ports == 0 && reached < 0) travel += Math.hypot(p.getX()-before.getX(), p.getZ()-before.getZ());
        before = p;
        double d = p.distance(owner.bukkit.getLocation());
        if (ports == 0 && d < least) { least = d; closest = t; }
        if (reached < 0 && ports == 0 && ground && d < 5 && Math.abs(p.getY()-Y-oy) < 1.6) reached = t;
        if (!mates.isEmpty() && ports == 0) {
            int home = 0;
            for (var m : mates) if (m.isValid() && m.getLocation().distance(owner.bukkit.getLocation()) < 7) home++;
            matesHome = Math.max(matesHome, home);
        }
    }

    @Override String header() { return HEADER + ",travel,least,closest,climb,mates"; }

    @Override String row() {
        return super.row() + "," + f(travel) + "," + f(least) + "," + closest + "," + onLadder + "," + matesHome;
    }
}
