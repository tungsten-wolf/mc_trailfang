package probe;

import org.bukkit.Material;
import org.bukkit.block.data.type.Slab;

/** A half-block rise every four cells along the dominant attack axis.
 * Both sides level off after four rises. "up" means the wolf starts facing uphill. */
final class SpearCourse {
    private final int grade;
    private final boolean xAxis;
    private final int direction;

    SpearCourse(int grade, double angle) {
        this.grade = grade;
        xAxis = Math.abs(Math.cos(angle)) >= Math.abs(Math.sin(angle));
        direction = (xAxis ? Math.cos(angle) : Math.sin(angle)) < 0 ? -1 : 1;
    }

    int halfSteps(int x, int dz) {
        int along = direction * (xAxis ? x - 13 : dz);
        return grade * Math.clamp(Math.floorDiv(along + 2, 4), -4, 4);
    }

    double support(double x, double dz, double radius) {
        int highest = -4;
        for (int i : new int[]{-1, 1}) {
            int blockX = (int)Math.floor(x + i * radius);
            int blockZ = (int)Math.floor(.5 + dz + i * radius);
            highest = Math.max(highest, halfSteps(blockX, blockZ));
        }
        return highest * .5;
    }

    void build(FieldProbe.Lane lane, boolean lights) {
        var bottom = (Slab)Material.SMOOTH_STONE_SLAB.createBlockData();
        bottom.setType(Slab.Type.BOTTOM);
        int left = FieldProbe.WIDE ? -25 : -12, right = FieldProbe.WIDE ? 51 : 43;
        int half = FieldProbe.WIDE ? 38 : 23;
        for (int x = left; x <= right; x++) for (int z = -half; z <= half; z++) {
            int step = halfSteps(x,z);
            int full = Math.floorDiv(step,2);
            boolean odd = (step & 1) != 0;
            Material base = Material.STONE;
            if (lights) {
                int u = Math.abs(x-13), v = Math.abs(z);
                base = u%5==0 && v%5==0 ? Material.SEA_LANTERN
                    : z==0 || x==13 ? Material.SMOOTH_STONE
                    : u%5==0 || v%5==0 ? Material.STONE : Material.ANDESITE;
                if (x==left || x==right || v==half) base = (x+z)%3==0 ? Material.SEA_LANTERN : Material.WARPED_PLANKS;
            }
            for (int h = -3; h <= 1; h++) {
                var block = lane.world.getBlockAt(x, FieldProbe.Y+h, lane.z+z);
                if (h == full && odd) {
                    if (!block.getBlockData().matches(bottom)) block.setBlockData(bottom, false);
                } else {
                    Material target = h == full-1 ? base : h < full ? Material.STONE : Material.AIR;
                    if (block.getType() != target) block.setType(target, false);
                }
            }
        }
    }
}
