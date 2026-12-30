package dev.trailfang;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.Vector;

/** Bounded, short-term experience, shared on the main thread. Never stores
 * entities or gives permission to move. A suggestion needs a fresh body sweep. */
final class Trail implements Listener {
    private final TrailFang app;
    Trail(TrailFang app) {this.app=app;}
    private record Scope(UUID owner,UUID world,UUID target,boolean sentry) {}
    private record Trace(UUID wolf,Location start,List<Location> steps,long time) {}
    private record Warning(Location at,long stamp,int weight,long until) {}
    private static final class Book {
        final Deque<Trace> traces=new ArrayDeque<>();
        final Deque<Warning> warnings=new ArrayDeque<>();
        long touched;
    }
    private static final class Store {
        final Map<Scope,Book> books=new LinkedHashMap<>(16,.75f,true);
        long tick=-1;
        int searches;
    }
    private static final Map<Settings,Store> stores=new WeakHashMap<>();
    private static Store store(Companion c) {
        return stores.computeIfAbsent(c.app.cfg,k->new Store());
    }
    static UUID task(Companion c) {
        var target=c.wolf.getTarget();
        return target==null?null:target.getUniqueId();
    }
    private static Book book(Companion c,boolean write) {
        Store store=stores.get(c.app.cfg);
        if(store==null) {
            if(!write)return null;
            store=store(c);
        }
        if(store.books.isEmpty() && !write)return null;
        Scope scope=new Scope(c.ownerId,c.wolf.getWorld().getUID(),task(c),c.sitHome!=null);
        Book b=store.books.get(scope);
        if(b!=null && (b.touched>c.app.time || c.app.time-b.touched>100)) {
            store.books.remove(scope);
            b=null;
        }
        if(b==null && write) {
            if(store.books.size()>=128)store.books.remove(store.books.keySet().iterator().next());
            store.books.put(scope,b=new Book());
        }
        if(write)b.touched=c.app.time;
        return b;
    }

    // Cap expensive geometric searches separately from Paper findPath calls.
    static boolean budget(Companion c) {
        Store s=store(c);
        if(c.app.time!=s.tick) {s.tick=c.app.time;s.searches=0;}
        if(s.searches>=2 || c.app.cfg.pathBudget<=0)return false;
        s.searches++;
        return true;
    }

    static void crossed(Companion c,Location start,List<Location> steps) {
        if(steps.size()<2 || steps.size()>9 || start.getWorld()!=c.wolf.getWorld() ||
                c.transferring || !c.wolf.isOnGround() || c.wolf.isInWater() ||
                c.wolf.getLocation().distanceSquared(steps.getLast())>.11 ||
                c.wolf.getFireTicks()>0 || Pack.state(c).vitals.freshHit(c.app.time))return;
        Book b=book(c,true);
        b.traces.removeIf(r->c.app.time-r.time>100 || r.start.distanceSquared(start)<.25 &&
                steps.getLast().distanceSquared(r.steps.getLast())<.36);
        if(b.traces.size()>=12)b.traces.removeLast();
        b.traces.addFirst(new Trace(c.wolf.getUniqueId(),start.clone(),List.copyOf(steps),c.app.time));
    }

    static List<Location> recall(Companion c,Location from,Location end) {
        Book b=book(c,false);
        if(b==null)return null;
        int tries=0;
        for(Trace r:b.traces) {
            if(c.app.time-r.time>100 || r.wolf.equals(c.wolf.getUniqueId()) ||
                    r.start.getWorld()!=from.getWorld() || r.start.distanceSquared(from)>.81 ||
                    r.steps.getLast().distance(end)>=from.distance(end)-.15)continue;
            if(++tries>2)break;
            Location prev=from;
            boolean safe=true;
            for(Location a:r.steps) {
                Location actual=Bypass.walk(c,prev,a);
                if(actual==null || actual.distanceSquared(a)>.008 || penalty(c,a)>0) {safe=false;break;}
                prev=a;
            }
            if(safe)return r.steps;
        }
        return null;
    }

    // Include the actual shape, since a door can turn without a material change.
    private static long stamp(Location at) {
        long hash=1;
        for(int y=-1;y<=1;y++) {
            Block b=at.clone().add(0,y,0).getBlock();
            hash=31*hash+b.getType().ordinal();
            for(var box:b.getCollisionShape().getBoundingBoxes())hash=31*hash+box.hashCode();
        }
        return hash;
    }

    static void warn(Companion c,Location at,boolean danger) {
        if(at==null || at.getWorld()!=c.wolf.getWorld() || !Traversal.loaded(at) || c.transferring)return;
        Book b=book(c,true);
        long now=c.app.time,stamp=stamp(at);
        int value=danger?4:1;
        for(var it=b.warnings.iterator();it.hasNext();) {
            Warning w=it.next();
            if(now>=w.until)it.remove();
            else if(w.at.distanceSquared(at)<.56) {
                if(stamp==w.stamp)value=Math.min(4,value+w.weight);
                it.remove();
            }
        }
        if(b.warnings.size()>=12)b.warnings.removeLast();
        b.warnings.addFirst(new Warning(at.clone(),stamp,value,now+(danger?96:54)));
    }
    static double penalty(Companion c,Location at) {
        Book b=book(c,false);
        if(b==null)return 0;
        double worst=0;
        for(var it=b.warnings.iterator();it.hasNext();) {
            Warning w=it.next();
            if(c.app.time>=w.until) {it.remove();continue;}
            if(w.at.getWorld()!=at.getWorld() || at.distanceSquared(w.at)>1.20)continue;
            if(!Traversal.loaded(w.at) || stamp(w.at)!=w.stamp) {it.remove();continue;}
            worst=Math.max(worst,w.weight>=4?6:w.weight>=2?3:.8);
        }
        return worst;
    }
    static double cost(Companion c,com.destroystokyo.paper.entity.Pathfinder.PathResult route) {
        Book b=book(c,false);
        if(b==null || b.warnings.isEmpty())return 0;
        Location last=c.wolf.getLocation();
        double cost=0;
        int start=Math.max(0,route.getNextPointIndex());
        var points=PathNodes.steps(c,route);
        for(int i=start;i<Math.min(start+8,points.size());i++) {
            Location next=points.get(i);
            if(next.getWorld()!=last.getWorld())return Double.POSITIVE_INFINITY;
            double length=last.distance(next);
            if(length>.1) {
                Vector move=next.toVector().subtract(last.toVector()).multiply(1/length);
                for(double d=.85;d<Math.min(length,8);d+=1)
                    cost=Math.max(cost,penalty(c,last.clone().add(move.clone().multiply(d))));
                cost=Math.max(cost,penalty(c,next));
            }
            last=next;
        }
        return cost;
    }

    // Do not confuse sword hits, poison, or arrows with a hazardous surface.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damaged(EntityDamageEvent e) {
        if(e.getFinalDamage()<=0)return;
        Companion c=app.pets.get(e.getEntity().getUniqueId());
        if(c==null || c.wolf!=e.getEntity())return;
        if (e.getDamageSource().getDamageType()==org.bukkit.damage.DamageType.HOT_FLOOR
                && c.wolf.getTarget() instanceof org.bukkit.entity.Player p && c.grudge.foes.contains(p.getUniqueId()))
            Pack.role(p,c.ownerId).line.paid(c,p);
        if (c.goal!=null) c.goal.crossing.damaged(e);
        if (c.trek!=null && (e.getCause()==EntityDamageEvent.DamageCause.FIRE || e.getCause()==EntityDamageEvent.DamageCause.LAVA))
            c.trek.struck(c.wolf.getLocation(),app.time);
        switch(e.getCause()) {
            case FALL, CONTACT, HOT_FLOOR, LAVA, FIRE, FREEZE, SUFFOCATION -> warn(c,c.wolf.getLocation(),true);
            default -> { }
        }
    }
}
