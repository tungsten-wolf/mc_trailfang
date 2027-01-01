package dev.trailfang;
import java.util.*;
import java.util.function.LongSupplier;
import org.bukkit.*;
import org.bukkit.entity.*;
final class RecentShots extends AbstractSet<UUID> {
    private final Map<UUID,Long> last=new HashMap<>();
    private final Map<UUID,Set<UUID>> finished=new HashMap<>();
    private Map<UUID,Set<UUID>> engaged=new HashMap<>();
    private final LongSupplier time;
    boolean active(UUID id,UUID owner){
        return contains(id) && !finished.getOrDefault(id,Set.of()).contains(owner);
    }
    void update(Map<UUID,Set<UUID>> now){
        for(var entry:engaged.entrySet()){
            UUID foe=entry.getKey();
            if(!contains(foe))continue;
            for(UUID owner:entry.getValue())if(!now.getOrDefault(foe,Set.of()).contains(owner))
                finished.computeIfAbsent(foe,k->new HashSet<>()).add(owner);
        }
        engaged=now;
    }
    void observePacks(TrailFang app){
        if(last.isEmpty() && engaged.isEmpty())return;
        Map<UUID,Set<UUID>> now=new HashMap<>();
        for(Companion c:app.pets.values()){
            if(c.wolf.getTarget() instanceof Player p && PursuitPolicy.chasing(c,p) && active(p.getUniqueId(),c.ownerId))
                now.computeIfAbsent(p.getUniqueId(),k->new HashSet<>()).add(c.ownerId);
        }
        update(now);
    }
    RecentShots(){this(System::nanoTime);}
    RecentShots(LongSupplier time){this.time=time;}
    public boolean add(UUID id){finished.remove(id);return last.put(id,time.getAsLong())==null;}
    public boolean remove(Object id){finished.remove(id);engaged.remove(id);return last.remove(id)!=null;}
    public boolean contains(Object id){
        Long t=last.get(id);
        if(t==null)return false;
        if(time.getAsLong()-t<60_000_000_000L)return true;
        finished.remove(id);last.remove(id);return false;
    }
    public Iterator<UUID> iterator(){purge();return last.keySet().iterator();}
    private void purge(){long n=time.getAsLong();last.values().removeIf(v->n-v>=60_000_000_000L);finished.keySet().retainAll(last.keySet());}
    public int size(){purge();return last.size();}
    public boolean isEmpty(){purge();return last.isEmpty();}
}
final class PursuitPolicy {
    static final int DEFAULT=64;
    /** combat.player-chase-distance. */
    static volatile int reach=DEFAULT;
    /** Someone who comes this much closer than the limit is worth turning round for on the way home. */
    static final int SLACK=8;
    // One limit for the whole pack, whoever is close behind the opponent. Whether all guards use
    // it to the full is up to Lure.
    static int range(boolean shot){
        return shot?reach*3/2:reach;
    }
    static int base(Entity e){return range(e instanceof Player && RangedThreat.shots.contains(e.getUniqueId()));}
    static RecentShots shots(){return (RecentShots)RangedThreat.shots;}
    static void afterTick(TrailFang app){shots().observePacks(app);Lure.afterTick(app);}
    static boolean chasing(Companion c,Player p){
        return c.wolf.getTarget()==p && c.wolf.getWorld()==p.getWorld() && c.free()
            && !c.returningHome && !c.returningToOwner && !c.retreating && c.escape==null
            && p.isValid() && !p.isDead();
    }
    static boolean ranged(Player p,Companion c){
        return shots().active(p.getUniqueId(),c.ownerId) || PvpTactics.holdingRanged(p);
    }
    static int limit(Companion c,LivingEntity e){
        if(c.sitHome!=null && PvpManeuvers.state(c).returning && Objects.equals(PvpManeuvers.state(c).home,c.sitHome))return 0;
        int full=full(c,e);
        // Someone who shoots from farther away would be safe from a wolf that stays.
        return full>Rations.CHASE && e instanceof Player p && !shots().active(p.getUniqueId(),c.ownerId) && Rations.careful(c)?Rations.CHASE:full;
    }
    /** The limit of a wolf that is not on its way home. */
    private static int full(Companion c,LivingEntity e){
        if(!(e instanceof Player))return 40;
        Player p=(Player)e;
        int dispatch=GuardPatrol.range(c,p);
        if(dispatch>0)return dispatch;
        if(c.patrol!=null && c.patrol.home && c.patrol.foe.equals(p.getUniqueId()))
            return Math.min(Lure.STAY,reach);
        if(Lure.stays(c,p))return Math.min(Lure.STAY,reach);
        return range(shots().active(p.getUniqueId(),c.ownerId));
    }
    static int allowed(int normal,LivingEntity e,Companion c){
        if(e instanceof Player)return limit(c,e);
        return CombatRules.trial(e)?CombatRules.trialRange(normal):normal;
    }
    static double group(Player p,List<Companion> group){
        int max=0;
        for(Companion c:group)max=Math.max(max,limit(c,p));
        return max;
    }
    static void collect(Set<LivingEntity> out,List<Companion> pack,Location origin){
        for(Companion c:pack)for(UUID id:c.grudge.foes){
            Player p=Bukkit.getPlayer(id);
            if(p==null || out.contains(p) || p.getWorld()!=origin.getWorld())continue;
            int r=limit(c,p);
            if(origin.distanceSquared(p.getLocation())<=r*r)out.add(p);
        }
    }
    private static boolean opponent(Companion c,Player p,Location home){
        return p!=null && p.isOnline() && !p.isDead() && p.getWorld()==home.getWorld() && !p.getUniqueId().equals(c.ownerId)
            && p.getGameMode()!=GameMode.CREATIVE && p.getGameMode()!=GameMode.SPECTATOR
            && !c.wolf.isAlliedTo(p) && CombatRules.pvpAllowed(p.getWorld());
    }
    // A guard that had gone too far used to ignore everybody until it sat again, even someone at its heels.
    private static boolean comesBack(Companion c,Location home,double dist){
        for(UUID id:c.grudge.foes){
            Player p=Bukkit.getPlayer(id);
            if(!opponent(c,p,home))continue;
            double r=full(c,p)-SLACK;
            if(dist<=r*r && home.distanceSquared(p.getLocation())<=r*r)return true;
        }
        return false;
    }
    static Player sentry(Companion c,Location home){
        PvpManeuvers s=PvpManeuvers.state(c);
        if(!Objects.equals(s.home,home)){s.home=home.clone();s.returning=false;}
        Location here=c.wolf.getLocation();
        if(here.getWorld()!=home.getWorld())return null;
        double dist=here.distanceSquared(home);
        if(s.returning){
            if(dist<=.7225 || comesBack(c,home,dist))s.returning=false;
            if(s.returning || dist<=.7225){c.sitAlertUntil=0;return null;}
        }
        Player best=null;double bestGap=Double.NEGATIVE_INFINITY;
        List<Player> legal=new ArrayList<>();
        for(UUID id:c.grudge.foes){
            Player p=Bukkit.getPlayer(id);
            if(!opponent(c,p,home))continue;
            if(GuardPatrol.remote(c,p,here))continue;
            double r=limit(c,p);
            if(dist>r*r || home.distanceSquared(p.getLocation())>r*r || !Cohesion.posts(c,p,home))continue;
            legal.add(p);
            double gap=here.distanceSquared(p.getLocation());
            gap=Pack.score(c,p,Math.sqrt(gap));
            if(gap>bestGap){bestGap=gap;best=p;}
        }
        best=Squad.choose(c,legal,best);
        if(best==null && c.patrol!=null && c.patrol.waypoint!=null){
            c.sitAlertUntil=Math.max(c.sitAlertUntil,c.app.time+2);
            return null;
        }
        if(best==null && c.errand==null && !Reputation.intervening(c) && !RestingPost.walking(c)){
            c.sitAlertUntil=0;
            int far=range(false);
            if(dist>far*far){s.returning=true;c.wolf.getPathfinder().stopPathfinding();}
        }
        return best;
    }
    // Keep fire observation, route distance-only recalls through Companion.reason and RecallClock.
    static boolean observe(Companion c){if(c.fireResponse!=null)c.fireResponse.observe();return false;}
}
