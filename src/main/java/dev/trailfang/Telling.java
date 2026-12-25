package dev.trailfang;

import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import java.util.EnumSet;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/**
 * A guard that tells its owner about a visitor, the way a dog would.
 *
 * It stays seated, looks at the owner, growls once and then stares at the place where it happened.
 * After a fight that cost a packmate it whines instead. It waits while the owner sneaks, and as long
 * as it has anything else to do.
 */
final class Telling extends WolfGoal {
    static final int LENGTH = 64;
    private static final double NEAR = 10;
    private static final int VOICE = 6, TURN = 14;
    private final Companion pet;
    private GuardLog.Entry entry;
    private long since;
    private boolean voiced;

    private Telling(Companion c) {
        super(c);
        this.pet = c;
    }

    private static GoalKey<Wolf> key(Companion c) {
        return GoalKey.of(Wolf.class, new NamespacedKey(c.app, "telling"));
    }

    /** Before begging and looking around, after everything that moves the wolf. */
    static void install(MobGoals goals, Companion c) {
        goals.addGoal(c.wolf, 5, new Telling(c));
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
        return EnumSet.of(GoalType.LOOK);
    }

    private boolean calm() {
        Wolf w = this.pet.wolf;
        return w.isSitting() && w.isValid() && !w.isDead() && Reputation.ready(this.pet);
    }

    @Override
    boolean canStart() {
        GuardLog log = this.pet.app.guardLog;
        if (log == null || !log.waiting(this.pet.ownerId, this.pet.wolf.getLocation(), this.pet.app.time) || !this.calm()) return false;
        Player owner = this.pet.owner();
        return owner != null && owner.isOnline() && !owner.isDead() && owner.getGameMode() != GameMode.SPECTATOR && !owner.isSneaking()
            && owner.getWorld() == this.pet.wolf.getWorld() && owner.getLocation().distanceSquared(this.pet.wolf.getLocation()) <= NEAR * NEAR
            && this.pet.wolf.hasLineOfSight(owner);
    }

    @Override
    boolean canContinue() {
        return this.entry != null && this.pet.app.time - this.since < LENGTH && this.calm();
    }

    @Override
    void begin() {
        this.entry = this.pet.app.guardLog.tell(this.pet.ownerId, this.pet.wolf.getLocation(), this.pet.app.time);
        this.since = this.pet.app.time;
        this.voiced = false;
    }

    @Override
    void run() {
        if (this.entry == null) return;
        Wolf w = this.pet.wolf;
        long now = this.pet.app.time, age = now - this.since;
        Player owner = this.pet.owner();
        if (age < TURN && owner != null && owner.getWorld() == w.getWorld()) {
            w.lookAt(owner, 30, 25);
        } else {
            w.lookAt(place(w.getEyeLocation(), this.entry.x, this.entry.y + 1, this.entry.z), 12, 20);
        }
        if (age >= VOICE && !this.voiced) {
            this.voiced = true;
            if (this.entry.lost > 0) {
                this.pet.nextWhine = 0;
                this.pet.cueWhine(now);
            } else {
                this.pet.nextGrowl = 0;
                this.pet.cueGrowl(now);
            }
        }
    }

    /** A point that way, close enough for the head not to stare at the ground or the sky. */
    static Location place(Location eye, double x, double y, double z) {
        double dx = x - eye.getX(), dz = z - eye.getZ(), flat = Math.hypot(dx, dz);
        if (flat < 0.5) return eye.clone().add(eye.getDirection().setY(0).multiply(4));
        double dy = Math.clamp((y - eye.getY()) / flat, -0.4, 0.4);
        return new Location(eye.getWorld(), eye.getX() + dx / flat * 4, eye.getY() + dy * 4, eye.getZ() + dz / flat * 4);
    }

    @Override
    void end() {
        this.entry = null;
    }
}
