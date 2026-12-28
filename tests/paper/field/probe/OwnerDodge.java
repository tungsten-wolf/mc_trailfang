package probe;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.Random;
import org.bukkit.entity.Mob;

/** A player without a client. Plan a short strafe from an observed approach.
 * Never query the wolf AI, target, attack timer, damage formula or future positions. */
final class OwnerDodge {
    static final String HEADER = "scene,run,tick,profile,cue,index,delay,span,rest,hand,back,action,ax,az,"
        + "x,y,z,ground,hurt,headingX,headingZ,gap,approach,raised";
    private static final String PROFILE = System.getProperty("trial.owner_dodge");
    private final boolean running, busy;
    private final boolean walking = "walk".equals(PROFILE);
    private final Random dice;
    private int cue = -100, index, delay, span, rest, hand;
    private double back, x, z, headingX, headingZ, gap, approach, ax, az;
    private boolean raised;
    private String action = "STILL";

    static boolean enabled() { return PROFILE != null; }

    OwnerDodge(String kind, int run) {
        running = kind.endsWith("RUN");
        busy = kind.endsWith("BUSY");
        // Independent of the server's RNG. A given setup has the same sequence
        // of response times and left/right choices even if the fight diverges.
        dice = new Random(107_863L * run + 31L * kind.substring(kind.startsWith("PIG") ? 3 : 5).hashCode());
    }

    // Observe after the player tick. A cue at t cannot affect input until t + delay.
    void see(EntryLane lane, Mob foe, int t) {
        var player = lane.owner.bukkit;
        raised = false;
        gap = approach = 0;
        if (!foe.isValid() || foe.isDead() || player.isDead()) return;
        double dx = player.getX() - foe.getX(), dz = player.getZ() - foe.getZ();
        gap = Math.hypot(dx, dz);
        if (gap < .01) return;
        if (t == 1) {
            // In the moving control, use a short ordinary walk across the
            // initial line, or towards the enemy in the head-on test only.
            int side = (lane.run & 1) == 0 ? 1 : -1;
            headingX = walking && !running ? -side*dz / gap : -dx / gap;
            headingZ = walking && !running ?  side*dx / gap : -dz / gap;
            lane.owner.look(foe.getEyeLocation());
        }
        var mount = foe.getVehicle();
        var v = (mount == null ? foe : mount).getVelocity();
        approach = (dx*v.getX() + dz*v.getZ()) / gap;
        raised = foe.hasActiveItem();
        if (t < cue + delay + span + rest || gap > 5.8 || !raised
                || approach < .04 || !player.hasLineOfSight(foe)) return;
        cue = t;
        index++;
        delay = 4 + dice.nextInt(5) + (busy ? 2 : 0) + (dice.nextInt(4) == 0 ? 4 : 0)
            + ("late".equals(PROFILE) ? 4 : 0);
        span = 7 + dice.nextInt(5);
        rest = 10 + dice.nextInt(8);
        hand = dice.nextBoolean() ? 1 : -1;
        back = .1 + .45 * dice.nextDouble();
        // Keep that one direction for the whole response, even if the mob turns.
        double side = hand * Math.sqrt(1 - back*back);
        x = (dx*back - dz*side) / gap;
        z = (dz*back + dx*side) / gap;
    }

    // Apply a bounded ground input BEFORE the ordinary server tick. Let the
    // server handle speed decay, collisions, pushes, airtime and contact damage.
    void input(EntryLane lane, int t) {
        ax = az = 0;
        action = "STILL";
        var owner = lane.owner;
        var p = owner.bukkit;
        if (p.isDead()) return;
        boolean respond = !"hold".equals(PROFILE);
        boolean step = respond && t >= cue + delay && t < cue + delay + span;
        boolean moving = t > 1 && (running ? t <= 30 : walking && t <= 15);
        boolean approach = moving && lane.ownerHits == 0 && (!respond || index == 0 || t < cue + delay && index == 1);
        if (!step && !approach) return;
        double dx = step ? x : headingX, dz = step ? z : headingZ;
        var velocity = owner.nms.getDeltaMovement();
        if (!owner.nms.onGround() || Math.abs(velocity.y) > .1 || p.getNoDamageTicks() > 10
                || Math.hypot(velocity.x, velocity.z) > .17) {
            action = "PUSH";
            return;
        }
        // Exactly half a block below can lie on the top boundary of the next
        // lower full block. Sample just inside it on the half-step course.
        double floor = lane.slope == null ? .5 : .51;
        if (!p.getLocation().add(dx*1.65, -floor, dz*1.65).getBlock().getType().isSolid()) {
            action = "EDGE";
            return;
        }
        action = step ? "DODGE" : walking ? "WALK" : "RUN";
        double input = step || walking ? .095 : .121;
        ax = input * dx;
        az = input * dz;
        owner.nms.setDeltaMovement(velocity.add(ax, 0, az));
    }

    void record(EntryLane lane, int t, BufferedWriter out) throws IOException {
        if (t > 1 && cue != t && action.equals("STILL") && t > cue + delay + span) return;
        var p = lane.owner.bukkit;
        out.write(lane.kind + "," + lane.run + "," + t + "," + PROFILE + "," + cue + "," + index + ","
            + delay + "," + span + "," + rest + "," + hand + "," + back + "," + action + "," + ax + "," + az
            + "," + p.getX() + "," + (p.getY() - FieldProbe.Y) + "," + (p.getZ() - lane.z - .5)
            + "," + (lane.owner.nms.onGround() ? 1 : 0) + "," + p.getNoDamageTicks() + "," + x + "," + z
            + "," + gap + "," + approach + "," + (raised ? 1 : 0) + "\n");
    }
}
