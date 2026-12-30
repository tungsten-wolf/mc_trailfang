package probe;

import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Controlled decisions on one server tick in a disposable arena. A real bite
 * starts each fixture. Only this test edits the state after that bite, to
 * exercise the last permission check without another goal changing it first. */
public final class CounterCheck extends JavaPlugin implements Listener {
    private Plugin plugin;
    private Listener relations;
    private World world;
    private Fake tamer,raider,other;
    private Wolf guard,escort,passer,innocent;
    private boolean cancel,zero;
    private int replies,bystanders;
    private final List<Wolf> actors=new ArrayList<>();
    private PrintWriter out;
    private int failures;

    private static Field field(Object c,String key)throws Exception{
        Field f=c.getClass().getDeclaredField(key);f.setAccessible(true);return f;
    }
    private static Object get(Object c,String key)throws Exception{return field(c,key).get(c);}
    private static void set(Object c,String key,Object v)throws Exception{field(c,key).set(c,v);}
    private static Object call(Object c,String name,Object...args)throws Exception{
        for(var method:c.getClass().getDeclaredMethods()){
            if(!method.getName().equals(name)||method.getParameterCount()!=args.length)continue;
            method.setAccessible(true);return method.invoke(c,args);
        }
        throw new NoSuchMethodException(name);
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public void onEnable(){
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskLater(this,this::run,70L);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void block(EntityDamageByEntityEvent e){
        if(guard!=null&&e.getDamager()==guard&&e.getEntity()==raider.bukkit){
            if(cancel)e.setCancelled(true);
            if(zero)e.setDamage(0);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void note(EntityDamageByEntityEvent e){
        if(e.getFinalDamage()<=0||!(e.getEntity() instanceof Wolf))return;
        if(e.getDamager()==escort && e.getEntity()==guard)replies++;
        else bystanders++;
    }
    private Wolf wolf(Fake who,double x,double z){
        Wolf w=world.spawn(new Location(world,x,80,z),Wolf.class,v->{
            v.setAdult();v.setOwner(who.bukkit);v.setSitting(false);v.setPersistent(true);
        });
        actors.add(w);
        return w;
    }

    private void run(){
        try{
            world=Bukkit.getWorlds().getFirst();
            plugin=Bukkit.getPluginManager().getPlugin("TrailFang");
            for(var r:HandlerList.getRegisteredListeners(plugin)){
                if(r.getListener().getClass().getSimpleName().equals("PackRelations"))relations=r.getListener();
            }
            require(relations!=null,"Listener");
            world.setGameRule(GameRules.PVP,true);
            for(int x=-8;x<=20;x++)for(int z=-5;z<=6;z++)
                world.getBlockAt(x,79,z).setType(Material.STONE,false);
            raider=new Fake(new UUID(8008,811),"CCRaider",world,.5,80,1.85);
            other=new Fake(new UUID(8008,812),"CCOther",world,-3.5,80,-1.5);
            tamer=new Fake(new UUID(8008,813),"CCTamer",world,5.5,80,-2.5);
            new org.bukkit.scheduler.BukkitRunnable(){
                int frames;
                public void run(){
                    raider.tick();other.tick();tamer.tick();
                    if(++frames>=74){cancel();check();}
                }
            }.runTaskTimer(this,1,1);
        }catch(Throwable e){getLogger().severe("COUNTER_FAIL "+e);e.printStackTrace();Bukkit.shutdown();}
    }
    private void check(){
        try(PrintWriter log=new PrintWriter("checks.csv",java.nio.charset.StandardCharsets.US_ASCII)){
            out=log;
            out.println("case,offline,opener,recorded,expected,actual,innocent");
            for(int i=0;i<2;i++){
                runCase("live",i==1);
                runCase("oneResponse",i==1);
                runCase("nearest",i==1);
                runCase("handover",i==1);
                runCase("nextIncident",i==1);
                runCase("escortRecall",i==1);
                runCase("guardRecall",i==1);
                runCase("reassigned",i==1);
                runCase("restricted",i==1);
                runCase("youngEscort",i==1);
                runCase("noAI",i==1);
                runCase("riding",i==1);
                runCase("noHit",i==1);
                runCase("cancel",i==1);
                runCase("zero",i==1);
                runCase("trustGuard",i==1);
                runCase("trustEscort",i==1);
                runCase("standingDown",i==1);
                runCase("truceEscort",i==1);
                runCase("truceGuard",i==1);
                runCase("recallEscort",i==1);
                runCase("sittingGuard",i==1);
                runCase("sittingEscort",i==1);
                runCase("lostGrudge",i==1);
                runCase("newOwner",i==1);
                runCase("released",i==1);
                runCase("wall",i==1);
                runCase("distance",i==1);
                runCase("tooFar",i==1);
                runCase("cooldown",i==1);
                runCase("invulnerable",i==1);
                runCase("noPvp",i==1);
                runCase("expire",i==1);
                runCase("creative",i==1);
                runCase("spectator",i==1);
                runCase("allied",i==1);
                runCase("hidden",i==1);
                runCase("ownerTeamByName",i==1);
                runCase("teammatesBefore",i==1);
                runCase("leashedGuard",i==1);
                runCase("leashedEscort",i==1);
                runCase("young",i==1);
                runCase("hurt",i==1);
                runCase("guardDisabled",i==1);
                runCase("escortDisabled",i==1);
                if(i==0){
                    runCase("alliedOwners",false);
                    runCase("hiddenBack",false);
                    runCase("hiddenOwner",false);
                    tamer.leave();
                }
            }
            shelter();
            require(failures==0,failures+" wrong decisions");
            getLogger().info("COUNTER_OK");
        }catch(Throwable e){getLogger().severe("COUNTER_FAIL "+e);e.printStackTrace();}
        finally{Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,4L);}
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private void runCase(String label,boolean offline)throws Exception{
        var p=raider.bukkit;
        UUID a=p.getUniqueId(),b=tamer.bukkit.getUniqueId();
        require((Bukkit.getPlayer(b)==null)==offline,"Logout check");
        p.setHealth(20);p.setNoDamageTicks(0);p.setGameMode(GameMode.SURVIVAL);
        guard=wolf(tamer,.5,.5);
        escort=wolf(raider,label.equals("tooFar")?15:label.equals("distance")?4.5:1.9,.5);
        passer=wolf(other,.5,-.45);
        innocent=wolf(tamer,1.9,-.45);
        var g=call(plugin,"track",guard);
        var c=call(plugin,"track",escort);
        call(plugin,"track",passer);
        call(plugin,"track",innocent);
        long now=(long)get(plugin,"time");
        set(g,"sitHome",guard.getLocation());
        call(g,"makeHostile",a);
        set(g,"focus",a);set(g,"focusUntil",now+100);
        set(g,"nextAttack",now+18);
        set(c,"nextAttack",now);
        Object trust=get(plugin,"trust");
        var team=Bukkit.getScoreboardManager().getMainScoreboard().registerNewTeam("friends");
        Map fights=(Map)get(relations,"fights");
        fights.clear();
        replies=bystanders=0;
        cancel=label.equals("cancel");zero=label.equals("zero");
        if(label.equals("teammatesBefore")) {
            team.addEntry(tamer.bukkit.getName());team.addEntry(p.getName());team.setAllowFriendlyFire(false);
        }
        Wolf backup=null;
        Object reserve=null;
        if(label.equals("nearest") || label.equals("handover")){
            backup=wolf(raider,.5,-1.22);
            reserve=call(plugin,"track",backup);
            set(reserve,"nextAttack",now);
            if(label.equals("handover"))set(c,"nextAttack",now+12);
        }
        if(!label.equals("noHit"))guard.attack(p);
        if(backup!=null){
            require(fights.containsKey(c)!=fights.containsKey(reserve),"Only one follower should answer");
            if(label.equals("handover")){escort=backup;c=reserve;}
        }
        boolean hurt=p.getHealth()<20;
        boolean recorded=fights.containsKey(c);
        boolean expectedHit=!cancel&&!zero&&!label.equals("noHit")&&!label.equals("teammatesBefore");
        var wall=world.getBlockAt(1,80,0);
        switch(label){
            case "trustGuard"->call(trust,"add",b,a,"raider");
            case "trustEscort"->call(trust,"add",a,b,"tamer");
            case "standingDown"->set(g,"sitHome",null);
            case "truceEscort"->set(c,"truceUntil",now+99);
            case "truceGuard"->set(g,"truceUntil",now+99);
            case "recallEscort"->set(c,"recallUntil",now+99);
            case "sittingGuard"->guard.setSitting(true);
            case "sittingEscort"->escort.setSitting(true);
            case "lostGrudge"->((Set)get(get(g,"grudge"),"foes")).remove(a);
            case "newOwner"->guard.setOwner(other.bukkit);
            case "released"->guard.setTamed(false);
            case "wall"->wall.setType(Material.STONE,false);
            case "cooldown"->set(c,"nextAttack",now+6);
            case "invulnerable"->{guard.setNoDamageTicks(18);guard.setLastDamage(8);}
            case "noPvp"->world.setGameRule(GameRules.PVP,false);
            case "expire"->{
                if(recorded){
                    var ctor=fights.get(c).getClass().getDeclaredConstructor(UUID.class,UUID.class,long.class);
                    ctor.setAccessible(true);fights.put(c,ctor.newInstance(guard.getUniqueId(),b,now));
                }
            }
            case "creative"->p.setGameMode(GameMode.CREATIVE);
            case "spectator"->p.setGameMode(GameMode.SPECTATOR);
            case "allied"->{team.addEntity(guard);team.addEntity(escort);team.setAllowFriendlyFire(false);}
            case "ownerTeamByName"->{team.addEntry(tamer.bukkit.getName());team.addEntry(p.getName());team.setAllowFriendlyFire(false);}
            case "leashedGuard"->require(guard.setLeashHolder(other.bukkit),"Leash guard");
            case "leashedEscort"->require(escort.setLeashHolder(p),"Leash escort");
            case "young"->guard.setBaby();
            case "hurt"->set(c,"retreating",true);
            case "guardDisabled"->set(g,"restricted",true);
            case "escortDisabled"->set(c,"paused",true);
            case "hidden"->p.hideEntity(this,guard);
            case "alliedOwners"->{team.addEntity(tamer.bukkit);team.addEntity(p);team.setAllowFriendlyFire(false);}
            case "hiddenOwner"->p.hidePlayer(this,tamer.bukkit);
            case "hiddenBack"->tamer.bukkit.hidePlayer(this,p);
            case "reassigned"->escort.setOwner(other.bukkit);
            case "guardRecall"->set(g,"recallUntil",now+25);
            case "escortRecall"->set(c,"returningHome",true);
            case "restricted"->set(c,"restricted",true);
            case "youngEscort"->escort.setBaby();
            case "noAI"->escort.setAI(false);
            case "riding"->require(escort.addPassenger(innocent),"Passenger");
        }
        call(relations,"counter");
        call(relations,"counter"); // even two calls must share the bite cooldown
        boolean again=label.equals("nextIncident");
        if(again || label.equals("oneResponse")){
            require(!fights.containsKey(c),"Used incident must be consumed");
            set(c,"nextAttack",now);
            guard.setNoDamageTicks(0);
            if(again){
                p.setNoDamageTicks(0);
                guard.attack(p);
                require(fights.containsKey(c),"New attack must be actionable");
            }
            call(relations,"counter");
        }
        int expected=again?2:label.equals("live")||label.equals("oneResponse")||backup!=null?1:0;
        out.printf("%s,%d,%d,%d,%d,%d,%d%n",label,offline?1:0,hurt?1:0,recorded?1:0,expected,replies,bystanders);
        out.flush();
        if(expected!=replies||bystanders!=0||hurt!=expectedHit||recorded!=(expectedHit&&!label.equals("tooFar")))failures++;
        world.setGameRule(GameRules.PVP,true);
        if(label.equals("hidden"))p.showEntity(this,guard);
        if(label.equals("hiddenOwner"))p.showPlayer(this,tamer.bukkit);
        if(label.equals("hiddenBack"))tamer.bukkit.showPlayer(this,p);
        p.setGameMode(GameMode.SURVIVAL);
        wall.setType(Material.AIR,false);
        call(trust,"remove",b,a);call(trust,"remove",a,b);
        team.unregister();fights.clear();
        for(Wolf w:actors)w.remove();
        actors.clear();
    }

    /** Exercise the early return separately from the natural battles. Four
     * sentries can fight, a fifth is injured, and the last is a pup. */
    @SuppressWarnings({"unchecked","rawtypes"})
    private void shelter()throws Exception {
        var wild=get(plugin,"wild");
        var exile=get(wild,"exile");
        var classes=plugin.getClass().getClassLoader();
        Class<?> postClass=classes.loadClass("dev.trailfang.Losses$Post");
        var at=postClass.getDeclaredMethod("at",UUID.class,Location.class);at.setAccessible(true);
        var bandConstructor=classes.loadClass("dev.trailfang.Exile$Band").getDeclaredConstructor();
        bandConstructor.setAccessible(true);
        var row=classes.loadClass("dev.trailfang.Exile$Row").getDeclaredConstructor(
                UUID.class,int.class,long.class,boolean.class,postClass,Set.class);
        row.setAccessible(true);
        Object trust=get(plugin,"trust");
        long now=(long)get(plugin,"time");
        var p=raider.bukkit;
        UUID owner=tamer.bukkit.getUniqueId(),enemy=p.getUniqueId();
        require(Bukkit.getPlayer(owner)==null,"Tamer still online");
        p.setHealth(4);
        try(PrintWriter results=new PrintWriter("shelter.csv",java.nio.charset.StandardCharsets.US_ASCII)){
            results.println("case,returned,remaining,remainingGoal,injured,pup");
            for(String scenario:new String[]{"firstSighting","noPvp","allied","trusted","truce","recall","samePrice",
                    "unready","smaller","stale","woundedEnemy"}){
                UUID id=UUID.randomUUID();
                Object band=bandConstructor.newInstance();
                Map camps=(Map)get(exile,"bands");
                camps.put(id,band);
                ((Map)get(exile,"raids")).clear();
                if(!scenario.equals("firstSighting"))call(exile,"raided",owner,enemy,now-(scenario.equals("stale")?1500:1));
                var team=Bukkit.getScoreboardManager().getMainScoreboard().registerNewTeam("visitors");
                if(scenario.equals("allied")){
                    team.addEntry(tamer.bukkit.getName());team.addEntry(p.getName());team.setAllowFriendlyFire(false);
                }
                if(scenario.equals("trusted"))call(trust,"add",owner,enemy,p.getName());
                if(scenario.equals("noPvp"))world.setGameRule(GameRules.PVP,false);
                if(scenario.equals("samePrice")){
                    set(band,"droveAway",enemy);
                    set(band,"price",0.0001d);
                    set(band,"brokeOff",now-100);
                }
                List<Object> pack=new ArrayList<>();
                for(int i=0;i<6;i++){
                    Wolf pet=wolf(tamer,2.5+i,2.5);
                    if(i==5)pet.setBaby();
                    if(i==4 || scenario.equals("unready"))pet.setHealth(2);
                    Object c=call(plugin,"track",pet);
                    Location station=pet.getLocation().clone().add(0,0,-4);
                    set(c,"sitHome",station);
                    if(i==0){
                        if(scenario.equals("truce"))set(c,"truceUntil",now+20);
                        if(scenario.equals("recall"))set(c,"recallUntil",now+20);
                        if(scenario.equals("smaller"))set(c,"paused",true);
                    }
                    call(exile,"set",c,row.newInstance(id,6,System.currentTimeMillis(),false,at.invoke(null,owner,station),Set.of(enemy)));
                    pack.add(c);
                }
                int expected=scenario.equals("smaller")?3:scenario.equals("woundedEnemy")?4:0;
                boolean fired=(boolean)call(exile,"rematch",pack,now);
                int returned=0,goal=0;
                for(Object pet:pack){
                    Object record=get(pet,"exile");
                    if(record==null){
                        returned++;
                        require(((Set)get(get(pet,"grudge"),"foes")).contains(enemy),"No retaliation on return");
                    }else{
                        goal=(int)call(record,"need");
                        require(goal==6-expected,scenario+" count "+goal);
                    }
                }
                boolean injured=get(pack.get(4),"exile")!=null;
                boolean pup=get(pack.get(5),"exile")!=null;
                results.printf("%s,%d,%d,%d,%d,%d%n",scenario,returned,6-returned,goal,injured?1:0,pup?1:0);
                results.flush();
                require(returned==expected && fired==(expected>0) && injured && pup,scenario+" "+returned+" "+fired);
                team.unregister();
                call(trust,"remove",owner,enemy);
                camps.remove(id);
                world.setGameRule(GameRules.PVP,true);
                for(Wolf pet:actors)pet.remove();
                actors.clear();
            }
        }
    }
}
