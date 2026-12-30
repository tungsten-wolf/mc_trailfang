package dev.trailfang;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.BubbleColumn;
import org.bukkit.util.BoundingBox;

/** What one block state means to the body of a wolf. Immutable, so that every thread may read it. */
final class AtlasCell {
    static final double[] NONE = {};
    static final AtlasCell AIR = new AtlasCell(NONE, false, false, false, false, false, 1);
    /** Not loaded, outside of the world or impossible to judge. */
    static final AtlasCell CLOSED = new AtlasCell(new double[]{0, 0, 0, 1, 1, 1}, true, false, false, false, true, 1);

    /** Six numbers for each collision box, relative to the block. */
    final double[] boxes;
    final boolean danger;
    final boolean water;
    /** A column of bubbles that rises. */
    final boolean lift;
    final boolean climb;
    /** Fences, walls and panes. They hold a wolf, but no path leads over them. */
    final boolean poor;
    final boolean cube;
    final boolean clear;
    /** Ground that slows a walk down. */
    final double drag;

    private AtlasCell(double[] boxes, boolean danger, boolean water, boolean lift, boolean climb, boolean poor, double drag) {
        this.boxes = boxes;
        this.danger = danger;
        this.water = water;
        this.lift = lift;
        this.climb = climb;
        this.poor = poor;
        this.drag = drag;
        this.clear = boxes.length == 0 && !danger && !water;
        this.cube = !danger && !poor && boxes.length == 6 && boxes[0] == 0 && boxes[1] == 0 && boxes[2] == 0
            && boxes[3] == 1 && boxes[4] == 1 && boxes[5] == 1;
    }

    /** Tests describe a block by its boxes. */
    static AtlasCell shape(double... boxes) {
        return new AtlasCell(boxes, false, false, false, false, false, 1);
    }

    static final AtlasCell WATER = new AtlasCell(NONE, false, true, false, false, false, 1);
    static final AtlasCell LADDER = new AtlasCell(NONE, false, false, false, true, false, 1);
    static final AtlasCell HOT = new AtlasCell(NONE, true, false, false, false, false, 1);
    static final AtlasCell FIRE = new AtlasCell(NONE, true, false, false, false, false, 1);
    static final AtlasCell LAVA = new AtlasCell(NONE, true, false, false, false, false, 1);
    static final AtlasCell FLOW = new AtlasCell(NONE, true, false, false, false, false, 1);

    /**
     * Shapes that depend on the place or on a block entity would make the server look at the live world.
     * Those are never asked for their shape. They count as solid and unfit to stand on.
     */
    private static boolean restless(Material m) {
        return m == Material.MOVING_PISTON || m == Material.PISTON_HEAD || m == Material.BAMBOO || m == Material.BAMBOO_SAPLING
            || m == Material.POINTED_DRIPSTONE || m == Material.SCAFFOLDING || m == Material.POWDER_SNOW
            || m.name().endsWith("SHULKER_BOX");
    }

    static AtlasCell of(BlockData data, Location any) {
        Material m = data.getMaterial();
        if (m.isAir()) return AIR;
        // Retain the identity of open flames and lava in the worker's immutable
        // snapshot. They need a dry shoulder even though they have no solid shape.
        if (m==Material.LAVA) return data instanceof Levelled liquid && liquid.getLevel()!=0 ? FLOW : LAVA;
        if (m==Material.FIRE) return FIRE;
        if (m==Material.SOUL_FIRE) return HOT;
        boolean danger = Landing.danger(m);
        if (restless(m)) return new AtlasCell(CLOSED.boxes, danger, false, false, false, true, 1);
        boolean lift = false;
        if (data instanceof BubbleColumn column) {
            if (column.isDrag()) danger = true;
            else lift = true;
        }
        boolean water = m == Material.WATER || lift || data instanceof Waterlogged w && w.isWaterlogged()
            || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || m == Material.KELP || m == Material.KELP_PLANT;
        List<BoundingBox> found = List.copyOf(data.getCollisionShape(any).getBoundingBoxes());
        double[] boxes = found.isEmpty() ? NONE : new double[6 * found.size()];
        int i = 0;
        for (BoundingBox b : found) {
            boxes[i++] = b.getMinX();
            boxes[i++] = b.getMinY();
            boxes[i++] = b.getMinZ();
            boxes[i++] = b.getMaxX();
            boxes[i++] = b.getMaxY();
            boxes[i++] = b.getMaxZ();
        }
        String n = m.name();
        boolean poor = n.endsWith("_FENCE") || n.endsWith("_FENCE_GATE") || n.endsWith("_WALL") || n.endsWith("_PANE")
            || n.endsWith("_DOOR") || n.endsWith("_BARS") || n.endsWith("CHAIN") || m == Material.SLIME_BLOCK
            || data instanceof Openable o && o.isOpen();
        double drag = m == Material.SOUL_SAND ? 1.8 : m == Material.HONEY_BLOCK ? 2.5 : 1;
        return new AtlasCell(boxes, danger, water, lift, Tag.CLIMBABLE.isTagged(m), poor, drag);
    }
}
