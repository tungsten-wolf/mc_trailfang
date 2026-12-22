package dev.trailfang;

import java.util.*;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.bukkit.FluidCollisionMode;
import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffectType;

final class ThreatCheck {
    private record Route(Location start,Location goal,long until,Location end) {}
    private final Map<UUID,Route> paths=new HashMap<>();
    private long sweep;
    static double attr(LivingEntity e,Attribute a) {
        var value=e.getAttribute(a);
        return value==null?0:value.getValue();
    }
    static boolean lethal(double hit,double hp,double armor,double tough,int resistance) {
        double points=Math.min(20,Math.max(armor*.2,armor-hit/(2+tough*.25)));
        return hp<=hit*(1-points/25)*Math.max(0,1-.2*resistance);
    }
    static boolean lethal(double power,LivingEntity e) {
        var effect=e.getPotionEffect(PotionEffectType.RESISTANCE);
        return lethal(power,e.getHealth()+e.getAbsorptionAmount(),attr(e,Attribute.ARMOR),
                attr(e,Attribute.ARMOR_TOUGHNESS),effect==null?0:effect.getAmplifier()+1);
    }
    record Reach(double min,double max,double margin) {
        boolean contains(double distance) {
            return distance+margin>=min && distance<=max+margin;
        }
    }
    static Reach weapon(Mob mob) {
        var gear=mob.getEquipment();
        if (gear==null) return null;
        return PlatformBridge.mobWeaponReach(gear.getItemInMainHand());
    }
    static boolean melee(BoundingBox a,BoundingBox b) {
        if (a.getMaxY()<=b.getMinY() || b.getMaxY()<=a.getMinY()) return false;
        double dx=Math.max(0,Math.max(a.getMinX()-b.getMaxX(),b.getMinX()-a.getMaxX()));
        double dz=Math.max(0,Math.max(a.getMinZ()-b.getMaxZ(),b.getMinZ()-a.getMaxZ()));
        return dx*dx+dz*dz<=1.25*1.25;
    }
    static boolean open(Location eye,Vector point,Reach reach) {
        Vector delta=point.clone().subtract(eye.toVector());
        double distance=delta.length();
        if (reach!=null && !reach.contains(distance)) return false;
        if (distance<.001) return true;
        return eye.getWorld().rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,false)==null;
    }
    static boolean attackFrom(Mob mob,Player owner,Location at,boolean ranged,Reach reach) {
        if (at==null || at.getWorld()!=owner.getWorld() || !at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4)) return false;
        var box=owner.getBoundingBox();
        var body=mob.getBoundingBox().shift(at.toVector().subtract(mob.getLocation().toVector()));
        if (!ranged && reach==null && !melee(body,box)) return false;
        Location eye=at.clone().add(0,mob.getEyeHeight(),0);
        if (ranged && eye.distanceSquared(owner.getEyeLocation())>32*32) return false;
        if (ranged) reach=null;
        var nearest=new Vector(Math.clamp(eye.getX(),box.getMinX(),box.getMaxX()),
                Math.clamp(eye.getY(),box.getMinY(),box.getMaxY()),
                Math.clamp(eye.getZ(),box.getMinZ(),box.getMaxZ()));
        return open(eye,box.getCenter(),reach) || open(eye,owner.getEyeLocation().toVector(),reach)
                || open(eye,nearest,reach);
    }
    boolean canThreaten(Mob mob,Player owner,boolean ranged,long now,Reach reach) {
        if (now>=sweep) {
            paths.values().removeIf(r->r.until<=now);
            sweep=now+40;
        }
        if (!mob.hasAI() || !mob.isAware()) return false;
        Location a=mob.getLocation(),b=owner.getLocation();
        if (!ranged && reach==null && attr(mob,Attribute.ATTACK_DAMAGE)<=0) return false;
        if (ranged && mob.hasLineOfSight(owner) || attackFrom(mob,owner,a,ranged,reach)) return true;
        if (mob instanceof Enderman && mob.getTarget()==owner) return true;
        var nav=mob.getPathfinder();
        var path=nav.getCurrentPath();
        Location actual=path==null?null:path.getFinalPoint();
        if (actual!=null && attackFrom(mob,owner,actual,ranged,reach)) return true;
        var old=paths.get(mob.getUniqueId());
        Location end;
        if (old!=null && now<old.until && old.start.getWorld()==a.getWorld()
                && old.start.distanceSquared(a)<1 && old.goal.distanceSquared(b)<1)
            end=old.end;
        else {
            path=nav.findPath(owner);
            end=path==null?null:path.getFinalPoint();
            paths.put(mob.getUniqueId(),new Route(a,b,now+8,end));
        }
        // Avoid testing the same blocked endpoint twice without caching line of sight.
        return end!=null && !end.equals(actual) && !end.equals(a) && attackFrom(mob,owner,end,ranged,reach);
    }
}
