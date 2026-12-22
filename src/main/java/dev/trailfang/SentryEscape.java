package dev.trailfang;

import java.util.EnumSet;
import com.destroystokyo.paper.entity.ai.*;
import org.bukkit.*;
import org.bukkit.entity.Wolf;

/** An absent owner's sit goal can claim MOVE again after a cancelled
 * sit animation. Let the existing tracker use its existing escape point
 * while that specific interruption is blocking a ground escape. */
final class SentryEscape extends WolfGoal {
    private final Companion pet;
    private Location route;
    private final GoalKey<Wolf> key;
    private static GoalKey<Wolf> key(Companion c){
        return GoalKey.of(Wolf.class,new NamespacedKey(c.app,"sentry_escape"));
    }
    private SentryEscape(Companion c){super(c);pet=c;key=key(c);}
    static void install(MobGoals goals,Companion c){goals.addGoal(c.wolf,1,new SentryEscape(c));}
    static void remove(MobGoals goals,Companion c){goals.removeGoal(c.wolf,key(c));}
    public GoalKey<Wolf> getKey(){return key;}
    public EnumSet<GoalType> getTypes(){return EnumSet.of(GoalType.MOVE,GoalType.LOOK,GoalType.JUMP);}
    static boolean recent(long now,long blocked){return blocked>=0 && now>=blocked && now-blocked<=5;}
    private boolean allowed(){
        var c=pet;
        if(c.escape==null || c.sitHome==null || c.retreating || c.returningHome ||
                c.returningToOwner || c.transferring || c.restricted || c.emergencyRescue ||
                c.diving.active || c.urgent || c.app.syncingPack || c.app.time<c.recallUntil || !c.free())return false;
        Wolf w=c.wolf;
        if(w.isInWater() || w.isInLava() || w.getFireTicks()>0 || w.getTarget()!=null ||
                !w.isAdult() || !w.isTamed() || !c.ownerId.equals(w.getOwnerUniqueId()) ||
                w.getWorld()!=c.sitHome.getWorld() || w.getWorld()!=c.escape.getWorld())return false;
        var owner=Bukkit.getPlayer(c.ownerId);
        return owner==null || owner.getWorld()!=w.getWorld();
    }
    private boolean blast(){
        if(!pet.motion.persistentDanger)return false;
        var at=pet.wolf.getLocation();
        return Hazards.explosiveThreat(pet.app.hazards.scan(at),Hazards.body(at))!=null;
    }
    boolean canStart(){
        var c=pet;
        if(c.escape==null || c.sitHome==null || !c.motion.persistentDanger)return false;
        var s=Pack.data.get(c);
        if(s==null || !recent(c.app.time,s.seatBlocked) || !allowed() || !c.wolf.isOnGround() ||
                c.motion.airborne() || c.wolf.getPathfinder().hasPath())return false;
        return blast();
    }
    void begin(){route=pet.escape;}
    // A short follow-through for the same exit belongs to Motion. A different
    // destination must itself be part of an ongoing explosive threat.
    boolean canContinue(){
        return allowed() && (route==pet.escape || blast());
    }
    void run(){
        if(!canContinue())return;
        route=pet.escape;
        pet.goal.tick();
    }
    void end(){route=null;pet.goal.stop();}
}
