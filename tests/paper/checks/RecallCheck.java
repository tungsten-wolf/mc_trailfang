package probe;

import static probe.TrailChecks.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;

/** Unload actual tamed wolves. No fake roster rows or direct calls to the
 * recall implementation. Check the same UUID and its worn item on arrival. */
final class RecallCheck implements TrailChecks.Scenario {
    private final TrailChecks lab;
    private final World main;
    private Fake master,guest;
    private enum Test { LOCAL, OTHER, CANCEL, NOGROUND, SINGLE, NETHER, GROUP, SECOND, CHANGED, VETO, QUIT, INACTIVE }
    private static final class Record {
        final Test test;
        final UUID uuid;
        final Location start;
        int unloaded,loaded,attempt,arrived,clicked;
        Record(Test k,Wolf w){test=k;uuid=w.getUniqueId();start=w.getLocation();}
    }
    private final Map<Test,Record> rows=new EnumMap<>(Test.class);
    private final Map<UUID,Record> all=new HashMap<>();
    private int stage,next,due;
    private Object roster;
    private Location home;
    RecallCheck(TrailChecks lab){
        this.lab=lab;
        this.main=lab.world;
        lab.table.println("test,unloaded,loaded,attempt,arrived,button,here,sitting,sameOwner,gear,recorded,tickets");
    }
    private void spawn(Test k,World world)throws Exception{
        int x=520+64*k.ordinal(),z=536;
        Location loc=new Location(world,x+.5,70,z+.5);
        if(k==Test.LOCAL)loc=home.clone().add(3,0,1);
        else{
            loc.getChunk().addPluginChunkTicket(lab);
            for(int h=70;h<=73;h++)floor(world,x-3,x+3,h,z-3,z+3,Material.AIR);
            floor(world,x-3,x+3,69,z-3,z+3,Material.STONE);
        }
        Wolf w=lab.wolf(k==Test.OTHER?guest.bukkit:master.bukkit,loc,true);
        if(k==Test.INACTIVE)w.setAI(false);
        w.customName(Component.text("Pack"+k));
        w.getEquipment().setItem(EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR),true);
        Record r=new Record(k,w);
        all.put(r.uuid,r);rows.put(k,r);
    }
    @EventHandler public void unload(EntitiesUnloadEvent e){
        for(Entity v:e.getEntities()){
            Record r=all.get(v.getUniqueId());
            if(r!=null && r.unloaded==0)r.unloaded=lab.tick;
        }
    }
    @EventHandler public void loaded(EntitiesLoadEvent e){
        for(Entity v:e.getEntities()){
            Record r=all.get(v.getUniqueId());
            if(r==null || r.unloaded==0)continue;
            r.loaded++;
            if(r.test==Test.CHANGED)((Wolf)v).setOwner(guest.bukkit);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void veto(EntityTeleportEvent e){
        Record r=all.get(e.getEntity().getUniqueId());
        if(r==null)return;
        r.attempt++;
        if(r.test==Test.VETO)e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void arrived(EntityTeleportEvent e){
        Record r=all.get(e.getEntity().getUniqueId());
        if(r!=null)r.arrived++;
    }
    private void read(Component c){
        ClickEvent<?> click=c.clickEvent();
        if(click!=null && click.action()==ClickEvent.Action.RUN_COMMAND){
            for(Record r:rows.values())if(click.equals(ClickEvent.runCommand("/tf wolves call "+r.uuid))){
                if(r.test==Test.OTHER)throw new AssertionError("wrong button");
                r.clicked++;
            }
        }
        for(Component child:c.children())read(child);
    }
    private void cmd(String text){run("tf "+text);}
    private void run(String text){
        if(!Bukkit.dispatchCommand(master.bukkit,text))throw new AssertionError("command "+text);
        master.drain();
    }
    private void send(Test k,boolean shortForm){
        String code=rows.get(k).uuid.toString();
        // The old command still works.
        cmd((k==Test.SINGLE?"recall ":"wolves call ")+(shortForm?code.substring(0,8):code));
    }
    private boolean active()throws Exception{
        return !((Map<?,?>)field(field(roster,"seats"),"requests")).isEmpty();
    }
    private boolean home(Record r){
        return Bukkit.getEntity(r.uuid) instanceof Wolf w && w.getWorld()==main&&w.getLocation().distance(home)<10;
    }
    private boolean verify()throws Exception{
        int tickets=0;
        for(World world:Bukkit.getWorlds())tickets+=world.getPluginChunkTickets().getOrDefault(lab.getServer().getPluginManager().getPlugin("TrailFang"),List.of()).size();
        List<String> issues=new ArrayList<>();
        for(Record r:rows.values()){
            boolean here=home(r);
            Wolf w=(Wolf)Bukkit.getEntity(r.uuid);
            boolean sitting=w!=null&&w.isSitting();
            boolean mine=w!=null&&master.bukkit.getUniqueId().equals(w.getOwnerUniqueId());
            boolean equipped=w!=null&&w.getEquipment().getItem(EquipmentSlot.BODY).getType()==Material.WOLF_ARMOR;
            Object row=((Map<?,?>)field(roster,"index")).get(r.uuid);
            boolean recorded=row!=null && (boolean)call(row,"follows");
            boolean travel=switch(r.test){case LOCAL,SINGLE,NETHER,GROUP,SECOND,CANCEL,QUIT,NOGROUND ->true;default->false;};
            if(travel && (!here||!mine||!equipped||sitting||!recorded||(r.test==Test.LOCAL?r.arrived<1:r.arrived!=1)))issues.add("missed "+r.test);
            if(!travel && (r.arrived!=0||here||w!=null&&!sitting))issues.add("moved "+r.test);
            if(r.test==Test.VETO&&r.attempt!=2)issues.add("veto");
            if(r.test==Test.INACTIVE && (r.loaded<1 || r.attempt!=0))issues.add("inactive");
            if(r.test!=Test.OTHER && r.clicked!=1)issues.add("button "+r.test);
            lab.table.println(r.test+","+r.unloaded+","+r.loaded+","+r.attempt+","+r.arrived+","+r.clicked+","+here+","
                    +sitting+","+mine+","+equipped+","+recorded+","+tickets);
        }
        if(tickets!=0||active()||!issues.isEmpty())throw new AssertionError("tickets="+tickets+" "+issues);
        return true;
    }

    private int offered;
    private int buttons(){
        for(Component c:master.read)read(c);
        master.read.clear();
        return rows.get(Test.SINGLE).clicked;
    }

    public boolean play(int t)throws Exception{
        if(t==1){
            roster=field(app(),"roster");
            home=new Location(main,1.5,70,1.5);
            floor(main,-10,20,69,-12,12,Material.STONE);
            master=new Fake(new UUID(131,3),"Shepherd",main,1.5,70,1.5);
            guest=new Fake(new UUID(133,3),"Another",main,4.5,70,-1.5);
            if(master.bukkit.isOp())throw new AssertionError("player must not be op");
        }
        if(master.bukkit.isOnline())master.tick();
        guest.tick();
        if(t<12)return false;
        if(t<12+Test.values().length){
            Test k=Test.values()[t-12];
            spawn(k,k==Test.NETHER?Bukkit.getWorlds().stream().filter(w->w.getEnvironment()==World.Environment.NETHER)
                    .findFirst().orElseThrow():main);
            return false;
        }
        if(t==45){
            for(Record r:rows.values())if(r.test!=Test.LOCAL){
                int x=r.start.getBlockX()>>4,z=r.start.getBlockZ()>>4;
                r.start.getWorld().removePluginChunkTicket(x,z,lab);
                r.start.getWorld().unloadChunkRequest(x,z);
            }
            due=t+1800;
            next=t+12;
        }
        if(t<45 || t<next)return false;
        if(t>due)throw new AssertionError("timeout "+stage+" "+rows.values().stream().filter(r->r.unloaded==0).map(r->r.test).toList());
        if(stage==0){
            for(Record r:rows.values())if(r.test!=Test.LOCAL && (r.unloaded==0 || Bukkit.getEntity(r.uuid)!=null))return false;
            master.read.clear();
            cmd("wolves");
            send(Test.OTHER,false);
            send(Test.LOCAL,false);
            send(Test.CANCEL,true);
            cmd("wolves call cancel");
            if(active())throw new AssertionError("cancel");
            floor(main,-10,20,69,-12,12,Material.AIR);
            main.getBlockAt(1,69,1).setType(Material.STONE,false);
            main.getBlockAt(4,69,2).setType(Material.STONE,false);
            main.getBlockAt(4,69,-2).setType(Material.STONE,false);
            send(Test.NOGROUND,true);
        } else if(active())return false;
        else switch(stage){
            case 1 -> {
                for(Component c:master.read)read(c);
                if(home(rows.get(Test.NOGROUND)))throw new AssertionError("unsafe landing");
                floor(main,-10,20,69,-12,12,Material.STONE);
                send(Test.SINGLE,true);
            }
            case 2 -> {
                // Two buttons pressed one after the other.
                send(Test.NETHER,false);
                send(Test.GROUP,false);
            }
            case 3 -> send(Test.CHANGED,false);
            case 4 -> send(Test.VETO,false);
            case 5 -> {
                send(Test.QUIT,false);
                master.leave();
            }
            case 6 -> {
                // Login with the same UUID. A cancelled job must not resume.
                master=new Fake(new UUID(131,3),"Shepherd",main,1.5,70,1.5);
                if(active())throw new AssertionError("resumed job");
            }
            case 7 -> {
                // The individual negative cases are loaded for the bulk
                // command. It takes loaded and recorded wolves alike.
                for(Test k:new Test[]{Test.CANCEL,Test.QUIT,Test.NOGROUND,Test.VETO}){
                    Record r=rows.get(k);
                    r.start.getChunk().addPluginChunkTicket(lab);
                }
            }
            case 8 -> {
                for(Test k:new Test[]{Test.CANCEL,Test.QUIT,Test.NOGROUND,Test.VETO})
                    if(Bukkit.getEntity(rows.get(k).uuid)==null)return false;
                cmd("wolves call all");
            }
            case 9 -> {
                verify();
                // A standing wolf beside its owner has no button. What the
                // list says arrives a tick later.
                buttons();
                offered=rows.get(Test.SINGLE).clicked;
                cmd("wolves");
            }
            case 10 -> {
                if(buttons()!=offered)throw new AssertionError("button beside the owner");
                Bukkit.getEntity(rows.get(Test.SINGLE).uuid).teleport(home.clone().add(17,0,0));
                // The short name shows the same list.
                run("wolves");
                next=t+1;
                stage++;
                return false;
            }
            case 11 -> {
                if(buttons()!=offered+1)throw new AssertionError("no button far away");
                // It would walk back by itself. The call brings it in this very tick.
                Entity wolf=Bukkit.getEntity(rows.get(Test.SINGLE).uuid);
                double before=wolf.getLocation().distance(home);
                run("wolves call "+rows.get(Test.SINGLE).uuid);
                if(before<12 || !home(rows.get(Test.SINGLE)))throw new AssertionError("a standing wolf did not come from "+before);
                return true;
            }
        }
        next=t+(stage==8?42:stage==6?20:8);
        stage++;
        return false;
    }
}
