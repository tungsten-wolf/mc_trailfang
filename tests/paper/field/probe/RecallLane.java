package probe;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.ItemStack;
import static probe.FieldProbe.Y;

final class RecallLane extends FieldProbe.Lane {
    final boolean wings, flying;
    Zombie mob;
    org.bukkit.entity.Wolf mate, third;
    final int altitude;

    RecallLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        wings = switch (kind) {
            case "WINGS", "GLIDE", "SHELF", "EMBERS", "NOSPOT", "STALE", "HIGHGLIDE", "CRUISE",
                 "ICEPAD", "LEAVES", "DROPTREE", "OVERHANG", "ISLAND", "DRIFT", "WINGWALL" -> true;
            case "WALL", "OPEN", "INTACT", "SEAT", "LEASH", "DOOR", "PLAIN", "DETACHED",
                 "PACKWALL", "BLOCKED", "NEARWALL", "SWITCH", "SIEGED", "LONGOPEN", "CANCELLED", "GLASS" -> false;
            default -> throw new IllegalArgumentException(kind);
        };
        flying = kind.equals("GLIDE") || kind.equals("STALE") || kind.equals("HIGHGLIDE")
                || kind.equals("CRUISE") || kind.equals("DRIFT");
        altitude = !flying ? 0 : kind.equals("HIGHGLIDE") ? 152 : kind.equals("CRUISE") ? 105 : 16;
    }

    boolean travel() { return wings && !kind.equals("WINGWALL") || kind.equals("PLAIN"); }

    @Override int length() { return travel() || kind.equals("SIEGED") ? 110 : 56; }

    @Override void build() {
        if (travel()) {
            deck(-6, 3, 4);
            switch (kind) {
                case "SHELF", "EMBERS", "NOSPOT", "STALE" -> {
                    deck(22, 33, 0);
                    if (kind.equals("EMBERS")) {
                        deck(22, 33, 2);
                        for (int i = 22; i <= 33; i++) for (int z : new int[]{-2, 2})
                            block(i, 0, z, Material.SOUL_FIRE);
                    }
                    if (!kind.equals("NOSPOT") && !kind.equals("STALE")) deck(10, 16, 4);
                }
                case "ICEPAD", "LEAVES", "DROPTREE", "OVERHANG" -> {
                    deck(10,16,4);
                    if (kind.equals("OVERHANG")) {
                        deck(22,34,5);
                        fill(22,34,4,-5,5,Material.LAVA);
                    } else if (kind.equals("ICEPAD")) fill(22,34,-1,-5,5,Material.BLUE_ICE);
                    else {
                        // Isolate the surface policy from random leaf decay under the owner.
                        var leaves = (org.bukkit.block.data.type.Leaves)Material.OAK_LEAVES.createBlockData();
                        leaves.setPersistent(true);
                        for (int i=22; i<=34; i++) for (int k=-5; k<=5; k++)
                            world.getBlockAt(i,Y-1,z+k).setBlockData(leaves,false);
                    }
                }
                case "ISLAND" -> { deck(12,14,1); block(28,-1,0,Material.STONE); }
                case "DRIFT" -> deck(8,42,6);
                default -> deck(16, 39, 7);
            }
        } else {
            deck(-5, kind.equals("LONGOPEN") ? 36 : 15, 6);
            if (!kind.equals("OPEN") && !kind.equals("LONGOPEN"))
                for (int y = 0; y <= 4; y++) fill(4,4,y,-6,6,kind.equals("GLASS") ? Material.GLASS : Material.STONE);
            if (kind.equals("BLOCKED")) {
                fill(5,15,-1,-6,6,Material.LAVA);
                block(8,-1,0,Material.STONE);
            }
        }
    }

    @Override void spawn() throws Exception {
        super.spawn();
        if (wings) owner.bukkit.getInventory().setChestplate(new ItemStack(Material.ELYTRA));
        if (kind.equals("SEAT")) wolf.setSitting(true);
        if (kind.equals("LEASH")) wolf.setLeashHolder(owner.bukkit);
        if (kind.equals("PACKWALL")) { mate = pet(.5,2); third = pet(.5,-2); }
    }

    @Override void play(int t) {
        if (t == 1) {
            if (travel()) owner.place(28.5, Y + altitude, z+.5, !flying);
            else owner.place(kind.equals("LONGOPEN") ? 28.5 : kind.equals("NEARWALL") ? 5.5 : 8.5, Y, z+.5, true);
        }
        if (flying) {
            double px = kind.equals("DRIFT") ? Math.min(39,10+t*.38) : 28.5;
            owner.place(px, Y+altitude, z+.5, false);
            owner.bukkit.setGliding(true);
            if (owner.bukkit.isGliding()) guard++;
        }
        if (kind.equals("DROPTREE") && t == 24) fill(22,34,-1,-5,5,Material.AIR);
        if (kind.equals("STALE") && t == 50) deck(10, 16, 4);
        if (!travel() && !kind.equals("INTACT") && t == 4) {
            mob = world.spawn(at(kind.equals("LONGOPEN") ? 30.1 : kind.equals("NEARWALL") ? 7.1 : 10.1, 0, 0), Zombie.class, e -> {
                e.setAdult();
                e.setAware(kind.equals("SIEGED"));
                if (kind.equals("SIEGED")) e.getEquipment().clear();
                e.setPersistent(true);
            });
            actors.add(mob);
            mob.setTarget(owner.bukkit);
            owner.bukkit.setNoDamageTicks(0);
            if (!kind.equals("SIEGED")) owner.bukkit.damage(3, mob);
            if (kind.equals("DETACHED")) mob.remove();
        }
        if (kind.equals("SIEGED") && ownerHits > 0 && guard == 0) guard = t-1;
        if (kind.equals("SWITCH") && t == 7) mob.setTarget(wolf);
        if (mate != null && t == length()) {
            helped = mate.getX() > 5 ? 1 : 0;
            self = third.getX() > 5 ? 1 : 0;
        }
        if (kind.equals("DOOR") && t == 7) for (int y = 0; y <= 2; y++) block(4, y, 0, Material.AIR);
        if (reached < 0 && wolf.getX() > (travel() ? 9 : 5.2)) reached = t;
    }

    @Override void port(Location end, int tick) {
        super.port(end, tick);
        int x = end.getBlockX(), y = end.getBlockY(), z = end.getBlockZ();
        boolean lower = kind.equals("DROPTREE") && tick > 24 && y == world.getMinHeight()+4
            && owner.bukkit.getY() < Y - 65 && x >= 20;
        boolean ok = x >= (travel() ? 9 : 5) && (y == Y || lower);
        Material expected = lower ? Material.GRASS_BLOCK : Material.STONE;
        if (wings) {
            for (int i = -1; i <= 1; i++) for (int k = -1; k <= 1; k++) {
                ok &= world.getBlockAt(x+i, y-1, z+k).getType() == expected;
                for (int dy = 0; dy <= 1; dy++) ok &= world.getBlockAt(x+i, y+dy, z+k).getType().isAir();
            }
            if (kind.equals("EMBERS") || kind.equals("OVERHANG")) ok &= x < 20;
        }
        if (lower && ok) helped++;
        if (Boolean.getBoolean("trace") && (!ok || kind.equals("DROPTREE")))
            app.getLogger().info("LAND " + kind + " " + run + " " + tick + " at=" + end.toVector()
                + " ground=" + world.getBlockAt(x,y-1,z).getType() + " owner=" + owner.bukkit.getLocation().toVector());
        if (!ok) unsafe++;
    }
}
