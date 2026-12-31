package dev.trailfang;

import com.destroystokyo.paper.event.entity.ProjectileCollideEvent;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ShulkerBullet;
import org.bukkit.entity.Wither;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Spellcaster.Spell;
import org.bukkit.entity.Wither.Head;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntitySpellCastEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Bukkit events that feed {@link Combat}. Decisions stay in Combat and TargetAssignment. */
final class CombatEvents implements Listener {
    private final TrailFang app;
    private final Combat combat;

    CombatEvents(TrailFang app, Combat combat) {
        this.app = app;
        this.combat = combat;
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        this.combat.forget(e.getPlayer().getUniqueId());
        WingLanding.forget(e.getPlayer());
    }

    @EventHandler
    public void dimension(PlayerChangedWorldEvent e) {
        this.combat.forget(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launched(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (projectile.getShooter() instanceof Player shooter) {
            this.app.hazards.notePlayerShot(shooter.getUniqueId(), this.app.time);
        } else if (projectile.getShooter() instanceof Mob shooter) {
            Entity target = (Entity)(projectile instanceof ShulkerBullet bullet && bullet.getTarget() != null ? bullet.getTarget() : shooter.getTarget());
            if (shooter instanceof Wither wither) {
                Vector motion = projectile instanceof Fireball ball ? ball.getAcceleration() : projectile.getVelocity();
                double best = 0.0;
                if (motion.lengthSquared() > 1.0E-6) {
                    for (Head head : Head.values()) {
                        LivingEntity aimed = wither.getTarget(head);
                        if (aimed != null && aimed.getWorld() == shooter.getWorld()) {
                            Vector delta = aimed.getEyeLocation().subtract(projectile.getLocation()).toVector();
                            if (!(delta.lengthSquared() < 1.0E-4)) {
                                double dot = motion.dot(delta.normalize());
                                if (dot > best) {
                                    target = aimed;
                                    best = dot;
                                }
                            }
                        }
                    }
                }
            }

            this.combat.firedAt(shooter, target);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spell(EntitySpellCastEvent event) {
        if (event.getSpell() == Spell.FANGS) {
            this.combat.firedAt(event.getEntity(), event.getEntity().getTarget());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void target(EntityTargetLivingEntityEvent e) {
        if (e.getEntity() instanceof Wolf w && e.getTarget() != null) {
            if (w.isTamed() && CombatRules.protectedMob(e.getTarget())) {
                e.setCancelled(true);
            } else {
                Companion c = this.app.pet(w);
                if (c != null && !this.combat.eligible(c, c.owner(), e.getTarget())) {
                    e.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pass(ProjectileHitEvent event) {
        if (CombatRules.through(this.app, event.getEntity(), event.getHitEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void collide(ProjectileCollideEvent event) {
        if (CombatRules.through(this.app, event.getEntity(), event.getCollidedWith())) {
            event.setCancelled(true);
        }
    }

    /** Pets and villagers are only bitten on a raid. */
    private boolean revenge(Wolf w, LivingEntity target) {
        Companion c = this.app.wild == null ? null : this.app.pet(w);
        return c != null && this.app.wild.permits(c, target);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Projectile shot && CombatRules.through(this.app, shot, e.getEntity())) {
            e.setCancelled(true);
        } else if (e.getEntity() instanceof Wolf w
            && w.isTamed()
            && CombatRules.source(e.getDamager()) instanceof Player p
            && Rules.protectedHit(this.app.cfg.ownerProtection, p.getUniqueId().equals(w.getOwnerUniqueId()), p.isSneaking())) {
            e.setCancelled(true);
            if (e.getDamager() == p && e.getCause() == DamageCause.ENTITY_ATTACK) {
                Vector direction = CombatRules.away(p, w);
                Vector before = w.getVelocity();
                Companion c = this.app.pet(w);
                Vector expected = before.clone().multiply(.5).add(direction.clone().multiply(CombatRules.OWNER_PUSH));
                if (StepAside.instead(c, p, expected)) return;
                w.knockback(CombatRules.ownerPush(w), -direction.getX(), -direction.getZ());
                if (c != null) {
                    Pack.state(c).seat.pushed(c, this.app.time);
                    // A plugin-induced knockback has no damager in its Paper event.
                    StepAside.pushed(c, p, w.getVelocity().subtract(before));
                }
            }
        } else if (e.getDamager() instanceof Wolf w) {
            if (w.isTamed() && e.getEntity() instanceof LivingEntity target && !this.revenge(w, target) && PackRelations.protectedPet(CombatRules.protectedMob(target), target, w)) {
                e.setCancelled(true);
            } else if (e.getCause() == DamageCause.ENTITY_ATTACK) {
                Companion c = this.app.pet(w);
                if (c != null) {
                    if (e.getEntity() instanceof LivingEntity victim
                        && (
                            this.combat.rescue.matches(c, victim)
                                || this.app.wild != null && this.app.wild.permits(c, victim)
                                || PvpManeuvers.damageAllowed(Rebuke.permit(this.combat.eligible(c, c.owner(), victim), c, victim, e), c, victim)
                        )) {
                        double bonus = Armor.boost(c);
                        if (bonus > 0.0 && e.getDamage() > 0.0) {
                            e.setDamage(e.getDamage() + bonus);
                        }
                    } else {
                        e.setCancelled(true);
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void landed(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof LivingEntity victim) {
            Entity attacker = CombatRules.source(e.getDamager());
            boolean mobToOwner = victim instanceof Player && attacker instanceof Mob;
            double finalDamage = e.getFinalDamage();
            boolean directPvp = attacker instanceof Player
                && (e.getDamage() > 0.0 || e.getDamager() instanceof Projectile)
                && (victim instanceof Player || victim instanceof Wolf w && w.isTamed() || this.app.dummies.ownerIdOf(victim) != null);
            boolean armoredWolfHit = victim instanceof Wolf wx && wx.isTamed() && e.getDamage() > 0.0;
            if (directPvp || armoredWolfHit || CombatRules.countsAsAttack(finalDamage, mobToOwner, mobToOwner && finalDamage <= 0.0 ? CombatRules.shieldReduction(e) : 0.0)) {
                double pvpDamage = Math.max(finalDamage, e.getDamage());
                if (attacker instanceof Player p && CombatRules.validMob(victim)) {
                    CombatContext state = this.combat.context(p);
                    boolean liveMark = state.mark != null
                        && this.app.time < state.markUntil
                        && Bukkit.getEntity(state.mark) instanceof LivingEntity prev
                        && prev.isValid()
                        && !prev.isDead();
                    boolean sweep = e.getCause() == DamageCause.ENTITY_SWEEP_ATTACK && liveMark;
                    state.designate(victim.getUniqueId(), e.getDamager() instanceof Projectile, sweep, this.app.time);

                    for (Companion c : this.app.pets.values()) {
                        if (c.ownerId.equals(p.getUniqueId())) {
                            c.returningToOwner = false;
                            Truce.end(c);
                        }
                    }

                    this.combat.request(p.getUniqueId());
                }

                if (attacker instanceof Player p
                    && victim instanceof Player target
                    && p != target
                    && CombatRules.pvpAllowed(p.getWorld())
                    && !target.isAlliedTo(p)
                    && target.getGameMode() != GameMode.CREATIVE
                    && target.getGameMode() != GameMode.SPECTATOR
                    && CombatRules.directPlayerAttack(e.getCause(), true, true)) {
                    PvpIntent.order(this.app, e, p, target, this.combat.context(p));
                }

                if (victim instanceof Player p && attacker != p && !p.isDead()) {
                    CombatContext state = this.combat.context(p);
                    if (attacker instanceof Mob mob && !CombatRules.protectedMob(mob)) {
                        UUID id = mob.getUniqueId();
                        state.alarm.hit(id, this.app.time);
                        if (CombatRules.validMob(mob)) {
                            state.notePackHit(id, this.app.time);
                            if (mob.getTarget() == p) {
                                state.attackers.add(id);
                                this.combat.urgency.track(mob, p);
                            }
                        }

                        if (e.getDamager() instanceof Projectile && mob.getTarget() == p) {
                            state.remember(id, this.app.time);
                        }
                    }

                    boolean pvpHit = CombatRules.directPlayerAttack(e.getCause(), attacker instanceof Player, CombatRules.pvpAllowed(p.getWorld()));
                    if (finalDamage > 0 && (pvpHit || attacker instanceof Mob m && CombatRules.validMob(m))) {
                        state.attacker = attacker.getUniqueId();
                        state.hurtAt = this.app.time;
                        if (!pvpHit) Truce.provoked(this.app, p.getUniqueId());
                    }
                    if (pvpHit) {
                        PvpIntent.receive(this.combat, p.getUniqueId(), p.getWorld(), p.getLocation(), (Player)attacker, finalDamage, e, this.app);
                    } else {
                        for (Companion cx : this.app.pets.values()) {
                            if (cx.ownedBy(p) && cx.wolf.getWorld() == p.getWorld() && !cx.wolf.isSitting()) {
                                cx.hit(null, finalDamage);
                                this.combat.request(cx.ownerId);
                            }
                        }
                    }
                }

                UUID dummyOwner = RangedThreat.dummy(this.app.dummies.ownerIdOf(victim), victim);
                if (dummyOwner != null) {
                    if (CombatRules.directPlayerAttack(e.getCause(), attacker instanceof Player, CombatRules.pvpAllowed(victim.getWorld()))) {
                        PvpIntent.receive(this.combat, dummyOwner, victim.getWorld(), victim.getLocation(), (Player)attacker, finalDamage, e, this.app);
                    } else if (attacker instanceof Mob mob && CombatRules.validMob(mob)) {
                        this.app.dummies.noteMobThreat(dummyOwner, mob, this.app.time);
                    }
                }

                if (victim instanceof Wolf wxx && attacker instanceof LivingEntity enemy && attacker != wxx) {
                    Companion cxx = this.app.pet(wxx);
                    if (cxx == null && wxx.isTamed()) {
                        cxx = this.app.track(wxx);
                    }

                    if (cxx != null && !cxx.ownerId.equals(enemy.getUniqueId()) && enemy.getWorld() == wxx.getWorld()) {
                        if (CombatRules.directPlayerAttack(e.getCause(), enemy instanceof Player, CombatRules.pvpAllowed(wxx.getWorld()))) {
                            PvpIntent.receive(this.combat, cxx.ownerId, wxx.getWorld(), wxx.getLocation(), (Player)enemy, finalDamage, e, this.app);
                        } else if (enemy instanceof Mob mob && CombatRules.validMob(mob)) {
                            if (finalDamage > 0.0) Truce.provoked(this.app, cxx.ownerId);
                            if (this.app.cfg.meleeEntry && !wxx.isSitting() && e.getDamager() == mob
                                    && e.getCause() == DamageCause.ENTITY_ATTACK && MeleeEntry.melee(mob)) {
                                cxx.melee.hurt(mob.getUniqueId(), this.app.time, finalDamage);
                            }
                            if (this.app.dummies.isDummy(cxx.ownerId)) {
                                this.app.dummies.noteMobThreat(cxx.ownerId, mob, this.app.time);
                            } else {
                                Player owner = cxx.owner();
                                if (owner != null) {
                                    this.combat.context(owner).notePackHit(mob.getUniqueId(), this.app.time);
                                }

                                if (mob.getTarget() == wxx) {
                                    this.combat.urgency.track(mob, wxx);
                                }

                                this.combat.request(cxx.ownerId);
                            }
                        }

                        if (!wxx.isSitting()) {
                            cxx.danger = enemy.getUniqueId();
                            cxx.dangerUntil = this.app.time + 80L;
                            if (enemy instanceof Player foe && cxx.grudge.foes.contains(foe.getUniqueId()) && e.getCause() != DamageCause.MAGIC) {
                                cxx.onPvpKnockback(this.app.time);
                            } else if (!(enemy instanceof Player)) {
                                Location here = wxx.getLocation();
                                cxx.pressure.hurt(cxx.danger, false, this.app.time, here.toVector(), here.distance(enemy.getLocation()));
                                if (cxx.pressure.fleeing(this.app.time)) {
                                    cxx.disengage();
                                }
                            }
                        }
                    }
                }

                if (e.getDamager() instanceof Wolf wxx && e.getCause() == DamageCause.ENTITY_ATTACK) {
                    Companion cxxx = this.app.pet(wxx);
                    if (cxxx != null) {
                        boolean swat = this.combat.rescue.matches(cxxx, victim);
                        if (swat) {
                            this.combat.rescue.confirm();
                        } else if (!this.combat.biting.contains(victim.getUniqueId()) && !this.combat.eligible(cxxx, cxxx.owner(), victim)) {
                            return;
                        }

                        if (!cxxx.pressure.fleeing(this.app.time)) {
                            cxxx.pressure.answered();
                        }

                        if (!swat) {
                            cxxx.memory.landed(victim.getUniqueId(), this.app.time);
                            if (this.app.cfg.meleeEntry && victim instanceof Mob m && MeleeEntry.melee(m))
                                cxxx.melee.landed(m.getUniqueId(), this.app.time);
                            if (victim instanceof Player) {
                                cxxx.grudge.renew(victim.getUniqueId(), this.app.time);
                            }

                            if (cxxx.counter && !cxxx.solo && victim instanceof Mob m && !CombatRules.ranged(m)) {
                                cxxx.counter = false;
                                this.combat.request(cxxx.ownerId);
                            }
                        }

                        if (!swat) {
                            ItemStack gear = Armor.gear(cxxx);
                            if (gear != null) {
                                int bite = Armor.bites(gear);
                                if (bite > 0 && Armor.slowTicks(bite) > 0 && finalDamage > 0.0 && !victim.isDead()) {
                                    victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, Armor.slowTicks(bite), 0, true, false, false));
                                }

                                int push = Math.min(2, gear.getEnchantmentLevel(Enchantment.KNOCKBACK));
                                if (push > 0) {
                                    AiTimer.later(this.app, PvpIntent.bonus(
                                                () -> {
                                                    if (victim.isValid() && !victim.isDead() && this.combat.legal(cxxx, cxxx.owner(), victim)) {
                                                        // Like the game's own enchantment: straight away from the wolf that bit. A monster goes the way of the bite.
                                                        Vector shove = this.combat.shove(cxxx, victim);
                                                        Vector straight = PvpIntent.bonusAxis(CombatRules.away(cxxx.wolf.getLocation(), victim));
                                                        Vector away = shove == null ? straight : victim instanceof Player ? CombatRules.lean(straight, shove) : shove;
                                                        victim.knockback(0.35 * push, -away.getX(), -away.getZ());
                                                    }
                                                },
                                                cxxx,
                                                victim
                                            )
                                        );
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void emergencyDamage(EntityDamageEvent e) {
        if (this.app.cfg.emergencyRescue && e.getCause() == DamageCause.VOID && e.getEntity() instanceof Wolf w && w.isTamed() && !(e.getFinalDamage() <= 0.0)) {
            Companion c = this.app.track(w);
            if (c != null && c.rescueFromVoid()) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void mount(EntityMountEvent e) {
        if (e.getEntity() instanceof Wolf w && w.isTamed()) {
            // Keep idle followers out as well. Pack.mount checks the owner of a seated passenger.
            if (CombatRules.carrier(e.getMount()) && !w.isSitting()) {
                e.setCancelled(true);
                return;
            }

            Companion c = this.app.pet(w);
            if (c != null) {
                if (CombatRules.blockMount(c.inCombat(), w.getTarget() != null, c.retreating || c.pressure.fleeing(this.app.time))) {
                    e.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dismounted(EntityDismountEvent e) {
        if (e.getEntity() instanceof Wolf w) {
            Companion c = this.app.pet(w);
            if (c != null) {
                c.ride.clear();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(EntityPlaceEvent event) {
        PvpIntent.explosive(this.app, event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageEvent e) {
        if (!(e.getFinalDamage() <= 0.0)) {
            if (e.getEntity() instanceof Wolf w) {
                Companion c = this.app.pet(w);
                if (c == null && w.isTamed()) {
                    c = this.app.track(w);
                }

                if (c != null) {
                    if (this.app.cfg != null
                        && this.app.cfg.initialized
                        && this.app.cfg.hurtSoundInQuietMode
                        && w.isSilent()
                        && (c.stealthSilent || this.app.cfg.voiceMode == Settings.VoiceMode.QUIET)) {
                        boolean fatal = e.getFinalDamage() >= w.getHealth();
                        Sound sound = fatal ? Voices.deathSound(w) : Voices.hurtSound(w);
                        w.getWorld().playSound(w.getLocation(), sound, SoundCategory.NEUTRAL, 1.0F, w.getSoundPitch());
                    }
                    if (!(e instanceof EntityDamageByEntityEvent) && PvpTactics.suspiciousCause(e.getCause()) && CombatRules.pvpAllowed(w.getWorld())) {
                        if (!w.isSitting()) {
                            UUID placerId = this.app.hazards.recentHazardPlacerNear(w.getLocation(), 5.5, this.app.time);
                            if (placerId != null && !c.ownerId.equals(placerId)) {
                                Player placer = Bukkit.getPlayer(placerId);
                                if (placer != null
                                    && placer.isOnline()
                                    && !placer.isDead()
                                    && placer.getWorld() == w.getWorld()
                                    && placer.getGameMode() != GameMode.CREATIVE
                                    && placer.getGameMode() != GameMode.SPECTATOR) {
                                    PvpIntent.receive(this.combat, c.ownerId, w.getWorld(), w.getLocation(), placer, e.getFinalDamage(), e, this.app);
                                }
                            }
                        }
                    }

                    Entity vehicle = w.getVehicle();
                    // Vanilla raises a seated wolf that takes damage. It was told to stay, so it has to find its way back.
                    if (vehicle == null && !w.isLeashed() && w.hasAI() && w.isAware() && (c.sitHome != null || w.isSitting())) {
                        c.hurtOnDuty(this.app.time);
                    }

                    if (vehicle != null) {
                        c.ride.hit(vehicle.getUniqueId(), this.app.time);
                    } else {
                        Entity foe = e instanceof EntityDamageByEntityEvent by ? CombatRules.source(by.getDamager()) : e.getDamageSource().getCausingEntity();
                        boolean playerFoe = foe instanceof Player || c.wolf.getTarget() instanceof Player;
                        double hpAfter = Math.max(0.0, w.getHealth() - e.getFinalDamage()) / c.maxHP();
                        if (c.free()
                            && (c.sitHome == null || c.bag.hasFood())
                            && (foe == null || !c.ownerId.equals(foe.getUniqueId()))
                            && (!playerFoe || !(hpAfter > this.app.cfg.retreat))
                            && c.pressure.burst(this.app.time, e.getFinalDamage(), c.maxHP(), this.app.cfg.burstRatio)
                            && !LastStand.holds(c)) {
                            Location here = w.getLocation();
                            boolean known = foe instanceof LivingEntity && foe != w && foe.getWorld() == w.getWorld();
                            c.pressure.force(known ? foe.getUniqueId() : null, this.app.time, here.toVector(), known ? here.distance(foe.getLocation()) : 0.0);
                            if (hpAfter > 0) c.cueWhine(this.app.time, hpAfter);
                            c.intercept = null;
                            Vitals.burstWithdrawal(c, this.app.time + 60L);
                            this.combat.request(c.ownerId);
                        }
                    }
                }
            } else {
                if (!(e instanceof EntityDamageByEntityEvent)
                    && PvpTactics.suspiciousCause(e.getCause())
                    && e.getEntity() instanceof LivingEntity lv
                    && CombatRules.pvpAllowed(lv.getWorld())) {
                    UUID ownerId = lv instanceof Player p ? p.getUniqueId() : this.app.dummies.ownerIdOf(lv);
                    if (ownerId != null) {
                        UUID placerId = this.app.hazards.recentHazardPlacerNear(lv.getLocation(), 5.5, this.app.time);
                        if (placerId != null && !ownerId.equals(placerId)) {
                            Player placer = Bukkit.getPlayer(placerId);
                            if (placer != null
                                && placer.isOnline()
                                && !placer.isDead()
                                && placer.getWorld() == lv.getWorld()
                                && placer.getGameMode() != GameMode.CREATIVE
                                && placer.getGameMode() != GameMode.SPECTATOR) {
                                PvpIntent.receive(this.combat, ownerId, lv.getWorld(), lv.getLocation(), placer, e.getFinalDamage(), e, this.app);
                            }
                        }
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void knockback(EntityKnockbackEvent event) {
        if (!this.combat.rescue.redirect(event) && !event.isCancelled()) {
            if (event.getEntity() instanceof LivingEntity victim) {
                if (victim instanceof Wolf w
                    && w.isTamed()
                    && event instanceof EntityPushedByEntityAttackEvent pushed
                    && CombatRules.source(pushed.getPushedBy()) instanceof Player foe) {
                    Companion c = this.app.pet(w);
                    // Genuine owner hits (including sneaking) retain the original damage.
                    if (StepAside.instead(c, foe, event.getKnockback())) {
                        event.setCancelled(true);
                        return;
                    }
                    if (c != null && !w.isSitting() && c.grudge.foes.contains(foe.getUniqueId()) && event.getKnockback().lengthSquared() > 0.04) {
                        c.onPvpKnockback(this.app.time);
                        PvpManeuvers.knocked(c, this.app.time);
                    }
                }

                if (victim instanceof Wolf w && event instanceof EntityPushedByEntityAttackEvent by && CombatRules.source(by.getPushedBy()) instanceof Mob) {
                    Companion c = this.app.pet(w);
                    if (c != null && c.free() && FallGuard.fightingMobs(c)) event.setKnockback(FallGuard.brace(c, event.getKnockback()));
                }

                if (event instanceof EntityPushedByEntityAttackEvent by && by.getPushedBy() instanceof Wolf biter) {
                    Companion c = this.app.pet(biter);
                    Vector away = c == null ? null : this.combat.shove(c, victim);
                    if (away != null && (this.combat.biting.contains(victim.getUniqueId()) || this.combat.eligible(c, c.owner(), victim))) {
                        event.setKnockback(victim instanceof Player ? CombatRules.lean(event.getKnockback(), away) : CombatRules.deflect(event.getKnockback(), away));
                    }
                }
            }
        }
    }

    /** The final word on a push, after every other plugin. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shoved(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Wolf w) {
            Companion c = this.app.pet(w);
            if (c == null) return;
            if (this.app.cfg.edgeKnockback) {
                int source = event instanceof EntityPushedByEntityAttackEvent hit
                        && hit.getPushedBy() instanceof Mob mob ? mob.getEntityId() : -1;
                c.shoved.push(event.getKnockback(), this.app.time, source);
            }
            if (event instanceof EntityPushedByEntityAttackEvent by && CombatRules.source(by.getPushedBy()) instanceof Player p) {
                if (c.ownedBy(p)) {
                    Pack.state(c).seat.pushed(c, this.app.time);
                    StepAside.pushed(c, p, event.getKnockback());
                } else Pack.state(c).seat.blame(p, this.app.time);
            }
        }
    }

    /** A fishing rod pulls after this event, and there is none for the pull itself. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void reeled(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.CAUGHT_ENTITY && event.getCaught() instanceof Wolf w) {
            Companion c = this.app.pet(w);
            if (c == null) return;
            if (c.ownedBy(event.getPlayer())) Pack.state(c).seat.pushed(c, this.app.time);
            else Pack.state(c).seat.blame(event.getPlayer(), this.app.time);
            if (this.app.cfg.edgeKnockback) c.shoved.push(event.getPlayer().getLocation().toVector().subtract(w.getLocation().toVector()).multiply(0.1), this.app.time);
        }
    }
}
