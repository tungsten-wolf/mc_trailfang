package dev.trailfang;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;
import io.papermc.paper.event.entity.EntityKnockbackEvent;

/** One landed rescue per ignition. A missed attack may be handed to one other wolf. */
final class CreeperRescue {
    static final double PROTECTION_SQ=3*3;
    static final double SCREEN_SQ=4*4;
    static final double REACH=Tactics.meleeReach(.6,.6);
    /** Blocks per tick on the way there, with room for the start, and the furthest a wolf sets out from. */
    static final double RUN=.30, FAR=6;
    static final class Fuse {
        final Creeper mob;
        UUID rescuer;
        final long deadline;
        boolean spent, retried;
        UUID failed;
        boolean release(boolean landed,boolean observed,int left) {
            if (!spent || retried || landed || observed || left<2) return false;
            retried=true;
            failed=rescuer;
            spent=false;
            return true;
        }
        Fuse(Creeper mob, UUID rescuer, long deadline) {
            this.mob=mob;
            this.rescuer=rescuer;
            this.deadline=deadline;
        }
        boolean claim(UUID wolf) {
            if (spent || wolf.equals(failed) || !rescuer.equals(wolf)) return false;
            spent=true;
            return true;
        }
    }
    private final Map<UUID,Fuse> primed=new HashMap<>();
    private static final class Strike {
        final Companion pet;
        final Creeper enemy;
        final Vector away;
        boolean landed, observed, fallback;
        Strike(Companion pet, Creeper enemy, Vector away) {
            this.pet=pet; this.enemy=enemy; this.away=away;
        }
    }
    private Strike strike;

    void tick(long now) {
        sweeps.values().removeIf(s->now-s.time>2);
        primed.values().removeIf(f->!f.mob.isValid() || f.mob.isDead() || f.mob.getFuseTicks()<=0
                || !f.spent && now>f.deadline);
    }
    boolean spent(Creeper mob) {
        Fuse fuse=primed.get(mob.getUniqueId());
        return fuse!=null && fuse.spent;
    }
    static boolean guardable(boolean targetingOwner,double ownerSq,double range,boolean spent) {
        return targetingOwner && !spent && ownerSq<=Math.min(144,range*range);
    }
    static boolean guarding(Companion c,Creeper enemy) {
        return c.app.time<c.escortUntil || c.intercept==enemy;
    }
    static boolean hold(boolean posted,double distanceSq,int remaining,boolean powered,boolean anotherBlast) {
        return posted && !anotherBlast && distanceSq<=REACH*REACH && remaining>(powered?16:12);
    }
    static boolean canProtect(boolean posted,double ownerSq,double distance,int remaining,boolean clear) {
        // An escort already in reach can protect a slightly wider area without charging.
        if (posted && ownerSq<=PROTECTION_SQ && clear && distance>REACH && distance<=2.75
                && remaining>=7+Math.ceil((distance-REACH)/RUN)) return true;
        if (posted && ownerSq<=SCREEN_SQ && distance<=REACH) return clear && remaining>0;
        return inTime(ownerSq,distance,remaining,clear);
    }
    static boolean inTime(double ownerSq,double distance,int remaining,boolean clear) {
        if (!clear || ownerSq>PROTECTION_SQ || distance>FAR || remaining<=0) return false;
        // A wolf already in reach can swat immediately. Never start a late charge.
        return distance<=REACH || remaining>=9+Math.ceil((distance-REACH)/RUN);
    }
    static boolean risk(boolean posted,double ownerSq,double distance,int left,boolean clear,
                        double health,double armor,boolean charged) {
        if (canProtect(posted,ownerSq,distance,left,clear)) return true;
        if (!clear || charged || health<.65 || left<=0) return false;
        int margin=(health>=.85?2:1)+(armor>=15?2:armor>=8?1:0);
        double range=3+.25*margin;
        if (ownerSq>range*range || distance>FAR+.25*margin) return false;
        return distance<=REACH || left>=9-margin+Math.ceil((distance-REACH)/RUN);
    }
    static boolean shieldCovers(boolean blocking,Vector look,Vector toCreeper) {
        if (!blocking) return false;
        Vector facing=look.clone().setY(0), dir=toCreeper.clone().setY(0);
        if (facing.lengthSquared()<1e-6 || dir.lengthSquared()<1e-6) return false;
        return facing.normalize().dot(dir.normalize())>=.35;
    }
    static final class ShieldWindow {
        private record Pair(UUID player,UUID bomb){}
        private record Span(long first,long last){}
        private final Map<Pair,Span> spans=new HashMap<>();
        private final Map<Pair,Creeper> acknowledged=new HashMap<>();
        private static boolean burning(Creeper bomb){
            return bomb.isValid() && !bomb.isDead() && (bomb.isIgnited() || bomb.getFuseTicks()>0);
        }
        void observe(UUID player,Creeper bomb,long now){
            UUID id=bomb.getUniqueId();
            sample(player,id,now);
            if(covered(player,id,now) && burning(bomb))acknowledged.put(new Pair(player,id),bomb);
        }
        boolean skip(UUID player,UUID bomb,long now){
            return covered(player,bomb,now) || acknowledged.containsKey(new Pair(player,bomb));
        }
        void sample(UUID player,UUID bomb,long now){
            Pair key=new Pair(player,bomb);
            Span old=spans.get(key);
            spans.put(key,new Span(old==null || old.last<now-1?now:old.first,now));
        }
        void expire(long now){
            spans.values().removeIf(v->v.last!=now);
            acknowledged.values().removeIf(bomb->!burning(bomb));
        }
        boolean covered(UUID player,UUID bomb,long now){
            Span span=spans.get(new Pair(player,bomb));
            return span!=null && span.last==now && now-span.first>=16;
        }
    }
    private final ShieldWindow shields=new ShieldWindow();
    void observe(TrailFang app){
        // Sample once per blocking owner, even before a fuse starts or a wolf is in reach.
        Set<UUID> seen=new HashSet<>();
        for(Companion c:app.pets.values()){
            Player p=c.owner();
            if(p==null || !p.isBlocking() || !seen.add(c.ownerId))continue;
            Location at=p.getLocation();
            for(Creeper bomb:at.getWorld().getNearbyEntitiesByType(Creeper.class,at,12)){
                if(shieldCovers(true,at.getDirection(),bomb.getLocation().toVector().subtract(at.toVector())))
                    shields.observe(c.ownerId,bomb,app.time);
            }
        }
        shields.expire(app.time);
    }
    boolean skip(UUID owner,Creeper bomb,long now){
        return shields.skip(owner,bomb.getUniqueId(),now);
    }
    private boolean possible(Companion c,Player owner,Creeper enemy) {
        return possible(c,owner,enemy,false);
    }
    private boolean possible(Companion c,Player owner,Creeper enemy,boolean backup) {
        Wolf wolf=c.wolf;
        if (owner==null || c.retreating || c.restricted || c.pressure.fleeing(c.app.time)
                || c.motion.airborne() || (c.escape!=null && !backup) || c.app.time<c.recallUntil
                || !wolf.isAdult() || !wolf.isTicking() || !c.free() || !c.ownedBy(owner)
                || wolf.getWorld()!=enemy.getWorld() || owner.getWorld()!=enemy.getWorld() || !owner.isOnline()
                || c.intercept!=null && c.intercept!=enemy || enemy.isMarkedInvulnerable()
                || CombatRules.protectedMob(enemy) || enemy.isAlliedTo(owner) || wolf.isAlliedTo(enemy)) return false;
        Location at=enemy.getLocation();
        if (skip(owner.getUniqueId(),enemy,c.app.time)) return false;
        var armor=wolf.getAttribute(org.bukkit.attribute.Attribute.ARMOR);
        return risk(guarding(c,enemy),at.distanceSquared(owner.getLocation()),at.distance(wolf.getLocation()),
                enemy.getMaxFuseTicks()-enemy.getFuseTicks(),wolf.hasLineOfSight(enemy),
                wolf.getHealth()/c.maxHP(),armor==null?0:armor.getValue(),enemy.isPowered());
    }
    static double priority(boolean posted,double distanceSq) {
        return posted && distanceSq<=REACH*REACH ? distanceSq-REACH*REACH-1 : distanceSq;
    }
    private Companion nearest(Companion c,Player owner,Creeper enemy) {
        Companion first=c;
        Location at=enemy.getLocation();
        double best=priority(guarding(c,enemy),c.wolf.getLocation().distanceSquared(at));
        for (LivingEntity e:enemy.getWorld().getNearbyLivingEntities(at,5,5,e->e instanceof Wolf)) {
            Companion other=c.app.pet((Wolf)e);
            if (other==null || other==c) continue;
            double d=priority(guarding(other,enemy),e.getLocation().distanceSquared(at));
            if (d<best && possible(other,owner,enemy)) { first=other; best=d; }
        }
        return first;
    }
    // Retry once with another wolf only if the server never registered a hit or knockback.
    static Vector opening(Vector away,java.util.function.ToDoubleFunction<Vector> clearance) {
        Vector best=away;
        double value=clearance.applyAsDouble(away);
        if (value>=5) return away;
        for (int angle:new int[]{30,-30,55,-55,75,-75,89,-89}) {
            Vector dir=away.clone().rotateAroundY(Math.toRadians(angle));
            double score=clearance.applyAsDouble(dir)*(.65+.35*away.dot(dir));
            if (score>value+.15) { best=dir; value=score; }
        }
        return best;
    }
    private static double clear(Creeper mob,Vector dir) {
        Location at=mob.getLocation();
        for (int i=1;i<=20;i++) {
            Location next=at.clone().add(dir.clone().multiply(i*.25));
            if (!Landing.safeStep(next) || !next.getWorld().getWorldBorder().isInside(next)
                    || mob.collidesAt(next)) return (i-1)*.25;
        }
        return 5;
    }
    boolean approaching(Companion c, Creeper enemy,boolean anotherBlast) {
        Player owner=c.owner();
        UUID id=enemy.getUniqueId();
        Fuse fuse=primed.get(id);
        boolean backup=fuse!=null && fuse.retried;
        if ((fuse!=null && fuse.spent) || !possible(c,owner,enemy,backup)) return false;
        double distanceSq=c.wolf.getLocation().distanceSquared(enemy.getLocation());
        if (anotherBlast && distanceSq>REACH*REACH) return false;
        int remaining=enemy.getMaxFuseTicks()-enemy.getFuseTicks();
        if (fuse!=null && fuse.retried) {
            if (fuse.failed.equals(c.wolf.getUniqueId()) || distanceSq>REACH*REACH || CombatRules.waitHit(c,enemy)) return false;
            fuse.rescuer=c.wolf.getUniqueId();
        }
        if (fuse!=null && !fuse.rescuer.equals(c.wolf.getUniqueId())) {
            Companion assigned=c.app.pets.get(fuse.rescuer);
            if (assigned!=null && possible(assigned,assigned.owner(),enemy)) return false;
            fuse=null;
        }
        if (fuse==null) {
            Companion first=nearest(c,owner,enemy);
            fuse=new Fuse(enemy,first.wolf.getUniqueId(),c.app.time+Math.max(12,remaining));
            primed.put(id,fuse);
        }
        if (!fuse.rescuer.equals(c.wolf.getUniqueId())) return false;
        c.disengage();
        c.fetch=null;
        if (distanceSq>REACH*REACH || !backup && hold(true,distanceSq,remaining,enemy.isPowered(),anotherBlast)) {
            if (c.app.time>=fuse.deadline) { fuse.spent=true; return false; }
            if (c.intercept!=enemy) c.cueGrowl(c.app.time);
            c.intercept=enemy;
            return true;
        }
        if (!backup && remaining>3 && CombatRules.waitHit(c,enemy) && !anotherBlast) {
            if (c.intercept!=enemy) c.cueGrowl(c.app.time);
            c.intercept=enemy;
            return true;
        }
        if (strike!=null || !fuse.claim(c.wolf.getUniqueId())) return false;
        c.cueGrowl(c.app.time);
        c.intercept=null;
        Strike hit=bite(c,owner,enemy);
        fuse.release(hit.landed,hit.observed,remaining);
        return false;
    }
    /** Outside the 60 degrees to either side that a player watches. */
    static boolean behind(Vector look,Vector toCreeper) {
        Vector facing=look.clone().setY(0), dir=toCreeper.clone().setY(0);
        if (facing.lengthSquared()<1e-6 || dir.lengthSquared()<1e-6) return false;
        return facing.normalize().dot(dir.normalize())<.5;
    }

    private static final double SWEEP=11;
    private record Sweep(UUID wolf,long time) {}
    private final Map<UUID,Sweep> sweeps=new HashMap<>();

    /** One wolf for each creeper. */
    private boolean free(Creeper mob,Companion c) {
        Sweep taken=sweeps.get(mob.getUniqueId());
        return taken==null || taken.wolf.equals(c.wolf.getUniqueId()) || c.app.time-taken.time>2;
    }

    /**
     * The wolf that stays with the owner goes for a creeper coming from behind before it hisses. The bite pushes it away
     * from the owner and turns it on the wolf, which then runs. Once the fuse burns the rules above take over.
     */
    boolean sweep(Companion c) {
        // Orders are given to wolves without a task, so one on its way here is no longer the guard.
        if (!c.guardDuty && !(c.intercept instanceof Creeper) || strike!=null || c.sitHome!=null) return false;
        Player owner=c.owner();
        Wolf wolf=c.wolf;
        if (owner==null || c.retreating || c.restricted || c.pressure.fleeing(c.app.time) || c.motion.airborne()
                || c.app.time<c.recallUntil || !wolf.isAdult() || !c.free() || wolf.isInWater()
                || owner.getWorld()!=wolf.getWorld() || wolf.getHealth()<c.maxHP()*.5) return false;
        Location at=owner.getLocation();
        Creeper best=null;
        double near=SWEEP*SWEEP;
        for (Creeper mob:at.getWorld().getNearbyEntitiesByType(Creeper.class,at,SWEEP)) {
            double d=mob.getLocation().distanceSquared(at);
            if (d>=near || mob.getTarget()!=owner || mob.getFuseTicks()>0 || mob.isIgnited() || mob.isMarkedInvulnerable()
                    || CombatRules.protectedMob(mob) || mob.isAlliedTo(owner) || skip(owner.getUniqueId(),mob,c.app.time)
                    || !behind(at.getDirection(),mob.getLocation().toVector().subtract(at.toVector()))
                    || !wolf.hasLineOfSight(mob) || !free(mob,c)) continue;
            best=mob;
            near=d;
        }
        if (best==null) return false;
        sweeps.put(best.getUniqueId(),new Sweep(wolf.getUniqueId(),c.app.time));
        if (wolf.getTarget()!=null || c.focus!=null) c.disengage();
        c.fetch=null;
        if (c.intercept!=best) c.cueGrowl(c.app.time);
        c.intercept=best;
        if (wolf.getLocation().distanceSquared(best.getLocation())<=REACH*REACH && c.app.time>=c.nextAttack && !CombatRules.waitHit(c,best)) bite(c,owner,best);
        return true;
    }

    private Strike bite(Companion c,Player owner,Creeper enemy) {
        c.wolf.getPathfinder().stopPathfinding();
        c.wolf.lookAt(enemy,90,60);
        c.nextAttack=c.app.time+c.app.cfg.attackTicks;
        Strike hit=new Strike(c,enemy,opening(CombatRules.away(owner,enemy),dir->clear(enemy,dir)));
        strike=hit;
        try {
            c.wolf.swingMainHand();
            c.wolf.attack(enemy);
            // Respect cancelled knockback, cancelled damage and normal damage immunity.
            if (hit.landed && !hit.observed && enemy.isValid() && !enemy.isDead()) {
                hit.fallback=true;
                enemy.knockback(.6,-hit.away.getX(),-hit.away.getZ());
            }
        } finally {
            strike=null;
        }
        return hit;
    }

    boolean matches(Companion c, LivingEntity victim) {
        return strike!=null && strike.pet==c && strike.enemy==victim;
    }
    void confirm() { strike.landed=true; }

    static Vector shove(Vector velocity,Vector away) {
        return away.clone().multiply(1.5*Math.hypot(velocity.getX(),velocity.getZ()))
                .setY(Math.max(0,velocity.getY()));
    }
    boolean redirect(EntityKnockbackEvent event) {
        if (strike==null || event.getEntity()!=strike.enemy) return false;
        strike.observed=true;
        if (!event.isCancelled() && strike.landed)
            event.setKnockback(strike.fallback?CombatRules.outward(event.getKnockback(),strike.away):shove(event.getKnockback(),strike.away));
        return true;
    }
}
