package dev.trailfang;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** Shared combat state plus the legality, eligibility and strike rules for every wolf. */
final class Combat {
    private final TrailFang app;
    final Urgency urgency;
    private final TargetAssignment assignment;
    final CreeperRescue rescue = new CreeperRescue();
    private Set<UUID> requests = new HashSet<>();
    private final Map<UUID, CombatContext> contexts = new HashMap<>();
    /** Who is being bitten in this very call, so that the events of that bite know it was allowed. */
    final Set<UUID> biting = new HashSet<>();

    void request(UUID owner) {
        this.requests.add(owner);
    }

    Set<UUID> takeRequests() {
        if (this.requests.isEmpty()) {
            return Set.of();
        }

        Set<UUID> pending = this.requests;
        this.requests = new HashSet<>();
        return pending;
    }

    Combat(TrailFang app) {
        this.app = app;
        this.urgency = new Urgency(app);
        this.assignment = new TargetAssignment(app, this);
    }

    void tick() {
        if (this.app.time % 20L == 0L) {
            for (CombatContext state : this.contexts.values()) {
                state.shots.values().removeIf(end -> end <= this.app.time);
                state.packAttackers.values().removeIf(end -> end <= this.app.time);
            }
        }

        for (Entry<UUID, CombatContext> pair : this.contexts.entrySet()) {
            CombatContext state = pair.getValue();
            if (!state.attackers.isEmpty()) {
                Player owner = Bukkit.getPlayer(pair.getKey());
                Iterator<UUID> it = state.attackers.iterator();

                while (it.hasNext()) {
                    UUID id = it.next();
                    if (owner == null
                        || owner.isDead()
                        || !(
                            Bukkit.getEntity(id) instanceof Mob mob
                                && mob.isValid()
                                && !mob.isDead()
                                && mob.getWorld() == owner.getWorld()
                                && mob.getTarget() == owner
                                && CombatRules.validMob(mob)
                        )) {
                        it.remove();
                        state.shots.remove(id);
                    }
                }
            }
        }

        this.rescue.tick(this.app.time);
        this.rescue.observe(this.app);
    }

    CombatContext context(Player p) {
        return this.contexts.computeIfAbsent(p.getUniqueId(), ignored -> new CombatContext());
    }

    void clearOrder(UUID ownerId) {
        CombatContext state = this.contexts.get(ownerId);
        if (state != null) {
            state.mark = null;
            state.markUntil = 0L;
            state.shots.clear();
        }
    }

    void lostTarget(UUID previous, UUID mob) {
        CombatContext state = this.contexts.get(previous);
        if (state != null) {
            state.lost(mob);
        }
    }

    boolean fired(Player target, Mob mob) {
        CombatContext state = this.contexts.get(target.getUniqueId());
        return state != null && state.fired(mob.getUniqueId(), this.app.time);
    }

    void firedAt(Mob mob, Entity target) {
        if (target instanceof Player p && p.isOnline() && !p.isDead() && p.getWorld() == mob.getWorld() && CombatRules.validMob(mob)) {
            CombatContext state = this.context(p);
            if (!state.fired(mob.getUniqueId(), this.app.time)) {
                this.request(p.getUniqueId());
            }

            state.remember(mob.getUniqueId(), this.app.time);
        }
    }

    boolean legal(Companion c, Player p, LivingEntity e) {
        return this.legal(c, p, e, c.urgent && e != null && e.getUniqueId().equals(c.focus));
    }

    boolean legal(Companion c, Player p, LivingEntity e, boolean urgent) {
        if (e != null
            && c.canFight()
            && e.isValid()
            && !e.isDead()
            && e.getWorld() == c.wolf.getWorld()
            && !e.isMarkedInvulnerable()
            && e != c.wolf
            && (this.app.dummies.isDummy(c.ownerId) || !c.wolf.isAlliedTo(e))
            && !(e instanceof Player trusted && TrustList.trusted(this.app, c.ownerId, trusted.getUniqueId()))) {
            if (c.sitHome != null) {
                if (e instanceof Player target
                    && !c.ownerId.equals(target.getUniqueId())
                    && c.grudge.foes.contains(target.getUniqueId())
                    && target.isOnline()
                    && CombatRules.pvpAllowed(c.wolf.getWorld())
                    && (p == null ? !PackRelations.onTeam(c.ownerId, target) : p.canSee(target))
                    && target.getGameMode() != GameMode.CREATIVE
                    && target.getGameMode() != GameMode.SPECTATOR
                    && c.sitHome.getWorld() == c.wolf.getWorld()) {
                    double max = PvpManeuvers.allowedRange(this.app.cfg.chaseLimit, e, c);
                    return Campaign.permit(
                        target.getLocation().distanceSquared(c.sitHome) <= max * max && c.wolf.getLocation().distanceSquared(c.sitHome) <= max * max, c, p, e
                    );
                }

                return Campaign.permit(false, c, p, e);
            } else if (p == null && this.app.dummies.isDummy(c.ownerId)) {
                if (e instanceof Player target) {
                    if (c.ownerId.equals(target.getUniqueId())
                        || !c.grudge.foes.contains(target.getUniqueId())
                        || !target.isOnline()
                        || !CombatRules.pvpAllowed(c.wolf.getWorld())
                        || target.getGameMode() == GameMode.CREATIVE
                        || target.getGameMode() == GameMode.SPECTATOR) {
                        return Campaign.permit(false, c, p, e);
                    }
                } else if (!CombatRules.validMob(e) || !this.app.dummies.isMobThreat(c.ownerId, e.getUniqueId(), this.app.time)) {
                    return Campaign.permit(false, c, p, e);
                }

                Location anchor = this.app.dummies.anchor(c.ownerId, c.wolf.getWorld());
                if (anchor == null) {
                    return Campaign.permit(true, c, p, e);
                }

                double max = this.app.dummies.disengageRange();
                return Campaign.permit(
                    e.getLocation().distanceSquared(anchor) <= max * max && c.wolf.getLocation().distanceSquared(anchor) <= max * max, c, p, e
                );
            } else if (p != null && c.ownedBy(p) && e.getWorld() == p.getWorld() && e != p && !e.isAlliedTo(p)) {
                // A hit far along the flight path is not a ground pursuit order.
                if (WingLanding.waiting(p, this.app.time) && e.getLocation().distanceSquared(c.wolf.getLocation()) > WingLanding.LOCAL_THREAT_SQ)
                    return false;
                if (e instanceof Player targetx) {
                    if (!c.grudge.foes.contains(targetx.getUniqueId())
                        || !targetx.isOnline()
                        || !CombatRules.pvpAllowed(p.getWorld())
                        || !p.canSee(targetx)
                        || targetx.getGameMode() == GameMode.CREATIVE
                        || targetx.getGameMode() == GameMode.SPECTATOR) {
                        return Campaign.permit(false, c, p, e);
                    }
                } else if (!CombatRules.validMob(e)) {
                    return Campaign.permit(false, c, p, e);
                }

                if (urgent && e instanceof Mob && !CombatRules.trial(e)) {
                    return Campaign.permit(true, c, p, e);
                }

                double max = PvpManeuvers.allowedRange(this.app.cfg.chaseLimit, e, c);
                return Campaign.permit(
                    e.getLocation().distanceSquared(p.getLocation()) <= max * max && c.wolf.getLocation().distanceSquared(p.getLocation()) <= max * max,
                    c,
                    p,
                    e
                );
            }

            return Campaign.permit(false, c, p, e);
        } else {
            return Campaign.permit(false, c, p, e);
        }
    }

    boolean eligible(Companion c, Player p, LivingEntity t) {
        if (PackRelations.permit(c, t)) {
            return true;
        } else if (t != null && c.riposte == t) {
            return t instanceof Mob m && m.getTarget() == c.wolf && this.legal(c, p, t, true);
        } else if (t != null && t.getUniqueId().equals(c.focus) && this.app.time < c.focusUntil && this.legal(c, p, t)) {
            if (t instanceof Mob chasing && chasing.getTarget() == c.wolf && !c.counter) {
                return false;
            } else if (c.restricted && !this.safeToContinue(c, p, c.wolf.getHealth() / c.maxHP())) {
                return false;
            } else if (c.assisting != null) {
                Player ally = Bukkit.getPlayer(c.assisting);
                return ally != null && t instanceof Mob mob && Defense.help(c, p, ally, mob, this.fired(ally, mob));
            }

            if (t instanceof Mob mob && mob.getTarget() == p) {
                CombatContext state = this.context(p);
                boolean marked = this.app.time < state.markUntil && t.getUniqueId().equals(state.mark);
                boolean recentHit = state.attackers.contains(t.getUniqueId());
                if (!state.overwhelmed
                    && !CombatRules.trial(mob)
                    && !c.urgent
                    && !recentHit
                    && !CombatRules.ranged(mob)
                    && Defense.shouldHold(
                        marked, true, state.fired(t.getUniqueId(), this.app.time), t.getLocation().distanceSquared(p.getLocation()), c.reach()
                    )) {
                    return false;
                }
            }

            return true;
        }

        return false;
    }

    boolean ordered(Companion c, Player p) {
        CombatContext ctx = this.context(p);
        return c.focus != null
            && ctx.remoteMark(c.focus, this.app.time)
            && c.wolf.getTarget() != null
            && c.focus.equals(c.wolf.getTarget().getUniqueId())
            && this.eligible(c, p, c.wolf.getTarget());
    }

    boolean isMarked(Player p, LivingEntity target) {
        if (p != null && target != null) {
            CombatContext ctx = this.contexts.get(p.getUniqueId());
            return ctx != null && this.app.time < ctx.markUntil && target.getUniqueId().equals(ctx.mark);
        }

        return false;
    }

    boolean safeToContinue(Companion c, Player owner, double hp) {
        if (c.wolf.getTarget() instanceof Mob mob
            && mob.getUniqueId().equals(c.focus)
            && mob.getWorld() == owner.getWorld()
            && c.escape == null
            && !c.pressure.fleeing(this.app.time)) {
            LivingEntity aims = mob.getTarget();
            boolean other = aims == owner || aims instanceof Wolf w && w != c.wolf && c.ownerId.equals(w.getOwnerUniqueId());
            return Tactics.safeHits(
                    hp,
                    c.retreating,
                    this.urgency.tracked(c.wolf.getUniqueId()),
                    other,
                    c.memory.recent(mob.getUniqueId(), this.app.time),
                    c.wolf.getLocation().distanceSquared(mob.getLocation())
                )
                && c.wolf.hasLineOfSight(mob);
        }

        return false;
    }

    void onPlayerHazardPlaced(Player player, Location at, Material type) {
        PvpIntent.placed(this.app, player, at, type);
    }

    boolean coverBite(Companion c) {
        return coverBite(c, null);
    }

    // A side-stepping wolf may still be able to bite its assigned attacker.
    // Only postpone a counterattack if that attacker is about to pass within reach.
    private boolean coverBite(Companion c, Mob hunter) {
        if (this.app.time < c.nextAttack || this.app.time < c.runUntil
                || !(c.wolf.getTarget() instanceof Mob m) || !(m.getTarget() instanceof Player owner)
                || !(m instanceof Enemy) || m.isDead() || !m.isValid() || owner.getWorld() != m.getWorld()
                || !c.ownedBy(owner) || !this.app.cfg.meleeEntry || this.app.cfg.hitboxMeshCombat
                || !c.canFight() || c.sitHome != null || c.restricted || c.paused || c.transferring
                || c.motion.airborne() || c.diving.active || c.returningToOwner
                || !SpearSpace.active(m) || owner.isSneaking()) return false;
        boolean contact = Tactics.touches(c.wolf, m);
        if ((!contact && hunter == null)
                || this.app.dummies.ownerIdOf(m) != null || this.app.dummies.isDummy(c.ownerId)
                || c.hasNearbyHostilePlayer(24) || !c.wolf.hasLineOfSight(m)
                || !this.eligible(c, owner, m)) return false;
        if (contact && !CombatRules.waitHit(c, m)) {
            this.bite(c, m);
            return true;
        }
        return hunter != null && hunter != m && c.wolf.getHealth() > c.maxHP()*.5
                && c.wolf.getLocation().distanceSquared(m.getLocation()) <= 4.3*4.3
                && owner.getLocation().distanceSquared(m.getLocation()) <= 9*9
                && Math.abs(m.getY()-c.wolf.getY()) <= 1.4 && !SpearSpace.armed(hunter)
                && SpearSpace.soon(c, m) && c.piglin.saveBite(this.app.time);
    }

    void repel(Companion c, Player owner, Mob hunter) {
        if (owner != null
            && !c.restricted
            && this.app.time >= c.nextAttack
            && this.app.time >= c.runUntil
            && hunter.getTarget() == c.wolf
            && this.legal(c, owner, hunter, true)) {
            if (Tactics.touches(c.wolf, hunter) && c.wolf.hasLineOfSight(hunter)) {
                if (!CombatRules.waitHit(c, hunter)) {
                    if (coverBite(c, hunter)) return;
                    c.riposte = hunter;
                    try {
                        this.bite(c, hunter);
                    } finally {
                        c.riposte = null;
                    }
                }
            }
        }
    }

    // Attack now, with the best ready wolf. A transfer never reserves a future
    // turn, extends the bite, or consumes the original wolf's cooldown.
    void bite(Companion c, LivingEntity target) {
        Companion attacker = BiteTurn.ready(c, target);
        if (attacker != c) {
            attacker.wolf.lookAt(target, 65F, 40F);
            c.observation.bite(CombatObservation.Bite.PASS, target, this.app.time);
        }
        if (target instanceof Mob) attacker.observation.bite(attacker == c
            ? CombatObservation.Bite.ATTEMPT : CombatObservation.Bite.TAKE, target, this.app.time);
        attacker.nextAttack = this.app.time + this.app.cfg.attackTicks;
        this.strike(attacker, target);
    }

    void strike(Companion c, LivingEntity victim) {
        if (PvpManeuvers.attack(c, victim)) {
            Player p = c.owner();
            if (this.eligible(c, p, victim)) {
                this.biting.add(victim.getUniqueId());

                try {
                    c.wolf.swingMainHand();
                    c.wolf.attack(victim);
                } finally {
                    this.biting.remove(victim.getUniqueId());
                }
            }
        }
    }

    /** Where a bitten monster or player is pushed: away from the post of a guard, else from the owner. Null for
     * anyone else: their wolves and animals are pushed as the game does it. */
    Vector shove(Companion c, LivingEntity victim) {
        if (!(victim instanceof Enemy || victim instanceof Player)) return null;
        if (c.cranny.stands(this.app.time)) return null;
        Player owner = c.owner();
        Location anchor = c.sitHome != null ? c.sitHome
            : owner != null ? owner.getLocation() : this.app.dummies.anchor(c.ownerId, c.wolf.getWorld());
        return anchor == null || anchor.getWorld() != victim.getWorld() ? null : CombatRules.away(anchor, victim);
    }

    void forget(UUID ownerId) {
        this.contexts.remove(ownerId);
    }

    void assign(Player owner, List<Companion> pack, boolean changed) {
        this.assignment.assign(owner, pack, changed);
    }
}
