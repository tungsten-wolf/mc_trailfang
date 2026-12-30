package probe;

import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * A mock client's unaided movement over nearby walkable ground. Uses its last
 * sighting of the monster and local blocks, never targeting, attack clocks,
 * other wolves' decisions, or future observations. No position corrections.
 */
final class TeamPilot {
    private static final int DIRECTIONS = 16;
    private final TeamLane lane;
    private final World world;
    private final Fake player;
    private final int hand, reaction;
    private final String profile = System.getProperty("team.motion");
    private int decide = 2, recoiling = -1;
    private double dx, dz;
    private Vec3 packet;
    private Location last;
    double ax, az;
    String action = "READY";

    TeamPilot(TeamLane lane) {
        this.lane = lane;
        world = lane.world;
        player = lane.owner;
        hand = lane.run % 4 < 2 ? 1 : -1;
        reaction = 4 + lane.run / 2 % 4;
        player.onMotion = movement -> packet = movement;
    }

    void hit(int t) { recoiling = Math.max(recoiling, t + 8); }

    void input(int t) {
        ax = az = 0;
        player.drain();
        if (player.bukkit.isDead()) {
            action = "DEAD";
            return;
        }
        // A server hit on a player can send the client its new velocity and
        // then restore the server copy. Receive the last packet once, exactly
        // as sent. Do not add the impulse a second time or cancel its Y speed.
        if (packet != null) {
            Vec3 before = player.nms.getDeltaMovement();
            lane.event(t, "VELOCITY", -2, -1, packet.x, packet.y, packet.z,
                    before.x, before.y, before.z);
            player.nms.setDeltaMovement(packet);
            if (packet.horizontalDistance() > .18 || packet.y > .1) hit(t);
            packet = null;
        }
        if (lane.mob.isDead() || !lane.mob.isValid()) {
            action = "CLEAR";
            return;
        }
        if (t >= decide) {
            if (player.bukkit.hasLineOfSight(lane.mob)) {
                last = lane.mob.getLocation();
                player.look(lane.mob.getEyeLocation());
            }
            choose(last == null ? lane.approach() : last, t);
            decide = t + reaction;
        }
        Vec3 v = player.nms.getDeltaMovement();
        if (t <= recoiling || player.bukkit.getNoDamageTicks() > 10) {
            action = "HIT";
            return;
        }
        if (!player.nms.onGround() || Math.abs(v.y) > .1 || v.horizontalDistance() > .17) {
            action = "DRIFT";
            return;
        }
        if (dx == 0 && dz == 0 || !floor(player.bukkit.getX()+dx*.63, player.bukkit.getY(), player.bukkit.getZ()+dz*.63)) {
            action = "EDGE";
            decide = t + 1;
            return;
        }
        boolean sprint = !profile.equals("walk") && t >= reaction + (profile.equals("late") ? 14 : 0);
        action = sprint ? "RUN" : "WALK";
        double gain = sprint ? .121 : .095;
        ax = gain*dx;
        az = gain*dz;
        player.nms.setDeltaMovement(v.add(ax, 0, az));
    }

    // Sight a turn every 4..7 ticks. Prefer open space and a perpendicular
    // exit. The threat line is free to move straight through our old position.
    private void choose(Location enemy, int t) {
        double x = player.bukkit.getX(), y = player.bukkit.getY(), z = player.bukkit.getZ();
        double ex = x-enemy.getX(), ez = z-enemy.getZ(), gap = Math.max(.001, Math.hypot(ex, ez));
        double best = -Double.MAX_VALUE, bx = 0, bz = 0;
        for (int i = 0; i < DIRECTIONS; i++) {
            double angle = Math.PI*2*i/DIRECTIONS, u = Math.cos(angle), w = Math.sin(angle);
            double distance = 0, room = 0;
            for (int k = 1; k <= 7; k++) {
                double a = x+u*k*.5, b = z+w*k*.5;
                if (!floor(a,y,b)) break;
                distance = k*.5;
                if (floor(a-.76*w,y,b+.76*u)) room++;
                if (floor(a+.76*w,y,b-.76*u)) room++;
            }
            if (distance < .5) continue;
            double away = (ex*u+ez*w)/gap;
            double lateral = hand*(ex*w-ez*u)/gap;
            double weight = gap < 4 ? 3.3 : gap <= 6 ? 1.65 : gap < 10 ? .10 : -1.4;
            double score = weight*away + (gap<4 ? 1.25 : 1.8)*lateral + .91*(dx*u+dz*w)
                + .14*room + .62*distance - (distance<1.5 ? 4 : 0);
            if (lane.junction() && Math.abs(z-lane.z-.5)<7.8) {
                score += 5.5*(-lane.side*w) - 2*Math.abs(x+u*1.65-6.5);
            }
            if (score > best) {
                best = score;
                bx = u;
                bz = w;
            }
        }
        dx = bx;
        dz = bz;
    }

    private boolean floor(double x, double y, double z) {
        int a = Location.locToBlock(x), b = Location.locToBlock(y+.05), c = Location.locToBlock(z);
        Material below = world.getBlockAt(a,b-1,c).getType();
        return below.isOccluding() && below != Material.MAGMA_BLOCK
            && world.getBlockAt(a,b,c).getType().isAir() && world.getBlockAt(a,b+1,c).getType().isAir();
    }
}
