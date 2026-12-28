package dev.trailfang;

import dev.trailfang.CombatObservation.Defense;
import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.ZombieHorse;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** A raised spear sweeps a segment from the eyes. Estimates never authorize a bite. */
final class SpearSpace {
    private SpearSpace() {}

    // Against the mount, recoil can alternate the sign of a near-zero
    // lateral velocity on every goal tick. Finish a short shoulder step.
    static final class Shoulder {
        private int target, side;
        private long last = -100;
        int prefer(int id, long now, double projected, double fallback) {
            if (target == id && now >= last && now - last <= 3 && Math.abs(projected) < .10) return side;
            return (Math.abs(projected) < .025 ? fallback : projected) < 0 ? -1 : 1;
        }
        void accepted(int id, long now, double across) {
            last = now;
            target = id;
            side = across < 0 ? -1 : 1;
        }
    }

    static boolean armed(Mob mob) {
        var gear = mob.getEquipment();
        return gear != null && (Rush.spear(gear.getItemInMainHand().getType())
            || Rush.spear(gear.getItemInOffHand().getType()));
    }

    static boolean active(Mob mob) {
        return mob.hasActiveItem() && Rush.spear(mob.getActiveItem().getType());
    }

    static boolean mounted(Mob mob) {
        return mob.getVehicle() instanceof ZombieHorse horse && horse.isOnGround()
            && !horse.isInWater() && !horse.isInLava();
    }

    // Bukkit exposes post-physics velocity. Approximate the last ground stride on ordinary
    // blocks. The server has its own motion samples and may aim its head independently.
    private static Vector motion(Entity e) {
        Entity vehicle = e.getVehicle();
        Entity body = vehicle == null ? e : vehicle;
        Vector v = body.getVelocity();
        if (body.isOnGround()) v.setY(0).multiply(1.75);
        return v;
    }

    // A pursuer may briefly come within reach just before the wolf meets
    // the spear. Project at most four strides to decide whether to wait.
    static boolean crossing(double dx, double dz, double vx, double vz, double reach) {
        double speedSq = vx*vx + vz*vz, closing = dx*vx + dz*vz;
        if (speedSq < .01 || closing <= 0) return false;
        double t = Math.min(4, closing / speedSq);
        return Math.hypot(dx - vx*t, dz - vz*t) <= reach;
    }

    static boolean soon(Companion c, Mob mob) {
        Vector v = motion(c.wolf).subtract(motion(mob));
        return crossing(mob.getX()-c.wolf.getX(), mob.getZ()-c.wolf.getZ(), v.getX(), v.getZ(),
                Tactics.meleeReach(c.wolf, mob));
    }

    static double relative(double attacker, double victim) {
        return 20 * Math.max(0, attacker - victim);
    }

    // Both the immediate sidestep and the decision to stop use the wolf's own
    // motion along the shaft. The projected speed can be negative.
    private static double receiving(Companion c, Vector dir) {
        return motion(c.wolf).dot(dir);
    }

    static double extent(double width, double height, double margin, double x, double y, double z) {
        return (.5 * width + margin) * (Math.abs(x) + Math.abs(z)) + (.5 * height + margin) * Math.abs(y);
    }

    // Positive only if the whole box is short of the first point on the ray. A ray starting
    // inside the victim can still hit. Allow for a glancing hit on the inflated box as well.
    static double room(double near, double middle, double half, double padded, boolean startInPadding) {
        return near - middle - (startInPadding ? half : padded);
    }

    record Window(double room, double end, double middle, double half, double side, double speed,
                  int waitTicks, int recovery, double bonus, double lateralX, double lateralZ) {
        boolean dangerous() {
            return room <= 0 && middle > 0 && Math.abs(side) <= .87 && waitTicks <= 6 && bonus >= 1
                && middle - half <= end + Math.clamp(speed / 20, .08, .62) * 5;
        }

        // At high closing speed the head can finish turning before the next stride.
        boolean turning(double gap) {
            return waitTicks <= 3 && speed >= 6 && room <= 0 && gap <= end + Math.min(1.6, speed * .18);
        }
    }

    static Window read(Companion c, Mob mob) {
        ItemStack item = mob.getActiveItem();
        var range = item.getData(DataComponentTypes.ATTACK_RANGE);
        var weapon = item.getData(DataComponentTypes.KINETIC_WEAPON);
        if (range == null || weapon == null) return null;
        var damage = weapon.damageConditions();
        int used = mob.getActiveItemUsedTime();
        int wait = weapon.delayTicks() - used;
        if (damage == null || -wait > damage.maxDurationTicks()) return null;

        var eye = mob.getEyeLocation();
        var dir = eye.getDirection();
        double flat = Math.hypot(dir.getX(), dir.getZ());
        if (flat < .08) return null;
        double x = -dir.getZ() / flat, z = dir.getX() / flat;
        double forward = motion(mob).dot(dir);
        double speed = relative(forward, receiving(c, dir));
        double near = range.minReach() * range.mobFactor();
        double end = range.maxReach() * range.mobFactor() + Math.max(0, forward);
        var box = c.wolf.getBoundingBox();
        var body = box.getCenter().subtract(eye.toVector());
        double middle = body.dot(dir);
        double half = extent(box.getWidthX(), box.getHeight(), 0, dir.getX(), dir.getY(), dir.getZ());
        double padded = extent(box.getWidthX(), box.getHeight(), range.hitboxMargin(),
            dir.getX(), dir.getY(), dir.getZ());
        // If already inside only the padding there is no forward entry into that enlarged box.
        boolean padding = middle + half < near && middle + padded >= near
            && box.expand(range.hitboxMargin()).contains(eye.toVector().add(dir.clone().multiply(near)));
        return new Window(room(near, middle, half, padded, padding), end, middle, padded,
            body.getX() * x + body.getZ() * z, speed, wait, Math.min(weapon.contactCooldownTicks(), used),
            Math.floor(speed * weapon.damageMultiplier()), x, z);
    }

    // Do not stop next to the rider while a bite cools down. Once the
    // horse has passed, take ordinary steps in its heading to stay alongside.
    private static boolean match(Companion c, Mob mob, Location at) {
        if (!(mob.getTarget() instanceof Player owner) || !c.ownedBy(owner)
                || owner.isSneaking() || owner.getWorld() != at.getWorld()
                || !mounted(mob) || !active(mob) || !MeleeEntry.ground(c, mob, true)
                || c.nextAttack <= c.app.time || !c.wolf.hasLineOfSight(mob)) return false;
        var v = mob.getVehicle().getVelocity();
        double speed = Math.hypot(v.getX(),v.getZ());
        if (speed < .062) return false;
        double x = v.getX()/speed, z = v.getZ()/speed;
        if (x*(owner.getX()-mob.getX()) + z*(owner.getZ()-mob.getZ()) < 1.25) return false;
        double pace = Math.clamp(speed / .19, .48, .85);
        double forward = (mob.getX()-at.getX())*x + (mob.getZ()-at.getZ())*z;
        if (forward > .45) pace = Math.min(Pace.WALK, pace+.18);
        if (!MeleeEntry.spearStep(c,owner,at,x,z,pace)) return false;
        c.observation.move(CombatObservation.Move.WALK, mob, c.app.time);
        return true;
    }

    static MeleeEntry.Step adjust(Companion c, Mob mob, Location at, long now, boolean contact) {
        if (c.piglin.dodging(now)) return MeleeEntry.Step.SHIFT;
        if (contact && mob.isInsideVehicle() && match(c, mob, at)) return MeleeEntry.Step.SHIFT;
        if (PiglinGuard.applies(c, mob)) return c.piglin.approach(c, mob, at, now, contact);
        if (!c.app.cfg.meleeEntry || mob.getTarget() != c.wolf || !c.solo || !active(mob)
                || c.app.combat.urgency.tracked(c.ownerId) || !MeleeEntry.ground(c, mob, true)
                || !c.wolf.hasLineOfSight(mob)) return MeleeEntry.Step.NORMAL;
        Player owner = c.owner();
        if (owner == null || owner.getWorld() != at.getWorld() || owner.isSneaking()) return MeleeEntry.Step.NORMAL;
        double dx = mob.getX() - at.getX(), dz = mob.getZ() - at.getZ(), gap = Math.hypot(dx, dz);
        boolean rider = mob.isInsideVehicle();
        if (gap < .1 || gap > 5 || Math.abs(mob.getY() - at.getY()) > (rider ? 1.8 : .6))
            return MeleeEntry.Step.NORMAL;
        Window w = read(c, mob);
        if (w == null) return MeleeEntry.Step.NORMAL;
        c.observation.spear(mob, now, w);
        if (contact && gap <= (rider ? 1.05 : 1.35) && w.room > 0) {
            c.observation.defense(Defense.INSIDE, now);
            return MeleeEntry.Step.COAST;
        }

        double side, forward;
        double pace = Pace.WALK;
        boolean shoulder = false;
        if (rider) {
            // Avoid leaping into the elevated ray. Follow the mount's shoulder while there
            // is time to approach, then turn across it. The real bite still needs contact.
            boolean recovering = c.melee.sinceHit(mob, now) < w.recovery;
            if (gap > 4.35 && !w.dangerous() && !recovering) return MeleeEntry.Step.NORMAL;
            Vector v = c.wolf.getVelocity();
            double drift = (v.getX() * dz - v.getZ() * dx) / gap;
            double away = ((at.getX() - owner.getX()) * dz - (at.getZ() - owner.getZ()) * dx) / gap;
            boolean exposed = !recovering && w.waitTicks <= 3 && (w.speed >= 2 || w.dangerous());
            forward = gap < .68 ? .12 : exposed && gap > 1.35 ? .3 : .95;
            shoulder = gap <= 1.26 && mob.getVehicle().getVelocity().lengthSquared() < .0225;
            side = shoulder ? c.shoulder.prefer(mob.getEntityId(), now, drift, away)
                : Math.abs(drift) < .025 ? away : drift;
            if (shoulder) {
                forward = Math.clamp((gap - .91) * 2.6, .10, .81);
                pace = .51;
            }
        } else {
            // The faster the two bodies close along the shaft, the more of this step goes
            // with the charge. At very short range, slip sideways to avoid reopening a run.
            if (!w.turning(gap) && !w.dangerous() && !(gap < 2.6 && w.waitTicks <= 2))
                return MeleeEntry.Step.NORMAL;
            side = w.side;
            if (Math.abs(side) < .1)
                side = (at.getX() - owner.getX()) * w.lateralX + (at.getZ() - owner.getZ()) * w.lateralZ;
            forward = retreat(gap, w.speed);
        }
        double across = (side >= 0 ? 1 : -1) * Math.sqrt(1 - forward * forward);
        double x = forward * dx / gap + across * dz / gap;
        double z = forward * dz / gap - across * dx / gap;
        double length = Math.hypot(x, z);
        if (!MeleeEntry.spearStep(c, owner, at, x / length, z / length, pace)) return MeleeEntry.Step.NORMAL;
        if (shoulder) c.shoulder.accepted(mob.getEntityId(), now, across);
        c.observation.move(CombatObservation.Move.EVADE, mob, now);
        c.observation.defense(Defense.SPEAR, now);
        if (!rider) c.goal.spearStep(mob, now);
        return MeleeEntry.Step.SHIFT;
    }

    // A damaged wolf may have to survive a second contact before it clears a charge.
    // Once stopped, its current outgoing speed will no longer reduce the impact.
    static boolean twoHits(double hp, double forward, double receiving, double base, double factor) {
        double speed = relative(forward, Math.min(0, receiving));
        return forward > .02 && hp <= 2 * (base + Math.floor(speed * factor));
    }

    static boolean unsafeToWait(Companion c, Mob mob) {
        double hp = c.wolf.getHealth() + c.wolf.getAbsorptionAmount();
        if (hp > c.maxHP() * .5) return false;
        var item = mob.getActiveItem().getData(DataComponentTypes.KINETIC_WEAPON);
        if (item == null || item.damageConditions() == null) return false;
        var dir = mob.getEyeLocation().getDirection();
        return twoHits(hp, motion(mob).dot(dir), receiving(c, dir),
            ThreatCheck.attr(mob, Attribute.ATTACK_DAMAGE), item.damageMultiplier());
    }

    static double retreat(double gap, double speed) {
        return gap < 1.3 ? 0 : speed >= 6 ? -.73 : -.47;
    }

    // The weapon can hit a bystander even while targeting the wolf. Rate the first
    // strides and the line from the attacker to the destination in the horizontal plane.
    static double clearance(double ox, double oz, double x, double z) {
        double t = Math.clamp((ox * x + oz * z) / Math.max(.01, x * x + z * z), 0, 1);
        return Math.hypot(ox - t * x, oz - t * z);
    }

    static double route(double dx, double dz, double ox, double oz, double x, double z, double stride, double pass) {
        double line = clearance(ox + dx, oz + dz, x + dx, z + dz);
        double first = clearance(ox + dx, oz + dz, dx + x * stride * 2, dz + z * stride * 2);
        double bonus = 42 + 65 * Math.min(0, first - Math.min(3.4, Math.hypot(ox + dx, oz + dz)));
        bonus -= Math.max(0, 3.5 - line) * 40 + Math.max(0, 2.5 - pass) * 18;
        double gap = Math.hypot(dx, dz);
        if (gap > 6) {
            // A spear user also backs up to charge again. Prefer a clear lane over
            // maximising distance and ending up on the far side of the player.
            double old = clearance(ox + dx, oz + dz, dx, dz);
            bonus += 45 * (Math.min(5, line) - Math.min(5, old)) + 18 * (gap - Math.hypot(x + dx, z + dz));
        }
        return bonus + 14 * Math.min(0, Math.hypot(x - ox, z - oz) - 5);
    }
}
