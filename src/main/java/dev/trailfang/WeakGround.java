package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.damage.DamageType;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import java.util.EnumSet;

/**
 * Ground that hurts a little: magma blocks, campfires and sweet berry bushes.
 *
 * A wolf keeps off it, and a ring of magma used to be a wall. A few steps over it cost one or
 * two points of health, which is less than one blow. So it may be crossed when there is
 * something to gain on the other side. Nobody stops on it, and fire, lava, cobwebs, cactus
 * and withering roses stay as they were.
 */
final class WeakGround {
    /** The most of it on one way, in blocks: two burns, or three. */
    static final double WIDEST = 4.5;
    /** Ticks for which a wolf that has set out does not turn back at the first burn. */
    private static final int SETTLED = 8;

    private WeakGround() {
    }

    static boolean is(Material type) {
        return switch (type) {
            case MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, SWEET_BERRY_BUSH -> true;
            default -> false;
        };
    }

    /** Whether this wolf may step on it: allowed, and with the health to spare. */
    static boolean fit(Companion c) {
        double health = c.wolf.getHealth(), most = c.maxHP();
        return c.app.cfg.weakGround && !c.retreating && c.wolf.getFireTicks() <= 0 && health >= Math.max(8, most * 0.4);
    }

    // Keep the ordinary health reserve even after two points of contact damage.
    static boolean spare(double hp,double maximum) {
        return hp>=Math.max(10,maximum*.4+2);
    }

    // A low roof can make a safe jump impossible. Commit only to a short level strip, with
    // solid ground under the whole body and a clear exit. Never treat another hazard as magma.
    static boolean stride(Companion c,Location from,Location end,double dx,double dz,double speed) {
        if (!fit(c) || !c.wolf.isOnGround() || Math.abs(from.getY()-from.getBlockY())>.001) return false;
        boolean fresh=spare(c.wolf.getHealth(),c.maxHP());
        var crossing=c.goal.crossing;
        if (!fresh && !crossing.finishing(c.app.time) || c.app.hazards.lavaMoves(from)) return false;
        int y=from.getBlockY();
        double half=c.wolf.getWidth()*.5+.04, distance=Math.sqrt(Step.horizontal(from,end));
        double first=-1, last=-1;
        var world=from.getWorld();
        for (int n=0; n<=25; n++) {
            double r=n*.18;
            if (r>distance-1) return false;
            var q=from.clone().add(dx*r,0,dz*r);
            if (!Traversal.loaded(q) || !world.getWorldBorder().isInside(q)) return false;
            boolean warm=false;
            for (int i=Location.locToBlock(q.getX()-half);i<=Location.locToBlock(q.getX()+half);i++)
                for (int k=Location.locToBlock(q.getZ()-half);k<=Location.locToBlock(q.getZ()+half);k++) {
                    if (!world.isChunkLoaded(i>>4,k>>4)) return false;
                    var base=CollisionPlane.sample(world,i,y-1,k);
                    var body=CollisionPlane.sample(world,i,y,k);
                    var roof=CollisionPlane.sample(world,i,y+1,k);
                    // A berry bush slows even a healthy wolf enough to take repeated damage.
                    if (!base.fullCube() || base.danger && base.type!=Material.MAGMA_BLOCK
                            || Landing.sculkTrigger(base.type) || !body.air
                            || roof.danger || roof.liquid || base.type==Material.SLIME_BLOCK
                            || base.type==Material.HONEY_BLOCK) return false;
                    warm |= base.type==Material.MAGMA_BLOCK;
                }
            if (warm) {
                if (first<0) first=r;
                if (first>1.25 || r-first>2.84) return false;
                last=r;
            } else if (last>=0 && r-last>=.70) {
                // The first hit can take a wolf below the entry threshold. Let it finish
                // the same crossing, never commit the remaining reserve to another strip.
                if (!fresh && (first>0 || !crossing.sameExit(q))) return false;
                if (first>0 && c.app.cfg.jump && LowStep.overhead(c,from,q,from.getY()+.6)) return false;
                // A short dry detour around a patch costs less than taking a hit.
                if (first>.001 && (around(c,from,dx,dz,r,2.65) || around(c,from,dx,dz,r,-2.65))) {
                    return c.goal.route.begin(c,from,end,speed,c.wolf.getTarget()!=null,true);
                }
                if (Traversal.surface(c,q,.01,.01)==null || !c.motion.safeCombatPath(from,q)
                        || !world.getNearbyLivingEntities(q,.42,.65,e -> e!=c.wolf).isEmpty()) return false;
                if (!SurfaceRun.order(c,q,speed)) return false;
                Pack.state(c).daring=c.app.time;
                crossing.arm(c.app.time,q);
                return true;
            }
        }
        return false;
    }

    private static boolean around(Companion c,Location from,double dx,double dz,double length,double side) {
        var entry=from.clone().add(-dz*side,0,dx*side);
        var exit=entry.clone().add(dx*length,0,dz*length);
        if (!Footing.clear(from,entry) || !LowStep.clearance(c,from,entry,from.getY(),from.getY()+c.wolf.getHeight())
                || Traversal.walk(c,exit,from.clone().add(dx*length,0,dz*length),false)==null) return false;
        for (double r=0; r<=length; r+=.5) {
            var q=from.clone().add(dx*r-dz*side,0,dz*r+dx*side);
            if (!Traversal.loaded(q) || Traversal.surface(c,q,.05,.05)==null || under(q)) return false;
        }
        return true;
    }

    /**
     * A hit from magma normally hands MOVE to vanilla panic, which can choose the other side
     * of the strip again. Only for a hit on a checked crossing, keep the usual tracking goal
     * above panic while that damage source is remembered. A different hit cancels the handoff.
     */
    static final class Continue extends WolfGoal {
        private final Companion pet;
        private long armed=-100, hit=-100;
        private Location exit;
        Continue(Companion c) { super(c); pet=c; }

        private boolean finishing(long now) { return now-hit<=12 && exit!=null; }

        private boolean sameExit(Location q) {
            return exit!=null && exit.getWorld()==q.getWorld() && exit.distanceSquared(q)<.36;
        }

        private void arm(long now,Location q) {
            if (!finishing(now)) exit=q;
            armed=now;
        }

        void damaged(EntityDamageEvent event) {
            long now=pet.app.time;
            hit=-100;
            if (now-armed>2) return;
            // Paper also reports hot_floor as CONTACT. Cactus and other contact damage must
            // not qualify, even if the wolf was just crossing a strip of magma.
            DamageType source=event.getDamageSource().getDamageType();
            if (source==DamageType.HOT_FLOOR) hit=now;
        }

        @Override public GoalKey<Wolf> getKey() {
            return GoalKey.of(Wolf.class,new org.bukkit.NamespacedKey(pet.app,"weak_ground"));
        }

        @Override public EnumSet<GoalType> getTypes() { return pet.goal.getTypes(); }

        @Override boolean canStart() {
            long now=pet.app.time;
            return now-hit<=40 && exit!=null && exit.getWorld()==pet.wolf.getWorld()
                && fit(pet) && pet.sitHome==null && pet.escape==null
                && pet.kite==null && pet.intercept==null && !pet.emergencyRescue && !pet.restricted
                && !pet.transferring && !pet.motion.airborne() && !pet.sidestep.leads(now)
                && !pet.shoved.on(pet.wolf,now) && !pet.piglin.dodging(now) && !pet.ownerSneaking()
                && !pet.wolf.isInWater() && !pet.wolf.isInLava() && !(pet.wolf.getTarget() instanceof Player)
                && pet.owner()!=null && pet.owner().getWorld()==pet.wolf.getWorld() && pet.free();
        }

        @Override void run() {
            if (pet.goal.canStart()) pet.goal.run();
            else if (pet.goal.busy()) pet.goal.end();
        }

        @Override void end() { pet.goal.end(); hit=armed=-100; exit=null; }
    }

    /** Whether the wolf would stand on it here, and not beside it over an edge. */
    static boolean under(Location at) {
        Location feet = at.clone().add(0, 0.001, 0);
        return Traversal.loaded(feet) && (is(feet.getBlock().getType()) || is(feet.subtract(0, 1, 0).getBlock().getType()));
    }

    /** Whether the heat around this body is only of the weak kind, and the wolf is there on purpose. */
    static boolean settled(Companion c, Location at) {
        if (c.motion!=null && c.motion.overWeak() && only(c,at)) return true;
        Pack.State s = Pack.data.get(c);
        return s != null && c.app.time - s.daring <= SETTLED && fit(c) && only(c, at);
    }

    /** Whether this body comes down onto it. Holding it back in the air would leave the wolf floating there. */
    static boolean falls(Companion c, Location from, Location to) {
        return c.app.cfg.weakGround && to.getY() < from.getY() - 0.01 && only(c, to);
    }

    private static boolean only(Companion c, Location at) {
        World world = at.getWorld();
        double half = c.wolf.getWidth() * 0.5 + 0.05;
        int y = Location.locToBlock(at.getY() + 0.001);
        for (int i = Location.locToBlock(at.getX() - half); i <= Location.locToBlock(at.getX() + half); i++) {
            for (int k = Location.locToBlock(at.getZ() - half); k <= Location.locToBlock(at.getZ() + half); k++) {
                if (!world.isChunkLoaded(i >> 4, k >> 4)) return false;
                for (int j = y - 1; j <= y + 1; j++) {
                    Material type = world.getBlockAt(i, j, k).getType();
                    if (!is(type) && (Footing.hot(type) || Landing.danger(type) && type != Material.COBWEB && type != Material.POINTED_DRIPSTONE)) return false;
                }
            }
        }
        return true;
    }

    /**
     * Straight off it by the shortest way, if possible on the side of the opponent. No path starts
     * on such ground, so a wolf that lost its way in the middle of it would stay there and burn.
     * This does not wait for the shared search time: it is a few short lines, and the paws are hot.
     */
    static boolean leave(Companion c, Location from) {
        double half = c.wolf.getWidth() * 0.5 + 0.05;
        if (!c.app.cfg.weakGround || !c.wolf.isOnGround() || c.wolf.isInWater() || !Traversal.loaded(from)
            || !Footing.heat(from.getWorld(), from.getX(), from.getY(), from.getZ(), half) || !only(c, from)) return false;
        HitboxMeshes meshes = c.app.boldMeshes;
        long start = System.nanoTime();
        Location foe = c.wolf.getTarget() instanceof Player p && p.getWorld() == from.getWorld() ? p.getLocation() : from, best = null;
        try {
            HitboxMesh mesh = meshes.of(from.getWorld(), c.app.time);
            double least = Double.MAX_VALUE;
            for (int n = 0; n < 16; n++) {
                double dx = Math.cos(n * Math.PI / 8), dz = Math.sin(n * Math.PI / 8);
                for (double r = 0.4; r <= WIDEST; r += 0.3) {
                    HitboxMesh.Rect floor = mesh.find(from.getX() + dx * r, from.getY(), from.getZ() + dz * r, 0);
                    if (floor == null) continue;
                    Location to = new Location(from.getWorld(), from.getX() + dx * r, floor.y, from.getZ() + dz * r);
                    double cost = r + 0.2 * to.distance(foe);
                    if (cost >= least) break;
                    if (c.hazardAt(to) || !mesh.walk(MeshRoute.point(from), MeshRoute.point(to))) continue;
                    least = cost;
                    best = to;
                    break;
                }
            }
        } finally {
            meshes.charge(start);
        }
        if (best == null) return false;
        if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        return Precision.steer(c.wolf, best, Pace.WALK);
    }
}
