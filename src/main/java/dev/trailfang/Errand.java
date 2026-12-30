package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import java.util.EnumSet;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Wolf;

/** What a guard has left its post for: an animal to hunt, a partner, or a place to hide, see {@link Exile}. {@link Wild} decides, the goal walks. */
final class Errand {
    /** How close partners stay together before a pup is born, as in the game. */
    static final double CLOSE = 3;
    private static final int GIVE_UP = 160;
    /** Closer than this the way is looked for more often. The pace is that of every guard on its feet. */
    private static final double SPRING = 9;

    final Wild.Camp camp;
    final boolean hunt;
    final long since;
    /** The animal, or the partner. */
    Animals to;
    /** Where a wolf runs to. Then there is no animal. */
    final Location place;
    long together = -1;
    private double best = Double.MAX_VALUE;
    private long bestAt;
    private long nextPath;
    private FlightPath escape;
    private long watchUntil = -1;
    private long contact = -200;
    void seen(long now) { contact = now; }
    boolean listening(long now) { return now - contact < 45; }
    void watch(long now) {
        watchUntil = now;
        bestAt = now;
        nextPath = now;
    }
    void carry(Companion c, long now) {
        if (escape != null) escape.carry(c, now);
    }

    Errand(Wild.Camp camp, Animals to, boolean hunt, long now) {
        this.camp = camp;
        this.hunt = hunt;
        this.since = now;
        this.place = null;
        this.turn(to, now);
    }

    Errand(Location place, long now) {
        this.camp = null;
        this.hunt = false;
        this.since = now;
        this.place = place;
        this.turn(null, now);
    }

    void turn(Animals to, long now) {
        this.to = to;
        this.best = Double.MAX_VALUE;
        this.bestAt = now;
        this.nextPath = now;
    }

    /** Whether the wolf has not come any closer for a while. */
    boolean stuck(double gap, long now) {
        if (gap < this.best - 1 || gap <= CLOSE) {
            this.best = Math.min(gap, this.best);
            this.bestAt = now;
        }
        return now - this.bestAt > GIVE_UP;
    }

    static final class Walk extends WolfGoal {
        private final Companion pet;

        private Walk(Companion c) {
            super(c);
            this.pet = c;
        }

        private static GoalKey<Wolf> key(Companion c) {
            return GoalKey.of(Wolf.class, new NamespacedKey(c.app, "errand"));
        }

        /** Before the game's own goal for sitting, which holds every wolf whose owner is not there. */
        static void install(MobGoals goals, Companion c) {
            goals.addGoal(c.wolf, 1, new Walk(c));
        }

        static void remove(MobGoals goals, Companion c) {
            goals.removeGoal(c.wolf, key(c));
        }

        @Override
        public GoalKey<Wolf> getKey() {
            return key(this.pet);
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return EnumSet.of(GoalType.MOVE, GoalType.LOOK);
        }

        @Override
        boolean canStart() {
            Companion c = this.pet;
            if (GuardPatrol.marching(c)) return true;
            return c.errand != null && c.free() && c.escape == null && c.wolf.getTarget() == null && !c.motion.airborne()
                && (c.errand.place != null ? c.errand.place.getWorld() == c.wolf.getWorld() : c.errand.to.isValid() && c.errand.to.getWorld() == c.wolf.getWorld());
        }

        @Override
        void run() {
            Companion c = this.pet;
            if (GuardPatrol.marching(c)) {
                c.patrol.walk(c.app.time);
                return;
            }
            Errand e = c.errand;
            if (e == null) return;
            Wolf w = c.wolf;
            long now = c.app.time;
            Pathfinder nav = w.getPathfinder();
            Location from = w.getLocation(), at = e.place != null ? e.place : e.to.getLocation();
            if (e.place != null && c.exile != null) {
                if (e.watchUntil >= now) {
                    if (nav.hasPath()) nav.stopPathfinding();
                    return;
                }
                var pursuer = c.app.wild.exile.pursuer(c);
                if (pursuer != null) {
                    if (e.escape == null) e.escape = new FlightPath();
                    if (e.escape.run(c, pursuer, from, at, nav, now)) {
                        e.nextPath = now;
                        return;
                    }
                }
            }
            if (e.to != null) w.lookAt(e.to, 30, 30);
            if (e.hunt && Tactics.touches(w, e.to) && w.hasLineOfSight(e.to)) {
                if (nav.hasPath()) nav.stopPathfinding();
                if (now >= c.nextAttack) {
                    c.nextAttack = now + c.app.cfg.attackTicks;
                    c.app.wild.bite(c, e.to);
                }
                return;
            }
            double gap = from.distance(at);
            if (!e.hunt && gap < (e.place != null ? 0.4 : 1.4)) {
                if (nav.hasPath()) nav.stopPathfinding();
                return;
            }
            if (now < e.nextPath || !c.app.reservePath()) return;
            FarRoute.Leg leg = c.far.find(c, nav, from, at, p -> p != null);
            if (leg.deferred()) return;
            e.nextPath = now + (gap < SPRING ? 5 : 15);
            if (leg.path() != null) nav.moveTo(leg.path(), Pace.WALK);
        }

        @Override
        void end() {
            this.pet.wolf.getPathfinder().stopPathfinding();
        }
    }
}
