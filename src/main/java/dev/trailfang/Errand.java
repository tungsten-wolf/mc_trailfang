package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import java.util.EnumSet;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** What a guard has left its post for: an animal to hunt, food on the ground, a partner, a place to hide, see {@link Exile}, or a raid, see {@link Vendetta}. {@link Wild} decides, the goal walks. */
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
    /** After that place, for a wolf that first leads somebody astray. */
    Location then;
    int turns;
    /** How many times in a row there was no way at all. */
    int lost;
    /** One that has just been driven away stays in sight for a while. */
    boolean bold;
    /** Food on the ground. */
    final Item meal;
    final Vendetta.Raid raid;
    /** On a raid: whom to bite. Then there is no place. */
    final LivingEntity victim;
    boolean struck;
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

    /** Whoever catches up gets bitten, and the wolf runs on while they stagger. */
    private static final double CAUGHT = 3.2;
    private static final int SNAP = 14;
    private long turned = -100;

    /**
     * A pursuer right behind the wolf hits it at every step. It turns round once the blow has been spent, bites and is
     * gone before the next one.
     */
    private boolean snap(Companion c, Player p, Location from, Pathfinder nav, long now) {
        double gap = from.distance(p.getLocation());
        boolean on = now - this.turned < SNAP;
        if (gap > CAUGHT + (on ? .8 : 0) || now < c.nextAttack || p.isBlocking() || PursuitPolicy.ranged(p, c)
            || !c.wolf.hasLineOfSight(p) || CombatRules.waitHit(c, p) || !CombatRules.pvpAllowed(p.getWorld())
            || Might.body(c).lasts(Might.held(p), null) < 2) {
            this.turned = -100;
            return false;
        }
        if (!on) {
            // Between two turns it runs.
            if (now < this.nextTurn || p.getAttackCooldown() > .6 && gap > 2) return false;
            this.turned = now;
            this.nextTurn = now + 30;
        }
        c.wolf.lookAt(p, 60, 40);
        if (nav.hasPath()) nav.stopPathfinding();
        if (Tactics.touches(c.wolf, p)) {
            c.nextAttack = now + c.app.cfg.attackTicks;
            this.turned = -100;
            c.app.wild.bite(c, p);
            return true;
        }
        return Precision.steer(c.wolf, p.getLocation(), Pace.WALK);
    }

    private long nextTurn;

    Errand(Wild.Camp camp, Animals to, boolean hunt, long now) {
        this.camp = camp;
        this.hunt = hunt;
        this.since = now;
        this.place = null;
        this.meal = null;
        this.raid = null;
        this.victim = null;
        this.turn(to, now);
    }

    Errand(Wild.Camp camp, Item meal, long now) {
        this.camp = camp;
        this.hunt = false;
        this.since = now;
        this.place = null;
        this.meal = meal;
        this.raid = null;
        this.victim = null;
        this.turn(null, now);
    }

    Errand(Vendetta.Raid raid, Location place, LivingEntity victim, long now) {
        this.camp = null;
        this.hunt = false;
        this.since = now;
        this.place = place;
        this.meal = null;
        this.raid = raid;
        this.victim = victim;
        this.turn(null, now);
    }

    Errand(Location place, long now) {
        this.camp = null;
        this.hunt = false;
        this.since = now;
        this.place = place;
        this.meal = null;
        this.raid = null;
        this.victim = null;
        this.turn(null, now);
    }

    /** What it walks to, unless that is a place. */
    Entity aim() {
        return this.victim != null ? this.victim : this.meal != null ? this.meal : this.to;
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
        private boolean dodging;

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
            return c.errand != null && c.free() && c.wolf.getTarget() == null && !c.motion.airborne()
                // Without its owner the goal for sitting would hold it next to the lava.
                && (c.escape != null ? c.goal != null && c.wolf.isOnGround() && c.goal.canStart() : c.errand.place != null ? c.errand.place.getWorld() == c.wolf.getWorld() : c.errand.aim().isValid() && c.errand.aim().getWorld() == c.wolf.getWorld());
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
            if (c.escape != null) {
                this.dodging = true;
                c.goal.tick();
                return;
            }
            this.stopDodging();
            Wolf w = c.wolf;
            long now = c.app.time;
            Pathfinder nav = w.getPathfinder();
            Location from = w.getLocation(), at = e.place != null ? e.place : e.aim().getLocation();
            if (e.place != null && e.raid == null && c.exile != null) {
                if (e.watchUntil >= now) {
                    if (nav.hasPath()) nav.stopPathfinding();
                    return;
                }
                var pursuer = c.app.wild.exile.pursuer(c);
                if (pursuer != null && e.snap(c, pursuer, from, nav, now)) return;
                if (pursuer != null) {
                    if (e.escape == null) e.escape = new FlightPath();
                    if (e.escape.run(c, pursuer, from, at, nav, now)) {
                        e.nextPath = now;
                        return;
                    }
                }
            }
            if (e.aim() != null) w.lookAt(e.aim(), 30, 30);
            LivingEntity prey = e.hunt ? e.to : e.victim;
            if (prey != null && Tactics.touches(w, prey) && w.hasLineOfSight(prey)) {
                if (nav.hasPath()) nav.stopPathfinding();
                if (now >= c.nextAttack && !CombatRules.waitHit(c, prey)) {
                    c.nextAttack = now + c.app.cfg.attackTicks;
                    c.app.wild.bite(c, prey);
                }
                return;
            }
            double gap = from.distance(at);
            if (prey == null && gap < (e.raid != null ? 2.5 : e.place != null ? 0.4 : e.meal != null ? 0.7 : 1.4)) {
                if (nav.hasPath()) nav.stopPathfinding();
                return;
            }
            if (now < e.nextPath || !c.app.reservePath()) return;
            FarRoute.Leg leg = c.far.find(c, nav, from, at, p -> p != null);
            if (leg.deferred()) return;
            e.nextPath = now + (gap < SPRING ? 5 : 15);
            e.lost = leg.path() == null ? e.lost + 1 : 0;
            if (leg.path() != null) nav.moveTo(leg.path(), Pace.WALK);
        }

        private void stopDodging() {
            if (!this.dodging) return;
            this.dodging = false;
            this.pet.goal.stop();
        }

        @Override
        void end() {
            this.stopDodging();
            this.pet.wolf.getPathfinder().stopPathfinding();
        }
    }
}
