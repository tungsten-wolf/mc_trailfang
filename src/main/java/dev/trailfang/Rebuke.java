package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;

/** A single non-hostile intervention. The wolf never gets an attack target.
 * Stop on lost sight, a real threat, unsafe footing or an owner command. */
final class Rebuke {
    final Companion guard;
    final Player visitor;
    final Limit limit;
    final HouseRules.Act act;
    final Location post;
    final long start,alert;
    private GuardRoom room;
    boolean tapped;
    private static Rebuke current;
    static boolean permit(boolean normal,Companion c,org.bukkit.entity.LivingEntity victim,EntityDamageByEntityEvent e){
        Rebuke r=current;
        return normal || r!=null && r.guard==c && r.visitor==victim && e.getDamager()==c.wolf &&
                e.getEntity()==victim && !e.isCancelled() && e.getCause()==DamageCause.ENTITY_ATTACK &&
                c.sitHome==r.post && c.wolf.getTarget()==null && Reputation.witness(c,r.visitor) &&
                !r.visitor.isBlocking() && r.visitor.getHealth()>2;
    }

    // Bound the vanilla bite only inside this wolf.attack() call. Never boost
    // damage, undo cancellation, bypass a shield, or touch unrelated combat.
    static final class Limit implements Listener {
        void attempt(Rebuke r){
            if(current!=null)return;
            current=r;
            try{r.guard.wolf.attack(r.visitor);}
            finally{current=null;}
        }
        @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
        public void cap(EntityDamageByEntityEvent e){
            var r=current;
            if(r==null || e.getDamager()!=r.guard.wolf || e.getEntity()!=r.visitor ||
                    e.getCause()!=DamageCause.ENTITY_ATTACK)return;
            double capDamage=(r.guard.app!=null && r.guard.app.cfg!=null && r.guard.app.cfg.initialized)?r.guard.app.cfg.rebukeMaxDamage:1.0;
            double max=r.visitor.getHealth()<=2?0:capDamage;
            if(e.getDamage()>max)e.setDamage(max);
            r.tapped=e.getFinalDamage()>0;
        }
    }
    Rebuke(Companion c,Player p,Limit limit,HouseRules.Act act){
        guard=c;visitor=p;this.limit=limit;this.act=act;
        start=c.app.time;
        c.wakeFromSit(start);
        post=c.sitHome;alert=c.sitAlertUntil;
    }
    boolean step(){
        Companion c=guard;
        Wolf w=c.wolf;
        Player p=visitor;
        long t=c.app.time;
        if(post==null || c.sitHome!=post || c.sitAlertUntil!=alert || t-start>60 ||
                c.app.pets.get(w.getUniqueId())!=c || !Reputation.witness(c,p) ||
                !Reputation.ready(c) || c.grudge.foes.contains(p.getUniqueId()) ||
                p.getHealth()<=2 || p.isBlocking() || p.isInsideVehicle() ||
                w.getWorld()!=post.getWorld())return false;
        if(w.isSitting())return t-start<=2;
        var at=w.getLocation();
        var goal=p.getLocation();
        if(!c.canFight() || c.hazardAt(at) || c.hazardAt(goal) || post.distanceSquared(at)>100)return false;
        if(room==null || (t-start)%4==0)room=new GuardRoom(post);
        if(!room.inside(goal))return false;
        double gap=at.distance(goal);
        double bite=Tactics.meleeReach(w.getWidth(),p.getWidth());
        w.lookAt(p,35,25);
        if(gap<=bite){
            if(t<c.nextAttack || CombatRules.waitHit(c,p) || p.getNoDamageTicks()>0 || !p.isOnGround())return true;
            if(!new GuardRoom(post).inside(goal))return false;
            c.nextAttack=Math.max(c.nextAttack,t+c.app.cfg.attackTicks);
            limit.attempt(this);
            return false;
        }
        double dx=goal.getX()-at.getX(),dz=goal.getZ()-at.getZ(),length=Math.hypot(dx,dz);
        if(length<.25)return true;
        double scale=Math.min(1.6,Math.max(.25,length-bite*.7))/length;
        Location aim=at.clone().add(dx*scale,0,dz*scale);
        Location pad=Traversal.walk(c,at,aim,true);
        if(pad==null || !room.inside(pad) || !Perch.guardRoom(c,pad) || c.hazardAt(pad) ||
                Landing.touchesSculk(pad) || !c.motion.safeCombatPath(at,pad))return false;
        return Precision.steer(w,pad,Math.min(1,c.app.cfg.chaseSpeed));
    }
    void finish(){
        Companion c=guard;
        if(post!=null && post==c.sitHome && c.sitAlertUntil==alert && c.wolf.isValid() &&
                c.wolf.getTarget()==null && !c.grudge.foes.contains(visitor.getUniqueId()) &&
                !c.retreating && !c.onUrgentMission())c.sitAlertUntil=Math.min(alert,c.app.time);
    }
}
