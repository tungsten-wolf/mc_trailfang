package dev.trailfang;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import static dev.trailfang.BattleMemory.*;

/**
 * Real player damage enters from Combat at MONITOR after the original PvP checks.
 * Capture aim once, before the projectile travels. No damage or target changes on launch.
 */
final class PvpIntent implements Listener {
    private final TrailFang app;
    PvpIntent(TrailFang app) { this.app = app; }

    record Aid(UUID owner, UUID world, long time) {}
    record Shot(UUID shooter, UUID world, long fired, UUID target, UUID pack) {}
    record Heat(UUID world, int x, int y, int z, Material type, long tick, Set<UUID> occupants) {}
    private static final Map<UUID,Aid> helpers = new LinkedHashMap<>();
    private static final Map<UUID,Shot> shots = new LinkedHashMap<>();
    private static final Map<UUID,Heat> heat = new LinkedHashMap<>();
    private static long nextSweep;

    // A coat's knockback runs one tick after the bite. Its input to Paper
    // is a source direction, distinct from Combat's preferred deflection
    // away from the owner or post. Bind it to this one task, not the victim:
    // two wolves can land hits in the same tick.
    private static final ScopedValue<Vector> BITE_AXIS=ScopedValue.newInstance();
    private static Vector axis(Companion c,Player p){
        var at=p.getLocation();
        var wolf=c.wolf.getLocation();
        if(at.getWorld()!=wolf.getWorld())return null;
        double x=at.getX()-wolf.getX(),z=at.getZ()-wolf.getZ(),length=Math.hypot(x,z);
        return length>=.01 && Double.isFinite(length)?new Vector(x/length,0,z/length):null;
    }

    static Runnable bonus(Runnable original,Companion c,LivingEntity target){
        if(!(target instanceof Player p))return original;
        World world=p.getWorld();
        Vector hit=axis(c,p);
        return ()->{
            if(hit==null || p.getWorld()!=world || !p.isValid() || p.isDead())return;
            Vector now=axis(c,p);
            // Do not reverse the first hit if they have crossed in the
            // meantime. Allow room for the existing small player turn.
            if(now==null || now.dot(hit)<=Math.sin(Math.toRadians(8)))return;
            ScopedValue.where(BITE_AXIS,hit).run(original);
        };
    }

    static Vector bonusAxis(Vector preferred){
        return BITE_AXIS.orElse(preferred);
    }

    // Combat computed the force (including its separate hazard rule).
    // Leave PvE alone. Turn only a fraction of the old horizontal angle.
    static Vector playerPush(Vector proposed,EntityKnockbackEvent event){
        if(!(event.getEntity() instanceof Player))return proposed;
        Vector original=event.getKnockback();
        double x=original.getX(),z=original.getZ();
        double before=Math.hypot(x,z),after=Math.hypot(proposed.getX(),proposed.getZ());
        if(after==0)return proposed;
        if(!Double.isFinite(before) || !Double.isFinite(after))return original;
        // A purely vertical hit has no horizontal heading to turn.
        if(before==0)return original.clone().setY(proposed.getY());
        x/=before;z/=before;
        double cross=x*proposed.getZ()-z*proposed.getX();
        double dot=x*proposed.getX()+z*proposed.getZ();
        double limit=Math.toRadians(8);
        double turn=Math.abs(cross)<after*1e-10?0:Math.clamp(.15*Math.atan2(cross,dot),-limit,limit);
        double cos=Math.cos(turn),sin=Math.sin(turn);
        return new Vector((cos*x-sin*z)*after,proposed.getY(),(sin*x+cos*z)*after);
    }

    static void install(TrailFang app) {
        helpers.clear();
        shots.clear();
        heat.clear();
        nextSweep = 0;
        AiTimer.listen(app, new PvpIntent(app));
        Reputation.install(app);
    }

    static void expire(long t) {
        if (t < nextSweep) return;
        nextSweep = t + 40;
        Pack.Role.expire(t);
        shots.values().removeIf(s -> t - s.fired > 200);
        heat.values().removeIf(h -> t - h.tick > 12);
        helpers.values().removeIf(a -> t - a.time > 50);
    }

    private static void forget(TrailFang app, UUID id) {
        Habits.forget(id);
        heat.remove(id);
        helpers.remove(id);
        helpers.values().removeIf(a -> id.equals(a.owner));
        shots.values().removeIf(s -> id.equals(s.shooter) || id.equals(s.target) || id.equals(s.pack));
        for (Companion c : app.pets.values()) {
            Pack.State state = Pack.data.get(c);
            if (state == null) continue;
            if (id.equals(c.ownerId)) state.enemies.values().forEach(Pack.History::resetIntent);
            else {
                Pack.History h = state.enemies.get(id);
                if (h != null) h.resetIntent();
            }
        }
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void death(PlayerDeathEvent e) { forget(app,e.getEntity().getUniqueId()); }
    @EventHandler(priority=EventPriority.MONITOR)
    public void world(PlayerChangedWorldEvent e) { forget(app,e.getPlayer().getUniqueId()); }
    @EventHandler(priority=EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) { forget(app,e.getPlayer().getUniqueId()); }

    private static boolean participant(Player p, World world) {
        return p.getWorld()==world && p.isValid() && p.isOnline() && !p.isDead()
                && p.getGameMode()!=GameMode.CREATIVE && p.getGameMode()!=GameMode.SPECTATOR
                && !p.isMarkedInvulnerable();
    }

    private static UUID pack(Entity e) {
        return e instanceof Player ? e.getUniqueId() : e instanceof Wolf w && w.isTamed() ? w.getOwnerUniqueId() : null;
    }

    // A recent helper gets the benefit of the doubt on a single non-critical
    // hit during a melee. Hitting an arbitrary mob nearby does not qualify.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void help(EntityDamageByEntityEvent e) {
        if (app.pets.isEmpty() || e.isCancelled() || !(e.getFinalDamage()>0)
                || !(e.getEntity() instanceof Mob mob) || mob instanceof Tameable
                || e.getCause()!=DamageCause.ENTITY_ATTACK && e.getCause()!=DamageCause.PROJECTILE) return;
        LivingEntity ally=mob.getTarget();
        UUID owner=pack(ally);
        if (owner==null || ally.isDead() || mob.getWorld()!=ally.getWorld()
                || mob.getLocation().distanceSquared(ally.getLocation())>10*10) return;
        Entity who=e.getDamager();
        if (who instanceof Projectile q && q.getShooter() instanceof Player p) who=p;
        if (!(who instanceof Player p) || p.getUniqueId().equals(owner) || !participant(p,ally.getWorld())
                || p.getLocation().distanceSquared(ally.getLocation())>12*12 || !CombatRules.pvpAllowed(ally.getWorld())) return;
        expire(app.time);
        if (helpers.size()>=1024) helpers.remove(helpers.keySet().iterator().next());
        helpers.put(p.getUniqueId(),new Aid(owner,ally.getWorld().getUID(),app.time));
        Reputation.aid(app,p,owner,mob);
    }

    private static boolean helping(UUID id,UUID owner,World world,long now) {
        Aid a=helpers.get(id);
        return a!=null && now>=a.time && now-a.time<=50 && a.owner.equals(owner) && a.world.equals(world.getUID());
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void launch(ProjectileLaunchEvent e) {
        Projectile q = e.getEntity();
        if (e.isCancelled() || app.pets.isEmpty() || !(q instanceof AbstractArrow || q instanceof ThrownPotion)
                || !(q.getShooter() instanceof Player p) || !participant(p,q.getWorld())
                || !CombatRules.pvpAllowed(q.getWorld())) return;
        expire(app.time);
        Counterplay.seen(app,p,null);
        Entity aim = p.getTargetEntity(48,false);
        // A projectile still inside the shooter's eye box or a pet the arrow
        // passes through must not obscure the actual line of fire.
        if (aim instanceof Projectile || aim instanceof Wolf w && p.getUniqueId().equals(w.getOwnerUniqueId())) {
            Location eye=p.getEyeLocation();
            var line=p.getWorld().rayTrace(eye,eye.getDirection(),48,FluidCollisionMode.NEVER,true,0,
                    entity -> entity instanceof LivingEntity && entity!=p && !CombatRules.through(app,q,entity));
            aim=line==null?null:line.getHitEntity();
        }
        if (!(aim instanceof LivingEntity) || !p.canSee(aim)) aim = null;
        if (shots.size() >= 4096) shots.remove(shots.keySet().iterator().next());
        shots.put(q.getUniqueId(),new Shot(p.getUniqueId(),q.getWorld().getUID(),app.time,
                aim==null ? null : aim.getUniqueId(),pack(aim)));
    }

    /** Called only by the original, uncancelled ignition and lava bucket handlers. */
    static void placed(TrailFang app, Player player, Location pos, Material type) {
        if (app.pets.isEmpty() || type!=Material.FIRE && type!=Material.LAVA
                || !participant(player,pos.getWorld()) || !CombatRules.pvpAllowed(pos.getWorld())) return;
        expire(app.time);
        Counterplay.seen(app,player,pos);
        UUID id = player.getUniqueId();
        heat.remove(id);
        Set<UUID> occupants = new HashSet<>();
        for (LivingEntity v : pos.getWorld().getNearbyLivingEntities(pos,1.5,2,1.5)) {
            if (pack(v)!=null && !id.equals(pack(v)) && !v.isAlliedTo(player)
                    && v.getBoundingBox().overlaps(org.bukkit.util.BoundingBox.of(pos,.5,.5,.5)))
                occupants.add(v.getUniqueId());
        }
        if (occupants.isEmpty()) return;
        if (heat.size() >= 512) heat.remove(heat.keySet().iterator().next());
        heat.put(id,new Heat(pos.getWorld().getUID(),pos.getBlockX(),pos.getBlockY(),pos.getBlockZ(),
                type,app.time,Set.copyOf(occupants)));
    }

    // A physical hazard is worth noticing, even without grounds to blame anyone.
    static void explosive(TrailFang app, EntityPlaceEvent e) {
        Entity object=e.getEntity();
        if (e.isCancelled() || !(object instanceof EnderCrystal || object instanceof ExplosiveMinecart)) return;
        app.hazards.add(object);
        Player placer=e.getPlayer();
        if (placer==null) return;
        Location loc=object.getLocation();
        app.hazards.recordPlayerHazard(placer,loc,
                object instanceof EnderCrystal ? Material.END_CRYSTAL : Material.TNT_MINECART);
        if (!participant(placer,loc.getWorld()) || !CombatRules.pvpAllowed(loc.getWorld())) return;
        Set<UUID> warned=new HashSet<>();
        for (Companion c:List.copyOf(app.pets.values())) {
            Wolf w=c.wolf;
            if (c.ownerId.equals(placer.getUniqueId()) || warned.contains(c.ownerId)
                    || !valid(c,c.ownerId,loc.getWorld(),placer) || w.getLocation().distanceSquared(loc)>144
                    || w.getTarget()!=null || c.kite!=null || !c.canFight() || !w.hasLineOfSight(object)) continue;
            w.lookAt(object,35,25);
            c.cueGrowl(app.time);
            warned.add(c.ownerId);
        }
    }

    private static Blow contact(Player enemy, LivingEntity victim, EntityDamageEvent e, double damage, long now) {
        Heat h = heat.get(enemy.getUniqueId());
        if (h==null || now<h.tick || now-h.tick>12 || !h.world.equals(victim.getWorld().getUID())
                || !h.occupants.contains(victim.getUniqueId())
                || (h.type==Material.FIRE ? e.getCause()!=DamageCause.FIRE : e.getCause()!=DamageCause.LAVA)
                || !victim.getBoundingBox().overlaps(new org.bukkit.util.BoundingBox(h.x,h.y,h.z,h.x+1,h.y+1,h.z+1)))
            return null;
        return new Blow(now,h.tick,null,Kind.CONTACT,damage,false);
    }

    @SuppressWarnings({"removal","deprecation"})
    static boolean blocked(EntityDamageByEntityEvent e) {
        double raw=e.getDamage();
        if (!(raw>0) || !Double.isFinite(raw)) return false;
        var immune=EntityDamageEvent.DamageModifier.INVULNERABILITY_REDUCTION;
        if (e.isApplicable(immune) && raw+e.getDamage(immune)<=0) return false;
        var shield=EntityDamageEvent.DamageModifier.BLOCKING;
        var hearts=EntityDamageEvent.DamageModifier.ABSORPTION;
        if (e.isApplicable(shield) && e.getDamage(shield)<0
                || e.isApplicable(hearts) && e.getDamage(hearts)<0) return true;
        // Zero HP loss is evidence only when the event reports an actual
        // defense. Equipment alone cannot turn immunity into a counted hit.
        var armor=EntityDamageEvent.DamageModifier.ARMOR;
        if (!(e.getEntity() instanceof Wolf wolf) || !e.isApplicable(armor)
                || e.getDamage(armor)>-raw) return false;
        var body=wolf.getEquipment().getItem(EquipmentSlot.BODY);
        return body!=null && (body.getType()==Material.WOLF_ARMOR || body.getType()==Material.LEATHER_HORSE_ARMOR);
    }

    private static Blow evidence(Player attacker, LivingEntity victim, EntityDamageByEntityEvent e,
                                 double damage, long now, boolean defense) {
        if (e.isCancelled() || !Double.isFinite(damage) || damage<=0 && !blocked(e)
                || e.getCause()==DamageCause.ENTITY_SWEEP_ATTACK || e.getCause()==DamageCause.THORNS) return null;
        Kind kind;
        UUID source = null;
        long release = now;
        if (e.getDamager() instanceof Projectile q) {
            source = q.getUniqueId();
            Shot s = shots.get(source);
            kind = q instanceof AbstractArrow && e.getCause()==DamageCause.PROJECTILE ? Kind.ARROW : Kind.UNCERTAIN;
            if (s!=null && now>=s.fired && now-s.fired<=200 && s.shooter.equals(attacker.getUniqueId())
                    && s.world.equals(victim.getWorld().getUID())) {
                release = s.fired;
                if (s.target!=null) {
                    if (s.target.equals(victim.getUniqueId()) || s.pack!=null && s.pack.equals(pack(victim))) {
                        if (kind==Kind.ARROW) kind = Kind.DIRECT;
                    } else kind = Kind.STRAY;
                }
            }
        } else if (e.getCause()==DamageCause.ENTITY_ATTACK && e.getDamager()==attacker) {
            Entity aim = attacker.getTargetEntity(5,false);
            // A main-hand strike is a specific, server-validated target. An intervening
            // wolf while the attacker looks at a different mob deserves more doubt.
            kind = aim instanceof LivingEntity && !aim.getUniqueId().equals(victim.getUniqueId())
                    && !Objects.equals(pack(aim),pack(victim)) ? Kind.UNCERTAIN : Kind.DIRECT;
        } else kind = Kind.UNCERTAIN;
        double health = victim.getHealth();
        boolean urgent = defense && kind==Kind.DIRECT && damage>=3 && health-damage<=4;
        return new Blow(now,release,source,kind,Math.max(0,damage),urgent);
    }

    private static boolean valid(Companion c, UUID owner, World world, Player other) {
        Wolf w = c.wolf;
        return c.ownerId.equals(owner) && w.getWorld()==world && w.isValid() && !w.isDead()
                && w.isTamed() && owner.equals(w.getOwnerUniqueId()) && !w.isAlliedTo(other);
    }

    static void order(TrailFang app, EntityDamageByEntityEvent e, Player owner, Player other, CombatContext ctx) {
        World world = owner.getWorld();
        if (app.pets.isEmpty() || !participant(owner,world) || !participant(other,world)
                || owner.isAlliedTo(other) || !owner.canSee(other)) return;
        UUID id=other.getUniqueId(), ownerId=owner.getUniqueId();
        Blow blow=evidence(owner,other,e,e.getFinalDamage(),app.time,false);
        if (blow==null || blow.kind()==Kind.STRAY) return;
        boolean helper=helping(id,ownerId,world,app.time);
        boolean confirmed = false;
        for (Companion c : List.copyOf(app.pets.values())) {
            if (!valid(c,ownerId,world,other) || c.wolf.isSitting() || c.sitHome!=null) continue;
            Pack.History h = Pack.state(c).enemy(id);
            h.observed=app.time;
            if (h.outgoing.observe(world.getUID(),blow,c.grudge.foes.contains(id),helper)!=Reaction.DEFEND) continue;
            h.watched=false;
            c.makeHostile(id);
            h.incoming.clear();
            h.order=app.time;
            OwnerIntent.resumeSprint(c);
            if (c.canFight()) c.returningToOwner=false;
            confirmed=true;
        }
        if (confirmed) {
            Campaign.confirm(owner,other,e.getDamager() instanceof Projectile,app.time);
            ctx.designate(id,e.getDamager() instanceof Projectile,app.time);
            app.combat.request(ownerId);
        }
    }

    // Existing enemies attacking a nearby teammate merit attention. A fight
    // between other players cannot create a new enemy or wake a sentry.
    private static void support(Companion c, Player ally, Player foe, Location at, long now) {
        UUID id=foe.getUniqueId();
        double radius=c.app.cfg.assistRadius;
        if (radius<=0 || c.sitHome!=null || !c.grudge.foes.contains(id)
                || !valid(c,c.ownerId,at.getWorld(),foe) || !c.canFight() || c.kite!=null
                || c.wolf.getHealth()/c.maxHP()<c.app.cfg.assistRatio
                || c.wolf.getLocation().distanceSquared(at)>radius*radius
                || !c.grudge.neutralForAid(ally.getUniqueId())) return;
        Player owner=c.owner();
        if (owner==null || !owner.isAlliedTo(ally) || !ally.isAlliedTo(owner)
                || owner.isAlliedTo(foe) || !owner.canSee(ally) || !owner.canSee(foe)
                || owner.getLocation().distanceSquared(at)>radius*radius || !c.wolf.hasLineOfSight(ally)) return;
        Pack.History h=Pack.state(c).enemy(id);
        h.allyHit=h.observed=now;
        c.app.combat.request(c.ownerId);
    }

    static void receive(Combat combat, UUID ownerId, World world, Location incident, Player other,
                        double damage, EntityDamageEvent e, TrailFang app) {
        UUID id=other.getUniqueId();
        if (app.pets.isEmpty() || e.isCancelled() || ownerId.equals(id) || !participant(other,world)
                || !(e.getEntity() instanceof LivingEntity victim) || !ownerId.equals(pack(victim))
                || victim.isAlliedTo(other)) return;
        Player owner = victim instanceof Player p ? p : Bukkit.getPlayer(ownerId);
        if (owner!=null && (owner.isAlliedTo(other) || !owner.canSee(other))) return;
        if (victim instanceof Player && !participant(owner,world)) return;
        long now=app.time;
        Blow blow=e instanceof EntityDamageByEntityEvent by
                ? evidence(other,victim,by,damage,now,true) : contact(other,victim,e,damage,now);
        // Collateral sweep damage never creates intent. Once at war, it
        // still tells nearby packmates to spread out after an item swap.
        if(e.getCause()==DamageCause.ENTITY_SWEEP_ATTACK && !e.isCancelled() && damage>0) {
            for(Companion c:app.pets.values()) if(valid(c,ownerId,world,other) &&
                    c.grudge.foes.contains(id) && c.wolf.getLocation().distanceSquared(incident)<=256 &&
                    c.wolf.hasLineOfSight(other)) {
                Pack.State state=Pack.state(c);
                state.enemy(id).tactics.sweep=now;
                if(id.equals(state.foe))state.next=0;
            }
        }
        if (blow==null || blow.kind()==Kind.STRAY) return;
        boolean helper=helping(id,ownerId,world,blow.release());
        boolean request=false, warned=false, recorded=false;
        for (Companion c : List.copyOf(app.pets.values())) {
            if (!c.ownerId.equals(ownerId)) {
                if (victim instanceof Player ally && blow.kind()==Kind.DIRECT && blow.damage()>0)
                    support(c,ally,other,incident,now);
                continue;
            }
            if (!valid(c,ownerId,world,other)) continue;
            Wolf w=c.wolf;
            Pack.State state=Pack.state(c);
            Pack.History h=state.enemy(id);
            h.observed=now;
            c.grudge.harm(id,now);
            // Successful food appeasement or natural forgiveness also clears
            // the unfinished suspicion. Never use it to renew an old grudge.
            if (h.watched && c.grudge.neutralForAid(id)) {
                h.incoming.clear();
                h.watched=false;
            }
            Reaction reaction=h.incoming.observe(world.getUID(),blow,c.grudge.foes.contains(id),helper);
            if (reaction==Reaction.IGNORE) continue;
            boolean near=w.getLocation().distanceSquared(incident)<=256;
            if (reaction==Reaction.WATCH) {
                if (!helper && blow.kind()==Kind.DIRECT && blow.damage()>0) {
                    // Preserve existing food reconciliation and longer, older sanctions.
                    h.watched=true;
                    if (c.grudge.wary.getOrDefault(id,0L)<now+LONG) {
                        c.grudge.wary.put(id,now+LONG);
                        c.saveGrudge();
                    }
                }
                // Only one free wolf turns. A stray hit does not wake the sentries
                // or reset the pack's existing target, owner's order or retreat.
                if (!warned && near && w.getTarget()==null && c.canFight() && c.kite==null
                        && w.hasLineOfSight(other)) {
                    w.lookAt(other,35,25);
                    if (blow.kind()==Kind.DIRECT && !helper) c.cueGrowl(now);
                    warned=true;
                }
                continue;
            }
            h.watched=false;
            // The direct source of a confirmed attack is already known.
            // Do not require a second sight line through the damaged block.
            if (!recorded && near && !helper && blow.damage()>0 && (blow.kind()==Kind.DIRECT ||
                    blow.kind()==Kind.ARROW && !c.grudge.foes.contains(id))) {
                Reputation.harm(app,other,ownerId);
                recorded=true;
            }
            c.makeHostile(id);
            h.outgoing.clear();
            h.threat(now,victim instanceof Player,blow);
            Cohesion.changed(other);
            if(near && w.hasLineOfSight(other)) h.tactics.blow(other,e,blow,now);
            if (near && w.isSitting() && !w.isLeashed() && !w.isInsideVehicle() && w.hasAI() && w.isAware())
                c.wakeFromSit(now);
            if (w.isSitting()) continue;
            OwnerIntent.resumeSprint(c);
            if (c.canFight()) c.returningToOwner=false;
            if (id.equals(state.foe) && !state.avoiding && near) {
                state.next=0;
                Pack.role(other,c.ownerId).assistUntil=0;
            }
            request=true;
        }
        // Existing assignment, sentry, legality, escape and health checks choose
        // who can help. No mass setTarget, pressure reset or cancelled recalls.
        if (request) combat.request(ownerId);
    }

    // Only consulted after Combat.legal accepts the target. Preserve tier, guard
    // coverage and load balancing. Give recent pressure a short, fading priority.
    static int priority(int base, Companion c, LivingEntity target) {
        if (!(target instanceof Player p) || !c.grudge.foes.contains(p.getUniqueId())) return base;
        Pack.State s=Pack.data.get(c);
        Pack.History h=s==null ? null : s.enemies.get(p.getUniqueId());
        if (h==null) return base;
        long now=c.app.time;
        double gap=c.wolf.getLocation().distanceSquared(p.getLocation());
        int urgency=Math.max(Math.max(fade(now-h.ownerHit,64),fade(now-h.packHit,36)),
                Math.max(fade(now-h.order,44),fade(now-h.allyHit,24)));
        if (gap>16*16) urgency/=2;
        if (now<h.blockedUntil || p.isInWater() && gap>16) urgency-=60;
        return base + urgency + Campaign.bonus(c,p,now);
    }

    static int fade(long age, int peak) {
        return age<0 || age>=60 ? 0 : age<=20 ? peak : (int)((60-age)*peak/40);
    }
}
