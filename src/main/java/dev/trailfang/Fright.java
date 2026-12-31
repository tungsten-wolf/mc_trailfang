package dev.trailfang;

import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import com.destroystokyo.paper.entity.ai.VanillaGoal;
import java.util.EnumSet;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;

/**
 * The game's own panic, but not after a fire that is out. It remembers the last burn for two seconds, which {@link Fire}
 * keeps in check while the wolf burns. Once the flames are gone it sent a wolf that was safe already off at a gallop.
 */
final class Fright extends WolfGoal {
    private static final int PRIORITY = 1;
    private final Companion c;
    private final Goal<Tameable> vanilla;

    private Fright(Companion c, Goal<Tameable> vanilla) {
        super(c);
        this.c = c;
        this.vanilla = vanilla;
    }

    static void install(MobGoals goals, Companion c) {
        if (c.fright != null) return;
        var own = goals.getGoals(c.wolf, VanillaGoal.TAMABLE_ANIMAL_PANIC);
        if (own == null || own.size() != 1) return;
        Goal<Tameable> panic = own.iterator().next();
        goals.removeGoal(c.wolf, VanillaGoal.TAMABLE_ANIMAL_PANIC);
        c.fright = new Fright(c, panic);
        goals.addGoal(c.wolf, PRIORITY, c.fright);
    }

    static void remove(MobGoals goals, Companion c) {
        if (c.fright == null) return;
        goals.removeGoal(c.wolf, c.fright);
        goals.addGoal(c.wolf, PRIORITY, c.fright.vanilla);
        c.fright = null;
    }

    /** Whether the last thing that hurt was the wolf's own fire, and nothing here would set it alight again. */
    static boolean over(DamageCause cause, int fireTicks, boolean danger) {
        return fireTicks <= 0 && !danger && (cause == DamageCause.FIRE || cause == DamageCause.FIRE_TICK || cause == DamageCause.LAVA);
    }

    private boolean calm() {
        var last = this.c.wolf.getLastDamageCause();
        return last != null && over(last.getCause(), this.c.wolf.getFireTicks(), this.c.hazardAt(this.c.wolf.getLocation()));
    }

    @Override
    public GoalKey<Wolf> getKey() {
        return GoalKey.of(Wolf.class, new NamespacedKey(this.c.app, "fright"));
    }

    @Override
    public EnumSet<GoalType> getTypes() {
        return EnumSet.copyOf(this.vanilla.getTypes());
    }

    @Override
    boolean canStart() {
        return this.vanilla.shouldActivate() && !this.calm();
    }

    @Override
    boolean canContinue() {
        return this.vanilla.shouldStayActive() && !this.calm();
    }

    @Override
    void begin() {
        this.vanilla.start();
    }

    @Override
    void run() {
        this.vanilla.tick();
    }

    @Override
    void end() {
        this.vanilla.stop();
        if (this.calm()) this.c.wolf.getPathfinder().stopPathfinding();
    }
}
