package lab;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;

// The other side of a duel: the player owns the wolves and someone comes for
// the player. The attackers join and leave like anyone else on the server.
final class GuardLabRaid {
    private static final List<String> NAMES=List.of("Raider","Raider2","Raider3");
    private final Player owner;
    private final Random rng=new Random();
    private final boolean gems;
    private final GuardLabSite site;
    /** The tick from which they are on their way. A scene can hold them back until the player is ready. */
    int from;
    /** One way of fighting for all of them, or null for any. */
    GuardLabRaider.Style style;
    private final int[] arrivals;
    private final List<GuardLabRaider> raiders=new ArrayList<>();
    int struck,bites,hits;
    GuardLabRaid(Player owner,int count,boolean gems,GuardLabSite site){
        this.owner=owner;
        this.gems=gems;
        this.site=site;
        arrivals=new int[count];
        // Long enough to look around, not long enough to know when.
        for(int i=0,at=60+rng.nextInt(120);i<count;i++,at+=10+rng.nextInt(50))arrivals[i]=at;
    }
    void tick(int now,Collection<Wolf> pack) throws ReflectiveOperationException {
        if(raiders.size()<arrivals.length && now-from>=arrivals[raiders.size()])
            raiders.add(new GuardLabRaider(NAMES.get(raiders.size()),entrance(),owner,rng,gems,this::anywhere,style));
        for(var r:raiders){
            if(r.gone>0 && --r.gone==0)r.body.leave();
            if(r.gone>=0)continue;
            // Nobody comes back from below the arena.
            if(!r.player.isDead() && r.player.getY()<(site!=null?site.base():GuardLab.BASE_Y))r.player.setHealth(0);
            if(r.player.isDead())r.gone=20;
            else r.tick(pack);
        }
    }
    // Dry ground somewhere in the arena, or null for a poor pick.
    private Location anywhere(){
        var world=owner.getWorld();
        if(site!=null){
            int far=site.rim()-3,x=rng.nextInt(2*far+1)-far,z=rng.nextInt(2*far+1)-far;
            var at=site.stand(x,z);
            return site.dry(x,z) && GuardLabRoute.stands(world,at.getBlockX(),at.getBlockY(),at.getBlockZ())?at:null;
        }
        int x=rng.nextInt(39)-19,z=rng.nextInt(25)-19;
        for(int y=83;y>=80;y--)if(GuardLabRoute.stands(world,x,y,z))return new Location(world,x+.5,y,z+.5);
        return null;
    }
    private Location entrance(){
        var from=owner.getLocation();
        Location best=null;
        for(int i=0;i<200 && (best==null || best.distance(from)<16);i++){
            var at=anywhere();
            if(at!=null && (best==null || at.distance(from)>best.distance(from)))best=at;
        }
        if(best==null)throw new IllegalStateException("No dry ground for a raider");
        return best.setDirection(from.toVector().subtract(best.toVector()).setY(0));
    }
    GuardLabRaider of(Entity e){
        for(var r:raiders)if(r.player==e)return r;
        return null;
    }
    String id(Entity e){
        for(int i=0;i<raiders.size();i++)if(raiders.get(i).player==e)return "R"+(i+1);
        return null;
    }
    void damage(EntityDamageEvent e,Entity source,Collection<Wolf> pack){
        var by=of(source);
        var hurt=of(e.getEntity());
        if(by!=null && e.getEntity()==owner && GuardLab.melee(e.getCause(),e.getFinalDamage(),true)){struck++;by.landed();}
        if(hurt!=null && source==owner && GuardLab.melee(e.getCause(),e.getFinalDamage(),true))hits++;
        if(hurt!=null && source instanceof Wolf w && pack.contains(w) && GuardLab.melee(e.getCause(),e.getFinalDamage(),false)){
            bites++;
            hurt.bitten(w);
        }
    }
    List<GuardLabRaider> standing(){return raiders.stream().filter(r->r.gone<0).toList();}
    int left(){return arrivals.length-(int)raiders.stream().filter(r->r.gone>=0).count();}
    boolean over(){return raiders.size()==arrivals.length && raiders.stream().allMatch(r->r.gone==0);}
    String health(){
        if(raiders.isEmpty())return "아직 안 보임";
        var s=new StringJoiner(" / ");
        for(var r:raiders)s.add(r.gone>=0?"쓰러짐":String.valueOf((int)Math.ceil(r.player.getHealth())));
        return s.toString();
    }
    String styles(){
        var s=new StringJoiner(" · ");
        for(var r:raiders)s.add(r.player.getName()+" "+r.style.label);
        return s.toString();
    }
    void close(){
        for(var r:raiders)if(r.gone!=0)try{r.gone=0;r.body.leave();}
        catch(ReflectiveOperationException | RuntimeException e){Bukkit.getLogger().log(java.util.logging.Level.WARNING,"Raider did not leave",e);}
    }
}
