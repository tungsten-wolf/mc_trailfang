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
    static int range(boolean shot,boolean current,double gapSq){
        return (shot?70:40)+(current && gapSq<=64?40:0);
    }
    static int base(Entity e){return range(e instanceof Player && RangedThreat.shots.contains(e.getUniqueId()),false,0);}
    static RecentShots shots(){return (RecentShots)RangedThreat.shots;}
    static void afterTick(TrailFang app){shots().observePacks(app);}
    static boolean chasing(Companion c,Player p){
        return c.wolf.getTarget()==p && c.wolf.getWorld()==p.getWorld() && c.free()
            && !c.returningHome && !c.returningToOwner && !c.retreating && c.escape==null
            && p.isValid() && !p.isDead();
    }
    static boolean ranged(Player p,Companion c){
        return shots().active(p.getUniqueId(),c.ownerId) || PvpTactics.holdingRanged(p);
    }
    static boolean close(Companion c,Player p){
        Player owner=c.sitHome==null?c.owner():null;
        if(owner!=null && owner.getWorld()==p.getWorld())
            return Cohesion.close(c,owner,p);
        Location at=p.getLocation();
        for(Companion member:c.app.pets.values())
            if((c.sitHome==null)==(member.sitHome==null) && c.ownerId.equals(member.ownerId) && chasing(member,p)
                    && member.wolf.getLocation().distanceSquared(at)<=64)return true;
        return false;
    }
    static int limit(Companion c,LivingEntity e){
        if(c.sitHome!=null && PvpManeuvers.state(c).returning && Objects.equals(PvpManeuvers.state(c).home,c.sitHome))return 0;
        if(!(e instanceof Player))return 40;
        Player p=(Player)e;
        return range(shots().active(p.getUniqueId(),c.ownerId),close(c,p),0);
    }
    static int allowed(int normal,LivingEntity e,Companion c){return e instanceof Player?limit(c,e):normal;}
    static double group(Player p,List<Companion> group){
        int max=0;
        for(Companion c:group)if(c.sitHome==null)return limit(c,p);else max=Math.max(max,limit(c,p));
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
    static Player sentry(Companion c,Location home){
        PvpManeuvers s=PvpManeuvers.state(c);
        if(!Objects.equals(s.home,home)){s.home=home.clone();s.returning=false;}
        Location here=c.wolf.getLocation();
        if(here.getWorld()!=home.getWorld())return null;
        double dist=here.distanceSquared(home);
        if(s.returning){
            if(dist<=.7225)s.returning=false;
            c.sitAlertUntil=0;return null;
        }
        Player best=null;double bestGap=Double.NEGATIVE_INFINITY;
        for(UUID id:c.grudge.foes){
            Player p=Bukkit.getPlayer(id);
            if(p==null||!p.isOnline()||p.isDead()||p.getWorld()!=home.getWorld()||id.equals(c.ownerId)
                    ||p.getGameMode()==GameMode.CREATIVE||p.getGameMode()==GameMode.SPECTATOR
                    ||c.wolf.isAlliedTo(p)||!CombatRules.pvpAllowed(p.getWorld()))continue;
            double r=limit(c,p);
            if(dist>r*r || home.distanceSquared(p.getLocation())>r*r || !Cohesion.posts(c,p,home))continue;
            double gap=here.distanceSquared(p.getLocation());
            gap=Pack.score(c,p,Math.sqrt(gap));
            if(gap>bestGap){bestGap=gap;best=p;}
        }
        if(best==null && !Reputation.intervening(c) && !RestingPost.walking(c)){
            c.sitAlertUntil=0;
            if(dist>1600){s.returning=true;c.wolf.getPathfinder().stopPathfinding();}
        }
        return best;
    }
    // Keep fire observation, route distance-only recalls through Companion.reason and RecallClock.
    static boolean observe(Companion c){if(c.fireResponse!=null)c.fireResponse.observe();return false;}
}
