package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

/** Short memory of observed attacks by a known player. No grudge or score changes. */
final class Counterplay {
    long axe=-9999,sweep=-9999,fire=-9999,shot=-9999,shore=-9999,repeat=-9999;
    private int lures;
    private Location trap;

    void reset() {
        axe=sweep=fire=shot=shore=repeat=-9999;
        trap=null;lures=0;
    }

    void blow(Player p,EntityDamageEvent event,BattleMemory.Blow blow,long now) {
        if(blow.kind()==BattleMemory.Kind.CONTACT) {fire=now;return;}
        if (event.getCause()!=EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        String hand=p.getInventory().getItemInMainHand().getType().name();
        if(hand.endsWith("_AXE") || hand.equals("MACE")) axe=now;
        if(hand.endsWith("_SWORD")) sweep=now;
    }

    static void seen(TrailFang app,Player p,Location block) {
        for(Companion c:app.pets.values()) {
            if(c.wolf.getWorld()!=p.getWorld() || !c.grudge.foes.contains(p.getUniqueId()) ||
                    c.wolf.getLocation().distanceSquared(p.getLocation())>48*48 || !c.wolf.hasLineOfSight(p))continue;
            Player owner=c.owner();
            if(!c.free() || c.wolf.isAlliedTo(p) || owner!=null && (!owner.canSee(p) || owner.isAlliedTo(p)))continue;
            Pack.State s=Pack.state(c);
            Pack.History h=s.enemy(p.getUniqueId());
            if(block==null) h.tactics.shot=app.time;
            else {
                h.tactics.fire=app.time;
                h.tactics.trap=block.clone();
            }
            h.observed=app.time;
            if(p.getUniqueId().equals(s.foe))s.next=0;
        }
    }

    boolean opening(Player p,long t) {
        if(p.isBlocking())return false;
        if(t-axe<=10 || t-shot<=7 && PvpTactics.holdingRanged(p)) return true;
        if(p.hasActiveItem()) {
            Material item=p.getActiveItem().getType();
            return item.isEdible() || item==Material.POTION;
        }
        return false;
    }

    boolean wide(Player p,long t) {
        return t-sweep<=50 || p.getInventory().getItemInMainHand().getType().name().endsWith("_SWORD") ||
                t-fire<=48;
    }

    double trapCost(Location goal,long t) {
        if(trap==null || trap.getWorld()!=goal.getWorld() || t-fire>64) return 0;
        return Math.max(0,3-goal.distance(trap))*1.5;
    }

    // A player stepping back and forth across the same shoreline should not
    // keep resetting the pack's decision to hold dry ground.
    boolean bait(boolean wet,long t,double gap,double reach,boolean urgent) {
        if(wet) {
            if(t-shore>5) {
                lures=t-shore>100?1:Math.min(4,lures+1);
                if(lures>=2)repeat=t;
            }
            shore=t;
        }
        return !urgent && t-repeat<32 && gap>reach+1;
    }

    /** One fit packmate takes the short approach while another is focused or
     * injured. Being too weak, already behind, or already in reach overrides it. */
    static UUID helper(List<Companion> group,Player foe,Location middle,long t) {
        if(group.isEmpty())return null;
        Companion first=group.getFirst();
        boolean relief=false;
        for(Companion m:first.app.pets.values()) {
            if(!first.ownerId.equals(m.ownerId) || m.wolf.getWorld()!=middle.getWorld() ||
                    m.wolf.getLocation().distanceSquared(middle)>100 || m.wolf.isSitting()) continue;
            Pack.State s=Pack.data.get(m);
            if(s==null && m.wolf.getTarget()!=foe) continue;
            if(s==null)s=Pack.state(m);
            Pack.History h=s.enemies.get(foe.getUniqueId());
            if(h!=null && t-h.hurtAt<=24 && (m.retreating || h.hurt>=4 || Vitals.of(m).wounded(t)) ||
                    m.wolf.getTarget()==foe && (s.evasion.pressured(t) || Evasion.aimed(m,foe,m.wolf.getLocation()))) {
                relief=true;
                break;
            }
        }
        if(!relief)return null;
        double best=Double.NEGATIVE_INFINITY;
        UUID id=null;
        var front=middle.getDirection().setY(0);
        if(front.lengthSquared()>.001)front.normalize();
        for(Companion m:group) {
            Pack.State s=Pack.state(m);
            if(s.avoiding || s.evasion.pressured(t) || t-s.enemy(foe.getUniqueId()).hurtAt<=18 ||
                    !m.canFight() || !m.wolf.hasLineOfSight(foe) || Evasion.aimed(m,foe,m.wolf.getLocation()))continue;
            Vitals v=Vitals.of(m);
            if(v.exposure>.59)continue;
            Location at=m.wolf.getLocation();
            double merit=3*v.readiness()-.23*at.distance(middle)+.23*KitTactics.relief(m,v,at,middle,front,t);
            if(merit>best){best=merit;id=m.wolf.getUniqueId();}
        }
        return id;
    }
}
