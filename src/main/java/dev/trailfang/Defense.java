package dev.trailfang;

import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.util.Vector;
import java.util.*;

final class Defense {
    static double engage(boolean guard,double ratio,double base,double adjustment,double cap) {
        return guard?4.5:Tactics.reach(ratio,base,adjustment,cap);
    }
    static boolean overwhelmed(int hunters,int pack) { return hunters>=6 || hunters>1 && hunters>pack/2; }
    static boolean shouldHold(boolean marked,boolean pursuing,boolean shot,double distanceSq,double reach) {
        return pursuing && !marked && !shot && distanceSq>reach*reach;
    }
    static boolean canHelp(boolean hostile,double health,double threshold,double range,double allySq,
                           double wolfSq,double mobSq,boolean fired) {
        return !hostile && health>=threshold && range>0 && allySq<=range*range && wolfSq<=range*range
                && (fired || mobSq<=36);
    }
    static boolean help(Companion pet, Player owner, Player ally, Mob enemy, boolean fired) {
        if (ally==owner || !ally.isOnline() || ally.isDead() || ally.getWorld()!=owner.getWorld()
                || ally.getGameMode()==GameMode.CREATIVE || ally.getGameMode()==GameMode.SPECTATOR
                || !owner.canSee(ally) || enemy.getTarget()!=ally && !fired || enemy.isAlliedTo(ally)) return false;
        Location at=ally.getLocation();
        boolean urgent=pet.app.combat.urgency.urgent(ally,enemy) || CombatRules.ranged(enemy);
        boolean pursuing=urgent && ally.getUniqueId().equals(pet.assisting) && enemy.getUniqueId().equals(pet.focus);
        return canHelp(!pet.grudge.neutralForAid(ally.getUniqueId()),pet.wolf.getHealth()/pet.maxHP(),
                pet.app.cfg.assistRatio,pet.app.cfg.assistRadius,at.distanceSquared(owner.getLocation()),
                pursuing?0:at.distanceSquared(pet.wolf.getLocation()),at.distanceSquared(enemy.getLocation()),fired || urgent);
    }

    static int flank(int order) {
        return order==0 ? 0 : ((order+1)/2)*(order%2==1?1:-1);
    }
}
