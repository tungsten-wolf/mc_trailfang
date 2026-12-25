package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * One bucket covers the floor of a whole room. The paws stay on the floor in it, so it is slow
 * ground and not a river. Every rule that keeps a wolf at the edge of real water used to stop it
 * here as well, and whoever poured the bucket could rest a few blocks away.
 *
 * Only a way without a dry alternative goes through, and only while the water is one block deep
 * over solid ground all the way. The wolf first waits as long as {@link Resolve} asks for, so the
 * pack goes in together.
 */
final class Puddle {
    /** Longest way through. The far side of a big room, not a flooded valley. */
    static final double FAR=14;
    private long active=-100, next;
    private boolean moving;

    void reset() { active=-100;next=0;moving=false; }

    /**
     * What wading at a sword on the bank has cost the pack. A wolf that climbs out of the water has no footing for a
     * moment. Bites are worth some blows, but after a few blows more than that the pack waits on the dry side and
     * lets the next attempt start fresh.
     */
    static final class Price {
        private static final int BLOWS=8, BITE=3, MEMORY=200, REST=240;
        private int blows;
        private long last=-1000, until=-1;

        void struck(long t) {
            if(t-last>MEMORY)blows=0;
            last=t;
            if(++blows<BLOWS)return;
            blows=0;
            until=t+REST;
        }

        void bitten() { blows=Math.max(0,blows-BITE); }

        boolean high(long t) { return t<until; }
    }

    /** Whether the feet touch the bottom here with the head in the air. */
    static boolean at(Companion c, Location feet) {
        return Traversal.loaded(feet) && ShoreApproach.water(feet) && Evasion.shallow(c,feet,null);
    }

    /** Water near this fight, and all of it one block deep where the two stand and right beside the opponent. */
    static boolean ground(Companion c, Player p, Location here, Location center) {
        boolean wet=c.wades() || p.isInWater() || c.wolf.isInWater() || ShoreApproach.water(center);
        if(deep(p) || deep(c.wolf) || ShoreApproach.water(center) && !floor(c,center))return false;
        for(int i=0;i<4;i++) {
            Location side=center.clone().add(i==0?1:i==1?-1:0,0,i==2?1:i==3?-1:0);
            if(!ShoreApproach.water(side))continue;
            if(!floor(c,side))return false;
            wet=true;
        }
        return wet;
    }

    private static boolean floor(Companion c, Location at) {
        return at(c,at) || !ShoreApproach.waterBlock(at.getBlock()) && at(c,at.clone().subtract(0,1,0));
    }

    /** On its feet, also while the water lifts it a little. */
    static boolean footed(LivingEntity e) {
        return e.isOnGround() || e.isInWater() && !deep(e) && e.getLocation().getY()-e.getLocation().getBlockY()<.5;
    }

    /** In water that carries the body. In a puddle the feet are on the ground, and everything that works on land works. */
    static boolean deep(LivingEntity e) {
        if(!e.isInWater())return false;
        Location at=e.getLocation();
        var feet=at.getBlock();
        var floor=feet.getRelative(0,-1,0);
        // Only the edge of the body is in the water, or it has just hopped out of it.
        if(!ShoreApproach.waterBlock(feet)) {
            if(!floor.isLiquid())return floor.isPassable();
            feet=floor;
            floor=feet.getRelative(0,-1,0);
        }
        var head=feet.getRelative(0,1,0);
        return floor.isLiquid() || floor.isPassable() || head.isLiquid();
    }

    /** Running water, as it spreads from a bucket. */
    static boolean poured(Location feet) {
        return feet.getBlock().getType()==Material.WATER &&
                feet.getBlock().getBlockData() instanceof Levelled level && level.getLevel()>0 && level.getLevel()<8;
    }

    /** A strip of ground that leaves no room to the sides, or breaks under the paws. Shallow water beside it is room. */
    static boolean narrow(Companion c, Location at) {
        if(!NarrowLane.unsafe(at))return false;
        if(!Traversal.loaded(at) || NarrowLane.fragile(at))return true;
        for(int i=0;i<4;i++)if(at(c,at.clone().add(i==0?1:i==1?-1:0,0,i==2?1:i==3?-1:0)))return false;
        return true;
    }

    enum Way { NONE, DRY, WET }

    /** Whether every step of this route is dry or in a puddle. */
    static Way way(Companion c, Player p, Location here, PathResult route) {
        List<Location> steps=PathNodes.steps(c,route);
        boolean wet=at(c,here);
        int sources=0;
        Location last=here;
        for(int i=Math.max(0,route.getNextPointIndex());i<steps.size();i++) {
            Location to=steps.get(i);
            if(to.getWorld()!=last.getWorld() || to.distanceSquared(last)<.04)continue;
            boolean water=ShoreApproach.water(to);
            if(water && !at(c,to) || !water && !Traversal.step(to,c) || !Traversal.edge(last,to,c) ||
                    last.getY()-to.getY()>3.05 || c.hazardAt(to) || !Stride.inside(c,p,to) ||
                    Counterplay.pitted(c,to) || !c.motion.safeCombatPath(last,to))return Way.NONE;
            // A bucket or two. Lakes and rivers belong to Bank, Shoal and SwimChase.
            if(water && !poured(to) && ++sources>2)return Way.NONE;
            wet|=water;
            last=to;
        }
        return wet ? Way.WET : Way.DRY;
    }

    /** Water is dear to the pathfinder, so in a wide puddle its search can end at the foot of the bank. The step from
     * there is found when the wolf stands in front of it. */
    static boolean foot(Companion c, Location here, PathResult route, Location center) {
        Location end=PathNodes.end(c,route);
        return end!=null && end.getWorld()==center.getWorld() && end.distance(center)<=2.6 &&
                center.getY()-end.getY()<=1.1 && here.distanceSquared(end)>1;
    }

    /** The bank is a step up. Paddling against it takes a second under the opponent's sword, so take it with one
     * jump, as on dry ground. */
    private static void hop(Companion c, Location here, Pathfinder nav) {
        var w=c.wolf;
        var route=nav.getCurrentPath();
        Location to=route==null?null:route.getNextPoint();
        if(!w.isInWater() || to==null || to.getWorld()!=here.getWorld() || ShoreApproach.water(to))return;
        double x=to.getX()+.5-here.getX(),z=to.getZ()+.5-here.getZ(),d=Math.hypot(x,z),up=to.getY()-here.getBlockY();
        if(up<.5 || up>1.1 || d<.3 || d>1.6 || w.getVelocity().getY()>.1 ||
                !at(c,here) || here.getY()-here.getBlockY()>.45)return;
        w.setVelocity(w.getVelocity().setY(.42).add(new org.bukkit.util.Vector(x/d*.12,0,z/d*.12)));
    }

    boolean move(Companion c, Pack.State s, Player p, Location here, Location center, Pathfinder nav,
                 double bite, double d, boolean blocked, long t) {
        var w=c.wolf;
        boolean fresh=t-active>4;
        if(d<=bite && w.hasLineOfSight(p) || d>FAR || !blocked && fresh && !poured(here) && !poured(center) && !at(c,here) || w.isUnderWater() || !w.isOnGround() && !w.isInWater() ||
                c.diving.active || c.motion.airborne() || w.getRemainingAir()<100 || !(c.app.cfg.swimSpeed>0) ||
                ShoreApproach.water(center) && !at(c,center) || Vitals.of(c).exposure>=.77 ||
                Pack.role(p,c.ownerId).wading.high(t))return false;
        if(t<next) {
            if(!moving)return false;
            hop(c,here,nav);
            active=t;
            return true;
        }
        next=t+4;
        moving=false;
        if(c.resolve.holds(c,t) && !w.isInWater() || !c.app.reservePath())return false;
        var route=nav.findPath(center);
        if(route==null || way(c,p,here,route)!=Way.WET || !route.canReachFinalPoint() && !foot(c,here,route,center))return false;
        double pace=Math.min(Pace.WALK,c.app.cfg.chaseSpeed)*(w.isInWater()?c.app.cfg.swimSpeed:1);
        if(!nav.moveTo(route,Math.min(Pace.WALK,pace)))return false;
        s.stride.reset();s.precision.fine.clearGuide();
        s.goal=null;s.controlling=true;s.flank=s.avoiding=false;s.next=0;
        hop(c,here,nav);
        active=t;
        moving=true;
        return true;
    }
}
