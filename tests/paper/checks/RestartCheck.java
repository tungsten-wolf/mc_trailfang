package probe;

import static probe.TrailChecks.*;
import java.nio.file.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;

/** Save a real roster with the older plugin, then use it across two cold
 * starts. The identity file stays in the disposable instance. */
final class RestartCheck implements TrailChecks.Scenario {
    static final int OWNERS=6, SIZE=12;
    final TrailChecks lab;
    final World main,nether;
    final boolean seed,disabled;
    final Fake[] team=new Fake[OWNERS];
    final Map<UUID,Seat> pets=new LinkedHashMap<>();
    final Set<UUID> offered=new HashSet<>();
    final Map<UUID,Integer> moves=new HashMap<>(),arrived=new HashMap<>();
    final List<String> ids=new ArrayList<>();
    final Path catalogue=Path.of("archive-test.ids");
    int begin,peak,idle;
    final int holdTicks=Integer.getInteger("checks.hold",0);
    final Object holder=new Object();
    // Consume the same bounded API as real patrols. Use two existing,
    // distinct home chunks. No wolves are moved or kept loaded here.
    void occupy()throws Exception{
        Object service=field(field(app(),"wild"),"chunks");
        for(int i=0;i<2;i++){
            Object site=call(service,"region",team[i].bukkit.getLocation());
            if(!(boolean)call(service,"hold",holder,site))throw new AssertionError("ticket unavailable");
        }
        if(tickets()!=2)throw new AssertionError("expected two shared tickets");
    }
    void release()throws Exception{
        if(tickets()!=2||!moves.isEmpty())throw new AssertionError("did not respect occupied budget");
        call(field(field(app(),"wild"),"chunks"),"release",holder);
        if(tickets()!=0)throw new AssertionError("release");
        lab.getLogger().info("CHECKS_FREED "+holdTicks);
    }
    Object roster;
    record Seat(int group,int slot) {
        int index(){return group*SIZE+slot;}
        String name(){return "Pet"+index();}
        boolean deep(){return (slot&1)!=0;}
        // Each owner has two rows of four seats and four more seats
        // sharing chunks across owners. Teams start at different homes.
        int x(){return 520+48*(slot<8?group*2+slot%2:12+slot%2)+(slot<8?slot/2:group%3)*2-2;}
        int z(){return 536+(slot<8?0:group/3*5+slot/2%2*2);}
    }
    RestartCheck(TrailChecks lab){
        this.lab=lab;
        main=lab.world;
        nether=Bukkit.getWorlds().stream().filter(w->w.getEnvironment()==World.Environment.NETHER)
                .findFirst().orElseThrow();
        seed=lab.mode.equals("archive");
        disabled=lab.mode.equals("disabled");
        for(World w:Bukkit.getWorlds()){
            w.setGameRule(GameRules.SPAWN_MOBS,false);
            w.setAutoSave(true);
        }
        lab.table.println("group,slot,nether,button,attempts,arrived,elapsed,owner,name,armor,standing,following,maxTickets,tickets");
    }
    int home(int i){return 2+24*i;}
    Location source(Seat row){
        return new Location(row.deep()?nether:main,row.x()+.5,70,row.z()+.5);
    }
    void make(Seat row){
        World w=source(row).getWorld();
        source(row).getChunk().addPluginChunkTicket(lab);
        int x=row.x(),z=row.z();
        for(int h=70;h<=72;h++)floor(w,x-1,x+1,h,z-1,z+1,Material.AIR);
        floor(w,x-1,x+1,69,z-1,z+1,Material.STONE);
        Wolf pet=lab.wolf(team[row.group].bukkit,source(row),true);
        pet.customName(Component.text(row.name()));
        ItemStack item=ItemStack.of(Material.WOLF_ARMOR);
        item.editMeta(Damageable.class,m->m.setDamage(row.slot+1));
        pet.getEquipment().setItem(EquipmentSlot.BODY,item,true);
        pets.put(pet.getUniqueId(),row);
        ids.add(pet.getUniqueId().toString());
    }
    Map<?,?> index()throws Exception{return (Map<?,?>)field(roster,"index");}
    int tickets(){
        int n=0;
        for(World w:Bukkit.getWorlds())
            n+=w.getPluginChunkTickets().getOrDefault(Bukkit.getPluginManager().getPlugin("TrailFang"),List.of()).size();
        return n;
    }
    boolean busy()throws Exception{
        return !((Map<?,?>)field(field(roster,"seats"),"requests")).isEmpty();
    }
    void read(int group,Component c){
        var click=c.clickEvent();
        if(click!=null && click.action()==ClickEvent.Action.RUN_COMMAND){
            for(var entry:pets.entrySet())if(click.equals(ClickEvent.runCommand("/tf wolves call "+entry.getKey()))){
                if(entry.getValue().group!=group || !offered.add(entry.getKey()))throw new AssertionError("button");
            }
        }
        for(Component child:c.children())read(group,child);
    }
    void command(int group,String command){
        Fake p=team[group];
        if(!Bukkit.dispatchCommand(p.bukkit,"tf "+command))throw new AssertionError(command);
        p.drain();
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void moved(EntityTeleportEvent e){
        UUID id=e.getEntity().getUniqueId();
        if(!pets.containsKey(id))return;
        moves.merge(id,1,Integer::sum);
        arrived.putIfAbsent(id,lab.tick);
    }
    void untouched()throws Exception{
        for(UUID id:pets.keySet()){
            Object entry=index().get(id);
            if(entry==null || (boolean)call(entry,"follows") || Bukkit.getEntity(id)!=null)
                throw new AssertionError("not a dormant original "+pets.get(id));
        }
        if(!moves.isEmpty() || busy() || tickets()!=0)throw new AssertionError("moved prematurely");
    }
    void confirm()throws Exception{
        int tickets=tickets();
        if(tickets!=0||busy()||peak>2)throw new AssertionError("ticket budget "+peak+"/"+tickets);
        for(var item:pets.entrySet()){
            UUID id=item.getKey();
            Seat s=item.getValue();
            Wolf w=(Wolf)Bukkit.getEntity(id);
            boolean arrivedHere=w!=null && w.isValid() && w.getWorld()==main
                    && w.getLocation().distance(team[s.group].bukkit.getLocation())<12;
            boolean owner=w!=null&&team[s.group].bukkit.getUniqueId().equals(w.getOwnerUniqueId());
            boolean named=w!=null&&w.customName()!=null&&s.name().equals(PlainTextComponentSerializer.plainText().serialize(w.customName()));
            ItemStack armor=w==null?null:w.getEquipment().getItem(EquipmentSlot.BODY);
            boolean worn=armor!=null&&armor.getType()==Material.WOLF_ARMOR
                && armor.getItemMeta() instanceof Damageable d && d.getDamage()==s.slot+1;
            boolean standing=w!=null&&!w.isSitting();
            boolean follows=index().get(id)!=null&&(boolean)call(index().get(id),"follows");
            int attempts=moves.getOrDefault(id,0);
            lab.table.println(s.group+","+s.slot+","+s.deep()+","+offered.contains(id)+","+attempts+","+arrivedHere+","
                +(arrived.getOrDefault(id,begin)-begin)+","+owner+","+named+","+worn+","+standing+","+follows+","+peak+","+tickets);
            if(holdTicks>0 && attempts==0){
                // The old queue can expire before it ever requests this chunk.
                // Keep that observation; a skipped order may not wake the wolf.
                if(!offered.contains(id)||arrivedHere||standing||follows)throw new AssertionError("lost seat "+s);
                continue;
            }
            if(!offered.contains(id)||attempts!=1||!arrivedHere||!owner||!named||!worn||!standing||!follows)
                throw new AssertionError("returned "+s+" "+offered.contains(id)+" "+attempts+" "+arrivedHere+
                    " "+owner+" "+named+" "+worn+" "+standing+" "+follows);
        }
    }

    public boolean play(int t)throws Exception{
        if(t==1){
            roster=field(app(),"roster");
            if(!seed){
                Object cfg=field(app(),"cfg");
                if((int)field(cfg,"wildChunks")!=(disabled?0:2))throw new AssertionError("ticket configuration");
                ids.addAll(Files.readAllLines(catalogue));
                if(ids.size()!=OWNERS*SIZE)throw new AssertionError("manifest");
                for(int i=0;i<ids.size();i++)pets.put(UUID.fromString(ids.get(i)),new Seat(i/SIZE,i%SIZE));
                if(pets.size()!=ids.size())throw new AssertionError("duplicate");
                untouched();
            }
            for(int i=0;i<OWNERS;i++){
                floor(main,home(i)-10,home(i)+10,69,-10,10,Material.STONE);
                team[i]=new Fake(new UUID(221,i+11),"Herd"+i,main,home(i)+.5,70,.5);
                if(team[i].bukkit.isOp())throw new AssertionError("operator");
            }
        }
        for(Fake actor:team)actor.tick();
        if(seed){
            int i=t-12;
            if(i>=0 && i<OWNERS*SIZE)make(new Seat(i/SIZE,i%SIZE));
            if(i<OWNERS*SIZE+30)return false;
            for(UUID id:pets.keySet()){
                Wolf w=(Wolf)Bukkit.getEntity(id);
                if(w==null||!w.isSitting()||!w.isValid()||!index().containsKey(id))throw new AssertionError("missing seed "+pets.get(id));
            }
            Files.write(catalogue,ids);
            for(World w:Bukkit.getWorlds())w.save();
            return true;
        }
        peak=Math.max(peak,tickets());
        if(t==24){
            untouched();
            for(int i=0;i<OWNERS;i++){
                team[i].read.clear();
                command(i,"recall");
            }
        }
        if(t==32){
            untouched();
            // System chat can be queued until the connection's end-of-tick flush.
            for(int i=0;i<OWNERS;i++){
                if(team[i].read.size()<SIZE)throw new AssertionError("missing chat "+i+" "+team[i].read.size());
                for(Component msg:team[i].read)read(i,msg);
            }
            if(offered.size()!=(disabled?0:pets.size()))throw new AssertionError("buttons "+offered.size());
            begin=t;
            if(!disabled && holdTicks>0)occupy();
            for(int i=0;i<OWNERS;i++)command(i,"recall all");
            // A second command cannot replace or duplicate the original queue.
            command(0,"recall all");
            if(disabled==busy())throw new AssertionError("wrong activation");
        }
        if(t<55)return false;
        if(disabled){
            untouched();
            if(peak!=0)throw new AssertionError("disabled but loaded");
            return true;
        }
        if(holdTicks>0 && t<begin+holdTicks)return false;
        if(holdTicks>0 && t==begin+holdTicks){
            if(holdTicks==660 && busy())throw new AssertionError("queue did not stop after ticket timeout");
            release();
            if(holdTicks==660){
                for(int i=0;i<OWNERS;i++)command(i,"recall all");
                if(!busy())throw new AssertionError("could not request the original seats again");
                lab.getLogger().info("CHECKS_RETRIED "+holdTicks);
            }
        }
        if(t>3500)throw new AssertionError("stalled "+moves.size());
        if(busy())return false;
        if(idle==0)idle=t;
        if(t-idle<15)return false;
        confirm();
        return true;
    }
}
