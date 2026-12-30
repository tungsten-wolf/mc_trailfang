package probe;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Wall;

/** A three-block centre lane. The control 'deck' adds the same two supports, but no railing. */
enum BridgeRail {
    OPEN(null, 0), DECK(null, 0), SLAB(Material.BLACKSTONE_SLAB, .5),
    CURB(Material.BLACKSTONE, 1), BARS(Material.IRON_BARS, 1),
    FENCE(Material.CRIMSON_FENCE, 1.5), WALL(Material.BLACKSTONE_WALL, 1.5),
    DOUBLE(Material.BLACKSTONE, 2), TRIPLE(Material.BLACKSTONE, 3);

    final Material block;
    final double height;

    BridgeRail(Material block, double height) {
        this.block = block;
        this.height = height;
    }

    static BridgeRail selected(String floor) {
        String value = System.getProperty("body.rail");
        if (value == null) return null;
        if (!floor.equals("WIDE") && !floor.equals("CROSSWIDE"))
            throw new IllegalArgumentException("Rail comparison requires a three-block crossing");
        return valueOf(value);
    }

    private BlockData shape(int x) {
        BlockData data = block.createBlockData();
        // Physics is off while building a lane. Connect only to actual neighbours.
        if (data instanceof MultipleFacing links) {
            for (BlockFace f : links.getAllowedFaces())
                links.setFace(f, f == BlockFace.WEST && x > 4 || f == BlockFace.EAST && x < 13);
        } else if (data instanceof Wall wall) {
            wall.setHeight(BlockFace.WEST, x > 4 ? Wall.Height.LOW : Wall.Height.NONE);
            wall.setHeight(BlockFace.EAST, x < 13 ? Wall.Height.LOW : Wall.Height.NONE);
            wall.setUp(x == 4 || x == 13);
        }
        return data;
    }

    void place(FieldProbe.Lane lane) {
        if (this == OPEN) return;
        for (int side : new int[]{-2, 2}) {
            lane.fill(4, 13, -1, side, side, Material.BLACKSTONE);
            if (block == null) continue;
            for (int x = 4; x <= 13; x++) {
                lane.world.getBlockAt(x, FieldProbe.Y, lane.z + side).setBlockData(shape(x), false);
                for (int h = 1; h < height && block == Material.BLACKSTONE; h++)
                    lane.block(x, h, side, block);
            }
        }
    }

    // Re-read the actual voxel shapes at release, including the two open ends.
    void verify(FieldProbe.Lane lane) {
        double gap = 5;
        for (int side : new int[]{-2, 2}) {
            for (int x = 4; x <= 13; x++) {
                var base = lane.world.getBlockAt(x, FieldProbe.Y-1, lane.z+side);
                if (this == OPEN ? !base.isEmpty() : base.getType() != Material.BLACKSTONE)
                    throw new IllegalStateException("Unexpected support at " + base.getLocation());
                double top = 0;
                double inner = 1;
                for (int y = 0; y < 3; y++) {
                    var at = base.getRelative(0, 1+y, 0);
                    if (at.isEmpty()) continue;
                    if (at.getType() != block) throw new IllegalStateException("Unexpected rail at " + at.getLocation());
                    for (var part : at.getCollisionShape().getBoundingBoxes()) {
                        top = Math.max(top, y + part.getMaxY());
                        inner = Math.min(inner, side > 0 ? part.getMinZ() : 1-part.getMaxZ());
                    }
                }
                if (Math.abs(top-height) > .0001) throw new IllegalStateException(name() + " height " + top);
                if (x == 8) gap -= 1-inner;
            }
        }
        lane.app.getLogger().info("BODY_RAIL " + lane.kind + " " + lane.run + " " + name()
                + " " + height + " " + (this == OPEN ? 3 : gap));
    }
}
