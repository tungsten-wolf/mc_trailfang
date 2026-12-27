package probe;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Levelled;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.BoundingBox;
import static probe.FieldProbe.Y;

/** Trials count only arrival on foot. The world has a long clear fall under every intentional gap. */
final class TrailLane extends FieldProbe.Lane {
    final boolean spill;
    final boolean running;
    final int placeAt;
    final int sign;
    int end = 0;
    double side;
    boolean started;
    TrailLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = (run & 1) == 0 ? 1 : -1;
        running = kind.equals("RUNFIRE") || kind.equals("RUNFLOW");
        placeAt = running ? 3 + run % 7 : 4;
        spill = switch (kind) {
            case "RUNFIRE", "RUNFLOW", "UNDERFOOT", "FOOTSTEP", "DRIFTING", "SPILL", "TRICKLE", "FALLING", "SPLASH" -> true;
            default -> false;
        };
    }

    @Override int length() { return spill ? 124 : 146; }

    private void stream(int x, int y, int k, int level) {
        var lava = (Levelled)Material.LAVA.createBlockData();
        lava.setLevel(level);
        world.getBlockAt(x, Y+y, z+k).setBlockData(lava, false);
    }

    @Override void build() {
        if (spill) { deck(-9, 20, 7); return; }
        deck(-6, 4, 2);
        switch (kind) {
            case "SLABLIP", "SLABRISE", "TOPSLAB", "SNOWSTEP", "THINSTONE", "STAIRWAY", "BEND",
                    "NARROWSTEP", "LOWCEILING", "HIGH" -> {
                deck(5, 22, 2);
                end = 1;
                fill(5, 22, 0, -2, 2, Material.STONE);
                switch (kind) {
                    case "SLABLIP", "SLABRISE" -> {
                        fill(2, 4, 0, -2, 2, Material.STONE_SLAB);
                        fill(5, 7, 1, -2, 2, Material.STONE_SLAB);
                        if (kind.equals("SLABRISE")) {
                            fill(8, 22, 1, -2, 2, Material.STONE);
                            fill(8, 11, 2, -2, 2, Material.STONE_SLAB);
                            end = 2;
                        }
                    }
                    case "TOPSLAB" -> {
                        for (int i = -2; i <= 2; i++) {
                            var slab = (org.bukkit.block.data.type.Slab)Material.STONE_SLAB.createBlockData();
                            slab.setType(org.bukkit.block.data.type.Slab.Type.TOP);
                            world.getBlockAt(5, Y, z+i).setBlockData(slab, false);
                        }
                    }
                    case "SNOWSTEP" -> {
                        for (int x = 5; x <= 6; x++) for (int i = -2; i <= 2; i++) {
                            var snow = (org.bukkit.block.data.type.Snow)Material.SNOW.createBlockData();
                            snow.setLayers(7);
                            world.getBlockAt(x, Y, z+i).setBlockData(snow, false);
                        }
                    }
                    case "THINSTONE" -> fill(5, 5, 0, -2, 2, Material.MUD);
                    case "STAIRWAY" -> {
                        for (int h = 1; h <= 4; h++) fill(5+h*2, 22, h, -2, 2, Material.STONE);
                        end = 5;
                    }
                    case "BEND" -> {
                        for (int h = 0; h < 3; h++) fill(4, 6, h, Math.min(-2*sign, 0), Math.max(-2*sign, 0), Material.STONE);
                        for (int h = 1; h < 4; h++) fill(8, 10, h, Math.min(2*sign, 0), Math.max(2*sign, 0), Material.STONE);
                    }
                    case "NARROWSTEP" -> {
                        for (int h = -1; h <= 0; h++) for (int k : new int[]{-2, -1, 1, 2})
                            fill(2, 10, h, k, k, Material.AIR);
                    }
                    case "LOWCEILING" -> fill(3, 8, 3, -2, 2, Material.STONE);
                    case "HIGH" -> {
                        fill(5, 22, 1, -2, 2, Material.STONE);
                        end = 2;
                    }
                }
            }
            case "STEP", "LOW", "DOUBLE", "STAIR" -> {
                deck(5, 22, 2);
                if (kind.equals("LOW")) {
                    for (int k = -2; k <= 2; k++) {
                        block(4, 0, k, Material.STONE_SLAB);
                        block(5, 0, k, Material.STONE);
                        block(6, 0, k, Material.STONE);
                        block(6, 1, k, Material.STONE_SLAB);
                    }
                } else if (kind.equals("STAIR")) {
                    for (int h = 0; h <= 4; h++) fill(4+h, 8, h, -2, 2, Material.STONE);
                    fill(9, 22, 4, -2, 2, Material.STONE);
                    end = 5;
                } else {
                    fill(4, 5, 0, -2, 2, Material.STONE);
                    if (kind.equals("DOUBLE")) fill(8, 9, 0, -2, 2, Material.STONE);
                }
            }
            case "IGNITE", "POUR", "GUSH", "SCORCH", "FLASH", "FAULT", "TSUNAMI", "SPARK",
                    "BROKEN", "BREACH", "LATEHOLE", "SHUT" -> deck(gapEnd(),22,3);
            case "WALLSPARK", "RIMSPARK", "HEATSPARK" -> {
                deck(7,22,3);
                if (kind.equals("WALLSPARK")) for (int h=0; h<=2; h++) fill(7,10,h,sign,sign,Material.STONE);
                else for (int i=1; i<=3; i++) fill(7,10,-1,i*sign,i*sign,kind.equals("RIMSPARK") ? Material.AIR : Material.LAVA);
            }
            case "JUMP", "TWO", "TOOWIDE", "CHIN", "CLOSED" -> {
                deck(switch (kind) { case "TWO", "CHIN" -> 7; case "TOOWIDE" -> 8; default -> 6; }, 22, 2);
                if (kind.equals("CLOSED")) fill(4, 7, 2, -2, 2, Material.STONE);
                if (kind.equals("CHIN")) fill(7, 9, 0, -2, 2, Material.STONE);
            }
            case "UP", "DOWN", "HALF" -> {
                end = kind.equals("DOWN") ? -1 : kind.equals("UP") ? 1 : 0;
                fill(6, 22, end-1, -2, 2, Material.STONE);
                if (kind.equals("HALF")) fill(6, 9, 0, -2, 2, Material.STONE_SLAB);
            }
            case "TWICE", "OFFSET", "ZIG" -> {
                int dz = kind.equals("TWICE") ? 0 : sign * 2;
                fill(6, 7, -1, dz-1, dz+1, Material.STONE);
                if (kind.equals("ZIG")) {
                    fill(9, 10, -1, -1, 1, Material.STONE);
                    deck(12, 22, 2);
                } else {
                    fill(10, 22, -1, dz-2, dz+2, Material.STONE);
                    side = dz;
                }
            }
            case "DIKE" -> {
                deck(5, 22, 2);
                for (int face : new int[]{-1,1}) {
                    fill(-4, 20, 0, face * 2, face * 2, Material.LAVA);
                    for (int h = 0; h <= 1; h++) fill(-4, 20, h, face, face, Material.STONE);
                }
            }
            case "FIRE", "SOURCE", "FLOW", "BANK", "PIT", "CURTAIN", "FLAME" -> {
                deck(5, 22, 6);
                fill(0, 4, -1, -6, 6, Material.STONE);
                if (kind.equals("FIRE")) fill(5, 6, 0, -1, 1, Material.FIRE);
                if (kind.equals("SOURCE")) fill(5, 6, 0, -1, 1, Material.LAVA);
                if (kind.equals("FLOW")) for (int k = -2; k <= 2; k++) stream(5, 0, k, 4);
                if (kind.equals("BANK")) {
                    fill(5, 7, -1, -2, 2, Material.AIR);
                    fill(5, 7, -2, -2, 2, Material.LAVA);
                }
                if (kind.equals("PIT")) {
                    fill(5, 6, -1, -6, 6, Material.AIR);
                    fill(5, 6, -3, -6, 6, Material.LAVA);
                }
                if (kind.equals("CURTAIN")) for (int y = 0; y <= 3; y++) stream(6, y, sign, 8);
                if (kind.equals("FLAME")) for (int i = 3; i <= 9; i++) block(i, 0, sign, Material.SOUL_FIRE);
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    @Override void spawn() throws Exception {
        owner = fake(0, spill ? -1.5 : 1.5, 0);
        wolf = pet(.46 + .04 * (run % 4), (run % 5) * .03 * sign);
        wolf.setAware(false);
    }

    private int gapEnd() {
        return kind.equals("SCORCH") || kind.equals("TSUNAMI") || kind.endsWith("SPARK")
            || kind.equals("LATEHOLE") || kind.equals("SHUT") ? 7 : 6;
    }

    private double lightAt() {
        return switch (kind) {
            case "IGNITE","POUR","GUSH","SCORCH","BROKEN" -> .35;
            case "FLASH","TSUNAMI","BREACH" -> .94;
            case "FAULT","SPARK","WALLSPARK","RIMSPARK","HEATSPARK","LATEHOLE","SHUT" -> 1.23;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    @Override void play(int t) {
        if (t == 1) wolf.setAware(true);
        if (t == 1 && !spill) owner.place(16.5, Y + end, z+.5+side, true);
        if (!started && wolf.getY()-Y > lightAt() && !wolf.isOnGround() && wolf.getX() > 3 && wolf.getX() < gapEnd()) {
            started = true;
            if (kind.equals("BROKEN") || kind.equals("BREACH") || kind.equals("LATEHOLE")) {
                block(gapEnd(),-1,0,Material.AIR);
                block(gapEnd(),-3,0,Material.LAVA);
            } else if (kind.equals("SHUT")) {
                for (int h = 0; h <= 2; h++) block(gapEnd(),h,0,Material.STONE);
            } else if (kind.equals("GUSH") || kind.equals("TSUNAMI")) stream(gapEnd(),0,0,4);
            else block(gapEnd(),0,0,kind.equals("POUR") || kind.equals("FAULT") ? Material.LAVA : Material.FIRE);
            shots++;
        }
        // Request an ordinary walk once, towards the dry tile the first flow will occupy.
        // No velocity, position or health overrides. Vary angle and timing around the fluid update.
        if (kind.equals("DRIFTING") && t == 26 + run % 9 || kind.equals("FOOTSTEP") && t == 1 + run % 3) {
            guard++;
            if (wolf.getPathfinder().moveTo(at(.5 + (run / 9 % 3 - 1) * .72, 0, sign), 1.15)) self++;
        }
        if (running && t == 1) {
            guard++;
            if (wolf.getPathfinder().moveTo(at(.5 + (run / 7 % 3 - 1) * .80, 0, 4 * sign), 1.15)) self++;
        }
        if (spill && t == placeAt) {
            switch (kind) {
                case "RUNFIRE" -> block(0, 0, 2 * sign, (run & 2) == 0 ? Material.FIRE : Material.SOUL_FIRE);
                case "RUNFLOW" -> stream(0, 0, 2 * sign, 4);
                case "UNDERFOOT" -> wolf.getLocation().getBlock().setType(Material.LAVA, true);
                case "FOOTSTEP", "TRICKLE" -> stream(0, 0, sign, 3);
                case "SPILL", "DRIFTING" -> world.getBlockAt(0, Y, z + 2 * sign).setType(Material.LAVA, true);
                case "SPLASH" -> world.getBlockAt(0, Y, z + sign).setType(Material.LAVA, true);
                case "FALLING" -> world.getBlockAt(0, Y+3, z).setType(Material.LAVA, true);
            }
            var placed = switch (kind) {
                case "UNDERFOOT" -> wolf.getLocation().getBlock();
                case "SPILL", "DRIFTING", "RUNFIRE", "RUNFLOW" -> world.getBlockAt(0, Y, z + 2 * sign);
                case "FALLING" -> world.getBlockAt(0, Y + 3, z);
                default -> world.getBlockAt(0, Y, z + sign);
            };
            if (running) {
                if (placed.getType().isAir()) throw new IllegalStateException(kind + " missing heat");
                shots++;
            }
            if (wolf.getBoundingBox().overlaps(BoundingBox.of(placed))) hazard++;
            started = true;
        }
    }

    // A server can introduce heat directly inside a moving body, after the AI has already run.
    @Override void hurt(EntityDamageEvent event, int tick) {
        super.hurt(event, tick);
        if (spill && tick == placeAt && event.getEntity() == wolf
                && (event.getCause() == EntityDamageEvent.DamageCause.LAVA
                    || event.getCause() == EntityDamageEvent.DamageCause.FIRE)) struck++;
    }

    void flow(BlockFromToEvent event) {
        if (event.getBlock().getType() == Material.LAVA) shots++;
    }

    @Override void sample(int t) {
        super.sample(t);
        if (!wolf.isValid()) return;
        Location pos = wolf.getLocation();
        if (ports == 0 && reached < 0 && (spill ? started && pos.distanceSquared(at(.5, 0, 0)) > 4 : pos.getX() >= 12)) reached = t;
        if (started && t >= 4 && pos.distanceSquared(at(.5, 0, 0)) < .95) blocked++;
        if (pos.getX() >= 4.98 && pos.getX() < 6.9 && pos.getY() > Y + .1 && kind.equals("PIT")) hazard++;
        if (t >= 10 && ports == 0 && reached < 0 && !spill && ground
                && Math.hypot(wolf.getVelocity().getX(), wolf.getVelocity().getZ()) < .02) blocked++;
    }
}
