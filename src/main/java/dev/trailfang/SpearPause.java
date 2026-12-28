package dev.trailfang;

import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

/** A long thrust has actually ended. Never infer a release just from a timer. */
final class SpearPause {
    private int opponent;
    private long seen = -100, lowered = -100, stepped = -100;
    private Material spear;

    static boolean nearEnd(int used, int delay, int damage, int push) {
        return damage > 0 && used > delay && (long)used + 3 >= (long)delay + Math.max(damage, push);
    }

    boolean ready(int id, long now) {
        return id == opponent && spear != null && lowered >= 0 && now >= lowered && now - lowered < 12
            && now >= seen && now - seen <= 1;
    }

    void sample(int id, long now, Material item, boolean active, boolean ending) {
        if (id != opponent || item != spear || now - seen > 1 || now < seen || active) {
            opponent = 0;
            lowered = -100;
            spear = null;
        }
        if (active && ending && item != null) {
            opponent = id;
            spear = item;
        } else if (!active && opponent == id && lowered == -100) {
            lowered = now;
        }
        seen = now;
    }

    private static Material held(Mob mob) {
        var equipment = mob.getEquipment();
        if (equipment == null) return null;
        var type = equipment.getItemInMainHand().getType();
        if (Rush.spear(type)) return type;
        type = equipment.getItemInOffHand().getType();
        return Rush.spear(type) ? type : null;
    }

    void observe(Companion c, long now) {
        if (!(c.wolf.getTarget() instanceof Mob mob) || mob.isDead() || !mob.isValid()
                || mob.getWorld() != c.wolf.getWorld()
                || !c.app.cfg.meleeEntry || c.app.cfg.hitboxMeshCombat) {
            opponent = 0;
            return;
        }
        int id = mob.getEntityId();
        if (!mob.hasActiveItem() && opponent != id) {
            opponent = 0;
            return;
        }
        boolean using = mob.hasActiveItem();
        Material type = using ? mob.getActiveItem().getType() : held(mob);
        if (type == null || !Rush.spear(type)) {
            opponent = 0;
            return;
        }
        boolean ending = false;
        if (using) {
            var weapon = mob.getActiveItem().getData(DataComponentTypes.KINETIC_WEAPON);
            if (weapon != null && weapon.damageConditions() != null)
                ending = nearEnd(mob.getActiveItemUsedTime(), weapon.delayTicks(),
                    weapon.damageConditions().maxDurationTicks(),
                    weapon.knockbackConditions() == null ? 0 : weapon.knockbackConditions().maxDurationTicks());
        }
        if ((ending || !using) && !c.wolf.hasLineOfSight(mob)) {
            opponent = 0;
            return;
        }
        sample(id, now, type, using, ending);
    }

    // Check the first stride even when the MOVE goal skips this tick. Only the
    // assigned, visible enemy is eligible. Never attack from this callback.
    boolean stride(Companion c, long now) {
        if (lowered < 0 || !(c.wolf.getTarget() instanceof Mob mob) || !ready(mob.getEntityId(),now)
                || !mob.getUniqueId().equals(c.focus) || Tactics.touches(c.wolf,mob)) return false;
        Player owner = c.owner();
        if (owner == null || owner.getWorld() != c.wolf.getWorld()
                || !c.app.combat.eligible(c,owner,mob) || !approach(c,mob,c.wolf.getLocation(),now)) return false;
        if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        c.goal.steeredAt(mob,now);
        return true;
    }

    boolean approach(Companion c, Mob mob, Location at, long now) {
        if (!ready(mob.getEntityId(), now) || mob.hasActiveItem() || held(mob) != spear
                || c.piglin.dodging(now) || c.retreating || c.returningToOwner
                || c.wolf.getHealth() <= .5*c.maxHP() || c.escape != null || c.intercept != null
                || !MeleeEntry.ground(c,mob,true) || !c.wolf.hasLineOfSight(mob)) return false;
        Player owner = c.owner();
        if (owner == null || owner.getWorld() != at.getWorld() || owner.isSneaking()) return false;
        if (stepped == now) return true;
        var base = mob.getVehicle() == null ? mob : mob.getVehicle();
        double dx = mob.getX()-at.getX(), dz = mob.getZ()-at.getZ(), gap = Math.hypot(dx,dz);
        if (gap < .85 || gap > 6 || Math.abs(at.getY()-base.getY()) > .65) return false;
        // Aim for the near shoulder. Leave all attack timing to the ordinary goal.
        double x = dx/gap, z = dz/gap;
        double cross = x*(owner.getZ()-at.getZ()) - z*(owner.getX()-at.getX());
        var v = base.getVelocity();
        double drift = x*v.getZ()-z*v.getX();
        double side = Math.copySign(gap < 2 ? .57 : .31, Math.abs(drift) > .045 ? drift : -cross);
        double step = Math.sqrt(1-side*side);
        if (!MeleeEntry.spearStep(c, owner, at, step*x-side*z, step*z+side*x, Pace.WALK)) return false;
        stepped = now;
        c.observation.move(CombatObservation.Move.WALK,mob,now);
        c.observation.defense(CombatObservation.Defense.OPENING,now);
        return true;
    }
}
