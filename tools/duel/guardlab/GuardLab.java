package lab;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import net.kyori.adventure.text.Component;

// Single-player disposable practice world only.
public final class GuardLab extends JavaPlugin implements Listener {
    private final Map<Wolf,Object> pack = new LinkedHashMap<>();
    private final UUID owner = UUID.randomUUID();
    private Player player;
    private String mode;
    private GuardLabWild wild;
    private boolean freshTrial,defeated;
    private Player awaiting;
    private int arrivalTicks;
    private Method reputation,reaction;
    private final Map<Wolf,String> slots=new HashMap<>();
    private final Map<Wolf,String> kits=new HashMap<>();
    private GuardLabDiamond diamond;
    private GuardLabRaid raid;
    private GuardLabScene scene;
    private GuardLabKit kit;
    // What a verdict given after the end refers to.
    private GuardLabScene.Kind lastScene;
    private String lastRecording;
    // The piece of wilderness. Null while the old flat arena is in use.
    private GuardLabNature nature;
    private Field diving,diveActive;
    private Object roster;
    private Method forget;
    private Method handle,ordered;
    private boolean noOrderData;
    private PrintWriter log;
    private int ticks, bites, hits;
    private World world;
    private Object fang;
    private Method track, home, hostile;
    private Field retreat, post, returning, alertUntil, grudge, foes;
    private Field time, nextAttack, restUntil, goal, motion, evading, escape;
    private static final String[] DECISIONS = "combatState,routeState,entryMove,entryAge,biteAction,biteAge,targetGap,targetSight,targetHp,targetImmune,targetAim,closingSpeed,ownerGap,quarryPos,defenseMove,defenseAge,spearSpeed,spearBonus,spearRoom,chargeAim,chargeFocus,chargeType,chargeAlignment".split(",");
    private static final String TAIL = ","+String.join(",", DECISIONS);
    private static final String PADDING = ",".repeat(DECISIONS.length);
    private static final String EXTRA="yaw,pitch,hand,intent,fireTicks,armor,escapePos,navPos,immune,offhand,oxygen,feet,draw,hook,speed,hooked,lava,sprint,sneak,blast,blastEnemy,blastSelf,blastAt,bodyWidth,bodyHeight,observed,observedAt,bankExit,fluid,mode,seatOrder,reputation,response,postAt,alertLeft,foe,otherTarget,trialStart,instrument,loadout,diveActive,coatWet,shaking,rule,ruleTicks,pause,maxHp,quarry,biteReach,charge";
    private static final int LOADOUT=List.of(EXTRA.split(",")).indexOf("loadout");
    private static final String EMPTY=",".repeat(EXTRA.split(",").length)+PADDING;
    private static final String HEADER = "tick,event,actor,x,y,z,hp,target,los,water,sitting,retreat,returning,post,path,damage,cause,active,blocking,ground,submerged,fire,biteWait,rest,goalX,goalY,goalZ,evading,escape,support,crystals,version,"+EXTRA+TAIL;
    private static final List<String> FIELDS = List.of(HEADER.split(","));
    private GuardLabTerrain terrain;
    private Field stride,strideGoal,strideKind;
    private Field footstep,jumped,landing;
    private Field blast,assessed,attackerCost,guardCost,advance,origin;
    private Field roomGoal,surf,air,airLast,airOpening,bank,bend,control;
    private Field brink,pad,lane,atEdge,issued,shelf;
    private Map<?,?> rooms;
    private String observation(LivingEntity e,Object state,Location remembered) throws ReflectiveOperationException {
        var bounds=e.getBoundingBox();
        var base=String.valueOf(bounds.getWidthX())+","+bounds.getHeight()+",";
        if(state!=null && rooms!=null && e instanceof Wolf w){
            var room=rooms.get(pack.get(w));
            if(room!=null){
                var where=(Location)roomGoal.get(room);
                if(where!=null)return base+"SPACE,"+point(where)+",";
            }
            if(brink!=null && remembered==null && control.getBoolean(state)){
                var step=brink.get(state);
                long age=time.getLong(fang)-issued.getLong(step);
                var where=(Location)pad.get(step);
                if(age>=0 && age<=1 && where!=null){
                    terrain.destination(where);
                    String kind=atEdge!=null && atEdge.getBoolean(step)?"EDGE":lane.getBoolean(step)?"GAP":"HEAT";
                    return base+kind+","+point(where)+",";
                }
            }
            var pocket=air.get(surf.get(state));
            if(pocket!=null && w.isUnderWater() && airLast.getLong(pocket)>=time.getLong(fang)-1){
                var where=(Location)airOpening.get(pocket);
                if(where!=null)return base+"AIR,"+point(where)+",";
            }
            if(remembered!=null && control.getBoolean(state)){
                var water=surf.get(state);
                if(shelf!=null && remembered==shelf.get(water)){
                    terrain.destination(remembered);
                    return base+"SHELF,"+point(remembered)+","+point(remembered);
                }
                var end=(Location)bank.get(water);
                if(end!=null && (remembered==end || remembered==bend.get(water))){
                    terrain.destination(end);
                    return base+(remembered==end?"BANK,":"BEND,")+point(remembered)+","+point(end);
                }
            }
        }
        return base+",,";
    }
    private String version;
    private final Set<EnderCrystal> crystals=new LinkedHashSet<>();
    private Map<?,?> maneuvers,states;
    // Since TrailFang 3.64.0. Which rule moves a wolf, and why it does not bite yet.
    private Field motive,why,whyAt,whySince,pause,pausedAt;
    private Method reach;
    // Extra columns are optional. A missing observation must not end a recording.
    private Field combatView;
    private Method sampleCombat;

    private String decisions(LivingEntity actor) {
        if (!(actor instanceof Wolf w)) return PADDING;
        Object companion = pack.get(w);
        Map<?,?> snapshot = Map.of();
        if (companion != null && sampleCombat != null) try {
            snapshot = (Map<?,?>)sampleCombat.invoke(combatView.get(companion), companion);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            sampleCombat = null;
            getLogger().warning("Combat observation unavailable. Continuing with the base columns.");
        }
        StringBuilder csv = new StringBuilder();
        for (String key : DECISIONS) {
            Object value = key.equals("quarryPos") && w.getTarget() != null
                ? point(w.getTarget().getLocation()) : snapshot.get(key);
            csv.append(',');
            if (value != null) csv.append(value);
        }
        return csv.toString();
    }
    private static Method method(Class<?> c,String name,Class<?> arg) throws Exception {
        Method m=c.getDeclaredMethod(name,arg);
        m.setAccessible(true);
        return m;
    }
    private static Field field(Class<?> c,String name) throws NoSuchFieldException {
        Field f=c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    public void onEnable() {
        world=Bukkit.getWorlds().getFirst();
        if(!world.getName().equals("practice") || !Bukkit.getIp().equals("127.0.0.1")
                || Bukkit.getMaxPlayers()!=1) throw new IllegalStateException("Dedicated local practice server only");
        try {
            fang=Bukkit.getPluginManager().getPlugin("TrailFang");
            version=((JavaPlugin)fang).getPluginMeta().getVersion();
            track=method(fang.getClass(),"track",Wolf.class);
            Class<?> c=track.getReturnType();
            home=method(c,"setSitHome",Location.class);
            hostile=method(c,"makeHostile",UUID.class);
            retreat=field(c,"retreating");
            post=field(c,"sitHome");
            returning=field(c,"returningHome");
            time=field(fang.getClass(),"time");
            nextAttack=field(c,"nextAttack");
            try {
                combatView = field(c, "observation");
                sampleCombat = method(combatView.getType(), "sample", c);
            } catch (ReflectiveOperationException legacy) {
                sampleCombat = null;
            }
            escape=field(c,"escape");
            motion=field(c,"motion");
            diving=field(c,"diving");
            diveActive=field(diving.getType(),"active");
            evading=field(motion.getType(),"evading");
            var loader=c.getClassLoader();
            try{
                var rep=loader.loadClass("dev.trailfang.Reputation");
                reputation=rep.getDeclaredMethod("score",Player.class,UUID.class);
                reaction=rep.getDeclaredMethod("phase",Player.class,UUID.class);
                reputation.setAccessible(true);reaction.setAccessible(true);
                alertUntil=field(c,"sitAlertUntil");
                grudge=field(c,"grudge");
                foes=field(grudge.getType(),"foes");
            }catch(ClassNotFoundException legacy){reputation=null;}
            try{
                roster=field(fang.getClass(),"roster").get(fang);
                forget=method(roster.getClass(),"remove",Wolf.class);
            }catch(NoSuchFieldException | NoSuchMethodException legacy){forget=null;}
            var tactics=loader.loadClass("dev.trailfang.PvpManeuvers");
            maneuvers=(Map<?,?>)field(tactics,"wolves").get(null);
            restUntil=field(tactics,"restUntil");
            states=(Map<?,?>)field(loader.loadClass("dev.trailfang.Pack"),"data").get(null);
            var stateClass=loader.loadClass("dev.trailfang.Pack$State");
            goal=field(stateClass,"goal");
            try{
                footstep=field(stateClass,"footstep");
                jumped=field(footstep.getType(),"jumped");
                landing=field(footstep.getType(),"landing");
            }catch(NoSuchFieldException legacy){footstep=null;}
            stride=field(stateClass,"stride");
            strideGoal=field(stride.getType(),"goal");
            strideKind=field(stride.getType(),"kind");
            try {
                blast=field(stateClass,"blast");
                assessed=field(blast.getType(),"assessed");
                attackerCost=field(blast.getType(),"attackerCost");
                guardCost=field(blast.getType(),"guardCost");
                advance=field(blast.getType(),"advance");
                origin=field(blast.getType(),"origin");
            }catch(NoSuchFieldException legacy){blast=null;}
            try{
                var closure=loader.loadClass("dev.trailfang.Enclosure");
                roomGoal=field(loader.loadClass("dev.trailfang.Enclosure$Room"),"goal");
                surf=field(stateClass,"surf");
                air=field(surf.getType(),"air");
                bank=field(surf.getType(),"exit");
                bend=field(surf.getType(),"bend");
                control=field(stateClass,"controlling");
                airLast=field(air.getType(),"last");
                airOpening=field(air.getType(),"opening");
                rooms=(Map<?,?>)field(closure,"rooms").get(null);
            }catch(ClassNotFoundException | NoSuchFieldException legacy){rooms=null;}
            try{
                brink=field(stateClass,"brink");
                pad=field(brink.getType(),"pad");
                lane=field(brink.getType(),"lane");
                issued=field(brink.getType(),"issued");
            }catch(NoSuchFieldException legacy){brink=null;}
            try{
                motive=field(stateClass,"motive");
                why=field(motive.getType(),"why");
                whyAt=field(motive.getType(),"at");
                whySince=field(motive.getType(),"since");
                pause=field(motive.getType(),"pause");
                pausedAt=field(motive.getType(),"pausedAt");
            }catch(NoSuchFieldException legacy){motive=null;}
            try{
                reach=loader.loadClass("dev.trailfang.Tactics").getDeclaredMethod("meleeReach",Wolf.class,LivingEntity.class);
                reach.setAccessible(true);
            }catch(ClassNotFoundException | NoSuchMethodException legacy){reach=null;}
            if(brink!=null)try{atEdge=field(brink.getType(),"edge");}
            catch(NoSuchFieldException legacy){atEdge=null;}
            if(surf!=null)try{shelf=field(surf.getType(),"shelf");}
            catch(NoSuchFieldException legacy){shelf=null;}
        } catch(Exception e){throw new IllegalStateException(e);}
        try {
            diamond=new GuardLabDiamond(field(fang.getClass(),"armor").get(fang));
            getLogger().info("Diamond kit verified, 3 traits, "+GuardLabDiamond.BOOKS.size()+" max-level books per coat, Respiration III, Depth Strider III, no Thorns");
        }catch(Exception e){
            // The rest of the local lab is still usable on an older release.
            getLogger().log(java.util.logging.Level.WARNING,"Diamond practice unavailable",e);
        }
        getDataFolder().mkdirs();
        kit=new GuardLabKit(this);
        // Update exposed original ground in a previously built practice world.
        // The full reset stays on /guard. This touches no placed cover, water or inventory.
        if(!bootstrapArena())refreshGrass();
        if(!flat().isFile())useNature();
        terrain=new GuardLabTerrain(world);
        Bukkit.getPluginManager().registerEvents(terrain,this);
        Bukkit.getPluginManager().registerEvents(this,this);
        if(new File(getDataFolder(),"wild.enabled").isFile() && reputation!=null){
            wild=new GuardLabWild(this);
            Bukkit.getScheduler().runTask(this,wild::start);
        }
    }
    @EventHandler public void join(PlayerJoinEvent e){
        if(raid!=null)return;
        kit.takeBack(e.getPlayer());
        if(wild!=null)e.getPlayer().sendMessage("집·주변 36칸·경비·평판 초기화 (야외 보관함 유지) /guard wild  |  현 상태 유지 /guard watch  |  대련장 /guard arena");
        e.getPlayer().sendMessage("경비 대련 /guard 1 ~ /guard 4  |  습격 막기 /guard raid  |  중립 /guard neutral  |  주인 /guard owner  |  종료 /guard stop  |  소지품 유지");
        e.getPlayer().sendMessage(Component.text("[직접 해 볼 시나리오 13가지]",net.kyori.adventure.text.format.NamedTextColor.GOLD)
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/guard try")).append(Component.text("  눌러서 고르기 또는 /guard try",net.kyori.adventure.text.format.NamedTextColor.GRAY)));
    }
    private Location at(int x,int z){return nature!=null?nature.stand(x,z):new Location(world,x+.5,80,z+.5,-90,0);}
    private File flat(){return new File(getDataFolder(),"arena.flat");}
    private GuardLabSite site(){return scene!=null?scene.site:nature;}
    private int base(){return site()!=null?site().base():BASE_Y;}
    private void useNature(){
        try{
            long started=System.nanoTime();
            nature=new GuardLabNature(world,getDataFolder().toPath());
            world.setSpawnLocation(at(-6,0));
            getLogger().info("Nature arena ready at "+GuardLabNature.X+" "+GuardLabNature.Z+" in "+(System.nanoTime()-started)/1_000_000+" ms");
        }catch(IOException e){
            nature=null;
            getLogger().log(java.util.logging.Level.WARNING,"Nature arena unavailable. The flat arena stays in use.",e);
        }
    }
    // /guard arena flat and back. The choice stays after a restart.
    private void choose(Player p,boolean level) throws IOException {
        if(level){
            flat().createNewFile();
            nature=null;
            world.setSpawnLocation(at(-6,0));
        }else{
            java.nio.file.Files.deleteIfExists(flat().toPath());
            if(nature==null)useNature();
        }
        arena();
        p.teleport(at(-6,0));
        p.sendMessage(nature==null?level?"평지 대련장으로 바꿨습니다. 야생 대련장은 /guard arena nature":"야생 대련장을 만들지 못했습니다. 서버 로그를 확인하세요.":
                "야생 대련장으로 바꿨습니다. 평지 대련장은 /guard arena flat");
    }
    // Only reset temporary, ordinary blocks placed by this duelist above the
    // regular arena during the last round. Never clear containers or old builds.
    private final Map<Location,Material> placed=new HashMap<>();
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void place(org.bukkit.event.block.BlockPlaceEvent e) {
        if(e.getPlayer()!=player || !e.getBlockReplacedState().getType().isAir())return;
        var b=e.getBlockPlaced();
        if(scene!=null || b.getWorld()!=world || (nature!=null?!GuardLabNature.contains(b.getLocation()) || b.getY()<=GuardLabNature.LID:
                Math.abs(b.getX())>=22 || Math.abs(b.getZ())>=22 || b.getY()<=84) || !b.getType().isSolid() || b.getState() instanceof org.bukkit.block.TileState)return;
        placed.put(b.getLocation(),b.getType());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void explosive(EntityPlaceEvent e){
        if(player!=null && e.getPlayer()==player && e.getEntity() instanceof EnderCrystal crystal &&
                crystal.getWorld()==player.getWorld())crystals.add(crystal);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void crystalSpawn(EntitySpawnEvent e){
        if(player==null || !(e.getEntity() instanceof EnderCrystal crystal) ||
                crystal.getWorld()!=player.getWorld())return;
        if(crystal.getLocation().distanceSquared(player.getLocation())<=192*192)crystals.add(crystal);
    }
    private String crystalPositions(){
        crystals.removeIf(c->!c.isValid());
        if(crystals.isEmpty())return "";
        StringJoiner coords=new StringJoiner("~");
        for(EnderCrystal c:crystals){
            if(c.getWorld()!=player.getWorld())continue;
            Location at=c.getLocation();
            coords.add(at.getBlockX()+"|"+at.getBlockY()+"|"+at.getBlockZ());
        }
        return coords.toString();
    }
    static final int BASE_Y=76;
    static Material initialBlock(int x,int y,int z){
        int edge=Math.max(Math.abs(x),Math.abs(z));
        int depth=z>=10?2:z>=7?1:0;
        int step=z<=-8 && z>=-12 && Math.abs(x)<=4?Math.min(3,5-Math.abs(x)):0;
        // Back down from the glass rim one ordinary step at a time.
        if(edge<22 && Math.abs(x)>=19 && (Math.abs(z+12)<=1 || Math.abs(z+1)<=1))
            step=Math.abs(x)-18;
        if(edge<22 && z<=-19 && Math.abs(Math.abs(x)-8)<=1)step=-z-18;
        return y==BASE_Y?Material.BEDROCK:edge==22 && y<=83?Material.GLASS:
                edge<22 && depth==0 && y==79+step?Material.GRASS_BLOCK:
                y<80-depth+step?(z>=6?Material.GRAVEL:Material.STONE):
                y<80?Material.WATER:Material.AIR;
    }
    // Only the installer for an empty world supplies this one-shot marker.
    // Existing servers still refresh grass without resetting player builds.
    private boolean bootstrapArena(){
        File marker=new File(getDataFolder(),"arena.new");
        if(!marker.isFile())return false;
        for(int x=-22;x<=22;x++)for(int z=-22;z<=22;z++)for(int y=BASE_Y;y<=86;y++){
            if(!world.getBlockAt(x,y,z).getType().isAir()){
                getLogger().warning("Not building a new arena over an occupied site");
                return false;
            }
        }
        if(!marker.delete())throw new IllegalStateException("Cannot consume fresh arena marker");
        arena();
        world.setSpawnLocation(at(-6,0));
        getLogger().info("New arena ready at -6 80 0");
        return true;
    }
    private void refreshGrass(){
        if(world.getBlockAt(0,BASE_Y,0).getType()!=Material.BEDROCK ||
                world.getBlockAt(22,80,0).getType()!=Material.GLASS)return;
        int changed=0,grass=0;
        for(int x=-21;x<=21;x++)for(int z=-21;z<=6;z++){
            for(int y=79;y<=82;y++){
                if(initialBlock(x,y,z)!=Material.GRASS_BLOCK)continue;
                var block=world.getBlockAt(x,y,z);
                if(block.getType()==(z==6?Material.GRAVEL:Material.STONE) &&
                        world.getBlockAt(x,y+1,z).getType().isAir()){
                    block.setType(Material.GRASS_BLOCK,false);
                    changed++;
                }
                if(block.getType()==Material.GRASS_BLOCK)grass++;
                break;
            }
        }
        getLogger().info("Arena grass "+grass+" of 1204 dry columns, changed "+changed);
    }
    private void arena(){
        placed.forEach((loc,type)->{
            var b=loc.getBlock();
            if(b.getType()==type && !(b.getState() instanceof org.bukkit.block.TileState))
                b.setType(Material.AIR,false);
        });
        placed.clear();
        world.setGameRule(GameRules.SPAWN_MOBS,false);
        world.setTime(1000);
        world.setStorm(false);
        if(nature!=null){
            long started=System.nanoTime();
            int changed=nature.build();
            getLogger().info("Nature arena restored, "+changed+" blocks in "+(System.nanoTime()-started)/1_000_000+" ms");
        }else for(int x=-22;x<=22;x++) for(int z=-22;z<=22;z++){
            for(int y=BASE_Y;y<=84;y++){
                Material m=initialBlock(x,y,z);
                var b=world.getBlockAt(x,y,z);
                if(b.getType()!=m)b.setType(m,false);
            }
        }
        // A block reset alone leaves floating crystals from the last duel.
        // Only remove entities whose bases are inside the rebuilt volume.
        crystals.clear();
        int removed=0;
        if(nature!=null)for(var crystal:world.getEntitiesByClass(EnderCrystal.class)){
            if(GuardLabNature.contains(crystal.getLocation())){crystal.remove();removed++;}
        }else for(var entity:world.getNearbyEntities(new org.bukkit.util.BoundingBox(-22,77,-22,23,87,23))){
            if(!(entity instanceof EnderCrystal crystal))continue;
            Location at=crystal.getLocation();
            int y=at.getBlockY();
            if(Math.abs(at.getBlockX())>22 || Math.abs(at.getBlockZ())>22 || y<77 || y>85)continue;
            crystal.remove();removed++;
        }
        if(removed>0)getLogger().info("Removed "+removed+" leftover arena crystals before start");
    }
    private void spawn(int i,UUID foe) throws Exception {spawn(i,foe,null);}
    private void spawn(int i,UUID foe,String trait) throws Exception {
        // Only the temporary pets in owner and raid mode belong to the player.
        // They retain all ordinary goals, including vanilla sitting.
        boolean raided="RAID".equals(mode),owned=raided || foe==null && "OWNER".equals(mode);
        Location start=raided?at(-7+i/2*2,i%2==0?-2:2):owned?(i==0?at(0,0):at(-2,3)):at(2+i%2,new int[]{0,-3,3,5}[i]);
        DyeColor collar=new DyeColor[]{DyeColor.RED,DyeColor.BLUE,DyeColor.YELLOW,DyeColor.GREEN}[i];
        Wolf w=world.spawn(start,Wolf.class, wolf->{
            wolf.setAdult();
            wolf.setOwner(owned?player:Bukkit.getOfflinePlayer(owner));
            wolf.setPersistent(false);
            wolf.setCollarColor(collar);
            if(!owned || raided)wolf.getEquipment().setItem(EquipmentSlot.BODY,trait==null?
                    new ItemStack(Material.WOLF_ARMOR):diamond.fresh(trait));
            wolf.setSitting(!raided);
        });
        pack.put(w,null);
        slots.put(w,collar.name());
        if(trait!=null){
            diamond.verify(trait,w.getEquipment().getItem(EquipmentSlot.BODY));
            kits.put(w,"diamond_"+trait);
        }
        if(foe!=null)Bukkit.getMobGoals().removeGoal(w,VanillaGoal.SIT_WHEN_ORDERED_TO);
        Object pet=Objects.requireNonNull(track.invoke(fang,w));
        if(foe!=null){
            home.invoke(pet,w.getLocation());
            hostile.invoke(pet,foe);
        }
        pack.put(w,pet);
    }
    // -------------------------------------------------------------- for the scenes
    org.bukkit.plugin.java.JavaPlugin fang(){return (JavaPlugin)fang;}
    long time() throws ReflectiveOperationException {return time.getLong(fang);}
    /** Nobody on this server. Owns the guards that are not on the player's side. */
    UUID stranger(){return owner;}
    ItemStack coat(String material) throws ReflectiveOperationException {
        if(diamond==null)throw new IllegalStateException("No mineral armor in this TrailFang");
        return diamond.plain(material);
    }
    Object enlist(String slot,Location at,UUID master,DyeColor collar,boolean sit,ItemStack coat) throws ReflectiveOperationException {
        Wolf w=world.spawn(at,Wolf.class,wolf->{
            wolf.setAdult();
            wolf.setOwner(player.getUniqueId().equals(master)?player:Bukkit.getOfflinePlayer(master));
            wolf.setPersistent(false);
            wolf.setCollarColor(collar);
            if(coat!=null)wolf.getEquipment().setItem(EquipmentSlot.BODY,coat);
            wolf.setSitting(sit);
        });
        slots.put(w,slot);
        Object pet=trackResident(w);
        w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        pack.put(w,pet);
        return pet;
    }
    /** A guard at its post that already takes the player for an enemy, as in a duel. */
    void guard(String slot,Location at,DyeColor collar,ItemStack coat) throws ReflectiveOperationException {
        Object pet=enlist(slot,at,owner,collar,true,coat);
        for(var entry:pack.entrySet())if(entry.getValue()==pet)Bukkit.getMobGoals().removeGoal(entry.getKey(),VanillaGoal.SIT_WHEN_ORDERED_TO);
        home.invoke(pet,at);
        hostile.invoke(pet,player.getUniqueId());
    }
    private void play(Player p,String name){
        var kind=name==null?null:GuardLabScene.Kind.of(name);
        if(kind==null){GuardLabScene.menu(p,getDataFolder().toPath());return;}
        if(player!=null && scene==null){p.sendMessage("먼저 /guard stop");return;}
        if(p.isDead())return;
        if(scene!=null)finish("다음 시나리오로");
        try{
            var next=new GuardLabScene(this,p,kind,kit);
            int room=GuardLabKit.room(p,next.armour(),next.things());
            if(room>0){p.sendMessage("빌려 드릴 물건을 넣을 빈칸이 "+room+"개 더 필요합니다. 인벤토리를 비운 뒤 다시 눌러 주세요.");return;}
            world.setGameRule(GameRules.SPAWN_MOBS,false);
            world.setTime(1000);
            world.setStorm(false);
            player=p;
            scene=next;
            next.begin();
            recording(p,kind.mode,world);
            terrain.action(p.getLocation().getBlock(),"시나리오 "+kind.title);
            next.populate();
            raid=next.raid();
            next.explain();
        }catch(Exception e){finish("준비 실패");getLogger().log(java.util.logging.Level.SEVERE,"scene",e);}
    }
    private void note(Player p,String words){
        try{
            GuardLabScene.note(getDataFolder().toPath(),scene!=null?scene.kind:lastScene,lastRecording,words);
            p.sendMessage("적어 두었습니다. 더 남기려면 /guard note 하고 싶은 말");
        }catch(IOException e){
            p.sendMessage("적지 못했습니다. 서버 로그를 확인하세요.");
            getLogger().log(java.util.logging.Level.WARNING,"note",e);
        }
    }
    private void preparePlayer(Player p){
        p.teleport(at(-6,0));
        p.setGameMode(GameMode.SURVIVAL);
        p.setHealth(20);
        p.setFoodLevel(20);
        p.setSaturation(5);
    }
    Object trackResident(Wolf w)throws ReflectiveOperationException{
        return Objects.requireNonNull(track.invoke(fang,w));
    }
    private void recording(Player p,String kind,World active) throws IOException {
        player=p;mode=kind;ticks=bites=hits=outs=0;
        String name="round-"+System.currentTimeMillis();
        log=new PrintWriter(new File(getDataFolder(),name+".csv"),"UTF-8");
        log.println(HEADER);
        terrain.start(player,new File(getDataFolder(),name+".terrain"),active,site());
        lastRecording=name;
    }
    private String standing(LivingEntity e) throws ReflectiveOperationException {
        if(!"WILD".equals(mode) || reputation==null)return ",".repeat(7);
        if(e instanceof Wolf w){
            var c=pack.get(w);
            return ",,,"+point((Location)post.get(c))+","+Math.max(0,alertUntil.getLong(c)-time.getLong(fang))+
                    ","+((Collection<?>)foes.get(grudge.get(c))).contains(player.getUniqueId())+
                    ","+(w.getTarget()!=null && w.getTarget()!=player?w.getTarget().getType().name():"")+",";
        }
        int n=(int)reputation.invoke(null,player,wild.keeper());
        String response=(String)reaction.invoke(null,player,wild.keeper());
        return ","+n+","+response+",,,,,"+(freshTrial?"RESET":"WATCH");
    }
    // Rejoin by saved resident UUID and slot. A delayed chunk, an unloaded
    // resident and a recorded death are not reasons to spawn another wolf.
    private void refreshResidents() throws ReflectiveOperationException {
        pack.keySet().removeIf(w->{
            if(w.isValid() && !w.isDead() && w.getWorld()==wild.world())return false;
            slots.remove(w);
            return true;
        });
        if(pack.size()==4)return;
        for(var entry:wild.present().entrySet()){
            var w=entry.getKey();
            if(pack.containsKey(w))continue;
            var c=trackResident(w);
            pack.put(w,c);
            slots.put(w,GuardLabHouse.COLLARS[entry.getValue()].name());
        }
    }
    private static boolean clear(org.bukkit.block.Block b){return b.isEmpty() || b.getType()==Material.SHORT_GRASS || b.getType()==Material.TALL_GRASS;}
    private static boolean safeArenaFloor(Material m){
        return m==Material.GRASS_BLOCK || m==Material.STONE;
    }
    private boolean travel(Player p,String arg) throws Exception {
        if(wild==null && !arg.equals("arena")){p.sendMessage("야생집이 비활성화되어 있습니다.");return true;}
        if(arg.equals("arena")){
            if(p.getWorld()==world && (nature==null || GuardLabNature.contains(p.getLocation()))){p.sendMessage("이미 대련장에 있습니다.");return true;}
            for(int radius=0;radius<=10;radius++)for(int i=-radius;i<=radius;i++)for(int j=-radius;j<=radius;j++){
                if(Math.max(Math.abs(i),Math.abs(j))!=radius)continue;
                Location a=at(-6+i,j);
                if(clear(a.getBlock()) && clear(a.clone().add(0,1,0).getBlock()) &&
                        safeArenaFloor(a.clone().add(0,-1,0).getBlock().getType()) && p.teleport(a)){
                    finish("야생 관찰 종료");p.sendMessage("대련장으로 돌아왔습니다.");return true;
                }
            }
            // Before the first arena session only the flat world may exist.
            p.sendMessage("안전한 복귀 지점이 없습니다. /guard stop 뒤 /guard neutral 로 대련장을 준비할 수 있습니다.");
            return true;
        }
        if(player!=null){p.sendMessage("먼저 /guard stop");return true;}
        boolean reset=arg.equals("wild");
        if(!wild.enter(p,reset))return true;
        if(Math.abs(p.getX()-28)>96 || Math.abs(p.getZ()-10)>96){p.sendMessage("야생집 근처로 돌아온 뒤 시작해 주세요.");return true;}
        awaiting=p;arrivalTicks=0;freshTrial=reset;
        wild.arrive(reset);
        if(reset)wild.locate();
        beginWild();
        return true;
    }
    // Paper may finish an old sit or panic goal just after teleport.
    // A short setup check only applies to a still-ordered, undisturbed pet.
    private void confirmSeats() throws ReflectiveOperationException {
        if(!freshTrial || ticks>4)return;
        for(var entry:pack.entrySet()){
            Wolf w=entry.getKey();
            var c=entry.getValue();
            if(!w.isValid() || w.isDead() || !w.isOnGround() || w.getTarget()!=null ||
                    w.getNoDamageTicks()>0 || w.getFireTicks()>0 || w.isInWater() ||
                    post.get(c)!=null || retreat.getBoolean(c) || escape.get(c)!=null ||
                    evading.getBoolean(motion.get(c)) || !"true".equals(seatOrder(w)))continue;
            if(!w.isSitting())w.setSitting(true);
        }
    }
    private void beginWild() throws Exception {
        Player p=awaiting;
        if(!p.isOnline() || p.isDead() || p.getWorld()!=wild.world()){finish("준비 취소");return;}
        if(freshTrial){
            if(!wild.located()){
                if(++arrivalTicks>=60){
                    p.sendMessage("저장된 경비 늑대의 위치를 아직 찾지 못해 복제를 막았습니다. /guard watch 로 관찰할 수 있습니다.");
                    finish("준비 취소");
                }
                return;
            }
            if(!wild.reset(p,reputation)){finish("준비 취소");return;}
        }
        recording(p,"WILD",wild.world());
        awaiting=null;
        refreshResidents();
        // Observation can resume mid-fight, after crystals were placed.
        for(var e:wild.world().getNearbyEntities(new Location(wild.world(),28,67,10),96,96,96,
                entity->entity instanceof EnderCrystal))crystals.add((EnderCrystal)e);
        p.sendMessage("야생집 관찰 시작 | "+(freshTrial?"평판 0 · 집과 주변 36칸, 경비 복원 · 야외 보관함 유지":"평판과 배치 유지")+" | 경비 "+pack.size()+"마리 | /guard stop 관찰 종료 | /guard arena 대련장 복귀");
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command cmd,String label,String[] args){
        List<String> choices;
        boolean rush=args.length>1 && (args[0].equalsIgnoreCase("rush") || args[0].equalsIgnoreCase("learn"));
        if(rush)args=java.util.Arrays.copyOfRange(args,1,args.length);
        if(args.length==1 && rush)choices=List.of("1","2","3","4","diamond");
        else if(args.length==1)choices=List.of("1","2","3","4","diamond","rush","learn","raid","neutral","owner","wild","watch","arena","try","note","stop");
        else if(args[0].equalsIgnoreCase("try") && !rush)choices=args.length==2?Arrays.stream(GuardLabScene.Kind.values()).map(GuardLabScene.Kind::id).toList():List.of();
        else if(args[0].equalsIgnoreCase("note") && !rush)choices=args.length==2?List.of("good","odd"):List.of();
        else if(args[0].equalsIgnoreCase("arena") && !rush)choices=args.length==2?List.of("nature","flat"):List.of();
        else if(args[0].equalsIgnoreCase("raid") && !rush){
            int n=args.length-(args.length>2 && GuardLabDiamond.command(args[1])?1:0);
            choices=n==2?args.length==2?List.of("diamond","1","2","3"):List.of("1","2","3"):n==3?List.of("1","2","3","4"):List.of();
        }
        else if(args.length==2 && GuardLabDiamond.command(args[0]))choices=List.of("1","2","3","4","random","bite","sprint","resistance");
        else if(args.length==3 && GuardLabDiamond.command(args[0]) && args[1].matches("[1-4]"))
            choices=List.of("random","bite","sprint","resistance");
        else return List.of();
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(v->v.startsWith(prefix)).toList();
    }
    public boolean onCommand(CommandSender sender,Command cmd,String label,String[] args){
        boolean learned=args.length>0 && args[0].equalsIgnoreCase("learn");
        boolean rush=learned || args.length>0 && args[0].equalsIgnoreCase("rush");
        if(rush){
            args=args.length==1?new String[]{"1"}:java.util.Arrays.copyOfRange(args,1,args.length);
            if(!(sender instanceof Player) || !(GuardLabDiamond.command(args[0]) ||
                    args.length==1 && args[0].matches("[1-4]"))){
                String trial=learned?"learn":"rush";
                sender.sendMessage("/guard "+trial+" [1-4] 또는 /guard "+trial+" diamond [1-4] [random|bite|sprint|resistance]");
                return true;
            }
        }
        String arg=args.length==0?"4":args[0];
        if(player!=null && sender!=player && !(sender instanceof ConsoleCommandSender))return false;
        if(arg.equals("stop")){finish("종료");return true;}
        if(sender instanceof Player p && awaiting==null){
            if(arg.equalsIgnoreCase("try")){play(p,args.length>1?args[1]:null);return true;}
            if(arg.equalsIgnoreCase("note")){
                if(args.length>1)note(p,String.join(" ",java.util.Arrays.copyOfRange(args,1,args.length)));
                else p.sendMessage("/guard note 하고 싶은 말");
                return true;
            }
        }
        if(awaiting!=null){sender.sendMessage("경비 배치를 준비하고 있습니다. 취소는 /guard stop");return true;}
        if(sender instanceof Player p && (arg.equals("wild") || arg.equals("watch") || arg.equals("arena"))){
            try{
                if(arg.equals("arena") && args.length>1){
                    if(args.length>2 || !args[1].matches("nature|flat"))p.sendMessage("/guard arena [nature|flat]");
                    else if(player!=null)p.sendMessage("먼저 /guard stop");
                    else choose(p,args[1].equals("flat"));
                    return true;
                }
                return travel(p,arg);
            }
            catch(Exception e){finish("이동 실패");getLogger().log(java.util.logging.Level.SEVERE,"travel",e);return true;}
        }
        boolean test=sender instanceof ConsoleCommandSender && arg.equals("test");
        boolean neutral=arg.equals("neutral"),owned=arg.equals("owner"),raided=arg.equals("raid");
        // The attackers in iron, or all of them in diamond.
        boolean gems=raided && args.length>1 && GuardLabDiamond.command(args[1]);
        if(gems)args=java.util.Arrays.copyOfRange(args,1,args.length);
        if(raided && (!(sender instanceof Player) || args.length>3 || args.length>1 && !args[1].matches("[1-3]") ||
                args.length>2 && !args[2].matches("[1-4]"))){
            sender.sendMessage("/guard raid [diamond] [습격자 1-3] [내 늑대 1-4]");return true;
        }
        boolean wantsDiamond=GuardLabDiamond.command(arg);
        var order=wantsDiamond?GuardLabDiamond.parse(args):null;
        if(wantsDiamond && (order==null || !(sender instanceof Player))){
            sender.sendMessage(GuardLabDiamond.HELP);return true;
        }
        if(wantsDiamond && diamond==null){sender.sendMessage("다이아 갑옷을 불러올 수 없습니다. 서버 로그를 확인하세요.");return true;}
        if(!test && (!(sender instanceof Player) || !neutral && !owned && !raided && order==null && !arg.matches("[1-4]")))return false;
        if(player!=null){sender.sendMessage("먼저 /guard stop");return true;}
        try {
            arena();
            if(test){
                for(int i=0;i<4;i++)spawn(i,UUID.randomUUID());
                getLogger().info("Guard test: tracked="+pack.size()+" post="+(post.get(pack.values().iterator().next())!=null));
                finish("test");
                return true;
            }
            recording((Player)sender,raided?"RAID":owned?"OWNER":neutral?"NEUTRAL":"DUEL",world);
            preparePlayer(player);
            if(raided){
                int count=args.length>1?Integer.parseInt(args[1]):1,wolves=args.length>2?Integer.parseInt(args[2]):3;
                for(int i=0;i<wolves;i++)spawn(i,null);
                raid=new GuardLabRaid(player,count,gems,nature);
                player.sendMessage("습격 막기 시작 | 곧 "+(gems?"다이아로 무장한 ":"")+(count==1?"누군가":count+"명이")+" 당신을 노리고 옵니다. 늑대 "+wolves+
                        "마리가 당신 편입니다. 직접 싸워도 됩니다. | /guard stop");
            }else if(owned){
                spawn(0,null);
                spawn(1,null);
                player.sendMessage("주인 관찰 시작 | 빨강 옆 두 방향을 ㄴ자로 빠르게 막아 보세요. 빈손 우클릭으로 명령을 바꿀 수 있습니다. | /guard stop");
            }else if(neutral){
                spawn(0,null);
                player.sendMessage("중립 관찰 시작 | 공격하지 않고 앉은 늑대 둘레에 블록을 놓아 보세요 | /guard stop");
            }else{
                if(order==null){
                    for(int i=0;i<Integer.parseInt(arg);i++)spawn(i,player.getUniqueId());
                }else{
                    var names=List.of("빨강","파랑","노랑","초록");
                    var list=new StringJoiner(" · ");
                    for(int i=0;i<order.count();i++){
                        String trait=order.select(java.util.concurrent.ThreadLocalRandom.current());
                        spawn(i,player.getUniqueId(),trait);
                        list.add(names.get(i)+" "+GuardLabDiamond.label(trait)+" III");
                    }
                    player.sendMessage("풀인챈트 다이아 갑옷 | "+list);
                }
                if(rush){
                    for(Wolf w:pack.keySet()){
                        if(!w.addScoreboardTag("trailfang.rush"))throw new IllegalStateException("Cannot set trial tag");
                        if(learned && !w.addScoreboardTag("trailfang.learned"))
                            throw new IllegalStateException("Cannot set learned duel tag");
                        if(learned && pack.size()>1 && !w.addScoreboardTag("trailfang.squad"))
                            throw new IllegalStateException("Cannot set pack movement tag");
                        kits.put(w,(learned?"rush_learn_":"rush_")+kits.getOrDefault(w,"normal"));
                    }
                    player.sendMessage(learned?(pack.size()>1?
                            "학습 돌진 | 무리가 서로 자리를 보며 접근합니다. 기존 돌진은 /guard rush":
                            "학습 돌진 | 훈련한 움직임을 사용합니다. 기존 돌진은 /guard rush"):
                            "돌진 실험 | 좌우로 파고들고 등 뒤 0.5칸을 노립니다. 일반 대련은 /guard 1");
                }
                player.sendMessage(nature!=null?"대련 시작 | 왼쪽은 숲 언덕, 뒤쪽은 강, 오른쪽은 풀밭 | 평지 대련장은 /guard arena flat | /guard stop":
                        "대련 시작 | 오른쪽은 물가, 왼쪽은 계단 | 늑대가 Y="+BASE_Y+" 아래로 떨어지면 링아웃 | /guard stop");
            }
        }catch(Exception e){finish("준비 실패");getLogger().log(java.util.logging.Level.SEVERE,"round",e);}
        return true;
    }
    // Only positive melee events go on the score line. Reflected damage
    // retains its source in the CSV, but neither side landed a melee hit.
    static boolean melee(EntityDamageEvent.DamageCause cause,double amount,boolean byPlayer){
        return amount>0 && (cause==EntityDamageEvent.DamageCause.ENTITY_ATTACK ||
                byPlayer && cause==EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK);
    }
    // Sample the actual impact before knockback. The end-of-tick distance can already be larger.
    // Preserve the event actor (damaged player/raider or outgoing wolf for mobBite).
    private void impact(String event, String actor, String cause, Wolf wolf, LivingEntity target, double amount) {
        var a = wolf.getLocation();
        var b = target.getLocation();
        String[] row = new String[FIELDS.size()];
        Arrays.fill(row, "");
        row[0] = String.valueOf(ticks);
        row[1] = event;
        row[2] = actor;
        row[FIELDS.indexOf("damage")] = String.valueOf(amount);
        row[FIELDS.indexOf("cause")] = cause;
        row[FIELDS.indexOf("version")] = version;
        String victim = id(target);
        row[FIELDS.indexOf("quarry")] = "other".equals(victim) ? target.getType().name() : victim;
        if (a.getWorld() == b.getWorld()) {
            row[FIELDS.indexOf("x")] = String.valueOf(a.getX());
            row[FIELDS.indexOf("y")] = String.valueOf(a.getY());
            row[FIELDS.indexOf("z")] = String.valueOf(a.getZ());
            row[FIELDS.indexOf("quarryPos")] = point(b);
            row[FIELDS.indexOf("targetGap")] = String.valueOf(a.distance(b));
            row[FIELDS.indexOf("targetSight")] = String.valueOf(wolf.hasLineOfSight(target));
            if (reach != null) {
                try {
                    row[FIELDS.indexOf("biteReach")] = String.valueOf(reach.invoke(null, wolf, target));
                } catch (ReflectiveOperationException unavailable) {
                    getLogger().warning("Bite range unavailable. Recording the observed distance only.");
                    reach = null;
                }
            }
        }
        log.println(String.join(",", row));
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageEvent e){
        if(player==null)return;
        Entity source=e instanceof EntityDamageByEntityEvent a?a.getDamager():null;
        boolean bite = source instanceof Wolf && pack.containsKey(source) && melee(e.getCause(),e.getFinalDamage(),false);
        if (bite && e.getEntity() instanceof Mob target && !pack.containsKey(target)) {
            // The victim isn't a recorded participant. Keep this out of the duel and raid scores.
            impact("mobBite",id(source),target.getType().name(),(Wolf)source,target,e.getFinalDamage());
            return;
        }
        if(e.getEntity()!=player && !pack.containsKey(e.getEntity()) &&
                (raid==null || raid.of(e.getEntity())==null))return;
        if(source==null && e.getDamageSource().getDirectEntity() instanceof SulfurCube cube)source=cube;
        if(e.getEntity()==player && pack.containsKey(source) && melee(e.getCause(),e.getFinalDamage(),false))bites++;
        if(source==player && pack.containsKey(e.getEntity()) && melee(e.getCause(),e.getFinalDamage(),true))hits++;
        if(raid!=null)raid.damage(e,source,pack.keySet());
        if (bite && e.getEntity() instanceof LivingEntity target) {
            impact("damage",id(target),e.getCause()+"-"+id(source),(Wolf)source,target,e.getFinalDamage());
            return;
        }
        String attacker = source instanceof Mob mob && !pack.containsKey(mob) ? mob.getType().name() : id(source);
        log.println(ticks+",damage,"+id(e.getEntity())+",,,,,,,,,,,,,"+e.getFinalDamage()+","+e.getCause()+"-"+attacker+",,,,,,,,,,,,,,,"+EMPTY);
    }
    // Observations only. No item or health changes, including when a wolf
    // receives food from its opponent. An interaction alone proves no heal.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void interact(PlayerInteractEntityEvent e){
        if(e.getPlayer()!=player || !pack.containsKey(e.getRightClicked()))return;
        var item=player.getInventory().getItem(e.getHand());
        terrain.action(e.getRightClicked().getLocation().getBlock(),"상호작용 "+id(e.getRightClicked())+" "+item.getType().name());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void heal(EntityRegainHealthEvent e){
        if(player==null || !pack.containsKey(e.getEntity()) || e.getAmount()<=0)return;
        terrain.action(e.getEntity().getLocation().getBlock(),"회복 "+id(e.getEntity())+" "+e.getAmount()+" "+e.getRegainReason().name());
    }
    // FluidData resolves against the world. Do not query across a chunk
    // boundary if the direction computation might load a neighbour.
    private String fluid(LivingEntity e) {
        if(!(e.isInWater() || e.isInLava()))return "";
        World active=e.getWorld();
        Location a=e.getLocation();
        int x=a.getBlockX(),z=a.getBlockZ();
        for(int dx=-1;dx<=1;dx+=2)for(int dz=-1;dz<=1;dz+=2)
            if(!active.isChunkLoaded((x+dx)>>4,(z+dz)>>4))return "";
        var b=a.getBlock();
        if(!b.isLiquid()){
            b=a.clone().subtract(0,.08,0).getBlock();
            if(!b.isLiquid())return "";
        }
        var at=b.getLocation();
        var water=active.getFluidData(at);
        var v=water.computeFlowDirection(at);
        if(!(b.getBlockData() instanceof org.bukkit.block.data.Levelled levels))return "";
        int level=levels.getLevel();
        return b.getType().name()+"|"+level+"|"+b.getY()+"|"+mm(water.computeHeight(at))+
                "|"+mm(v.getX())+"|"+mm(v.getZ())+"|"+mm(v.getY());
    }
    private static long mm(double x){return Math.round(x*1000);}
    // Dyes can change a collar or make both collars identical mid-round.
    private String id(Entity e){
        if(e==player)return "P";
        if(e instanceof SulfurCube)return "SULFUR_CUBE";
        if(e instanceof Wolf w && pack.containsKey(w))return slots.getOrDefault(w,w.getCollarColor().name());
        String raider=raid==null?null:raid.id(e);
        return raider==null?"other":raider;
    }
    // Bukkit's sitting flag is the current pose. The order is a separate
    // read-only observation. Do not infer it from an interaction or a pose.
    private String seatOrder(LivingEntity e){
        if(!(e instanceof Wolf w) || noOrderData || !("WILD".equals(mode) ||
                ("OWNER".equals(mode) || raid!=null) && player.getUniqueId().equals(w.getOwnerUniqueId())))return "";
        try {
            if(handle==null)handle=w.getClass().getMethod("getHandle");
            Object wolf=handle.invoke(w);
            if(ordered==null)ordered=wolf.getClass().getMethod("isOrderedToSit");
            return Boolean.toString((Boolean)ordered.invoke(wolf));
        }catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable){
            noOrderData=true;
            getLogger().warning("Sit order unavailable. Still recording actual poses.");
            return "";
        }
    }
    private String position(LivingEntity e){
        Location a=e.getLocation();
        return ticks+",sample,"+id(e)+","+a.getX()+","+a.getY()+","+a.getZ()+","+e.getHealth();
    }
    private static String point(Location loc) {
        return loc==null?"":loc.getX()+"|"+loc.getY()+"|"+loc.getZ();
    }
    // Optional Paper 26.4 observation. Wet fur alone does not prove an
    // animation is playing. Leave the column blank if it cannot be read.
    private Method wolfHandle;
    private Field shaking;
    private boolean unsupportedShake;
    private String coat(LivingEntity e) {
        if(!(e instanceof Wolf w))return ",,";
        if(!w.isWet())return ",false,false";
        if(unsupportedShake)return ",true,";
        try{
            if(wolfHandle==null)wolfHandle=w.getClass().getMethod("getHandle");
            Object handle=wolfHandle.invoke(w);
            if(shaking==null)shaking=field(handle.getClass(),"isShaking");
            return ",true,"+shaking.getBoolean(handle);
        }catch(ReflectiveOperationException | RuntimeException ex){
            unsupportedShake=true;
            getLogger().warning("Cannot observe shake animation, leaving shaking blank.");
            return ",true,";
        }
    }
    // Goals run on every other tick, so an order from the tick before still stands.
    private String motive(LivingEntity e,Object state) throws ReflectiveOperationException {
        var most=e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        String hp=most==null?"":String.valueOf(most.getValue());
        if(e instanceof Player p)return ",,,,"+hp+",,,"+p.getAttackCooldown();
        String rule="",since="",wait="",quarry="",near="";
        if(state!=null && motive!=null){
            var m=motive.get(state);
            long now=time.getLong(fang);
            if(why.get(m)!=null && now-whyAt.getLong(m)<=2){
                rule=why.get(m).toString();
                since=String.valueOf(now-whySince.getLong(m));
            }
            if(pause.get(m)!=null && now-pausedAt.getLong(m)<=1)wait=pause.get(m).toString();
        }
        if(e instanceof Wolf w && w.getTarget()!=null){
            String name=id(w.getTarget());
            quarry=name.equals("other")?w.getTarget().getType().name():name;
            if(reach!=null)near=String.valueOf(reach.invoke(null,w,w.getTarget()));
        }
        return String.join(",","",rule,since,wait,hp,quarry,near,"");
    }
    private String detail(LivingEntity e,Object state,Location remembered,Location exit) throws ReflectiveOperationException {
        terrain.observe(e);
        var at=e.getLocation();
        var inventory=e.getEquipment();
        String hand="",off="",hook="",caught="",ticksUsed="",armor="",intent="",nav="";
        if(e instanceof Player p) {
            hand=inventory.getItemInMainHand().getType().name();
            off=inventory.getItemInOffHand().getType().name();
            ticksUsed=String.valueOf(p.hasActiveItem()?p.getActiveItemUsedTime():0);
            var h=p.getFishHook();
            if(h!=null && h.isValid()){
                hook=point(h.getLocation());
                if(h.getHookedEntity()!=null)caught=id(h.getHookedEntity());
            }
        } else if(e instanceof Wolf w) {
            var body=inventory.getItem(EquipmentSlot.BODY);
            if(body.getType().isAir())armor="0";
            else if(body.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable item){
                int max=item.hasMaxDamage()?item.getMaxDamage():body.getType().getMaxDurability();
                armor=String.valueOf(Math.max(0,max-item.getDamage()));
            }
            var path=w.getPathfinder().getCurrentPath();
            if(path!=null)nav=point(path.getFinalPoint());
            if(state!=null && remembered!=null){
                var order=stride.get(state);
                var kind=strideKind.get(order);
                if(kind!=null && remembered==strideGoal.get(order))intent=kind.toString();
            }
        }
        String risk="",other="",self="",center="";
        if(state!=null && blast!=null) {
            var decision=blast.get(state);
            if(decision!=null && assessed.getLong(decision)==time.getLong(fang)){
                var source=(org.bukkit.util.Vector)origin.get(decision);
                risk=advance.getBoolean(decision)?"PASS":"AVOID";
                other=Double.toString(attackerCost.getDouble(decision));
                self=Double.toString(guardCost.getDouble(decision));
                if(source!=null)center=source.getX()+"|"+source.getY()+"|"+source.getZ();
            }
        }
        return String.join(",",String.valueOf(at.getYaw()),String.valueOf(at.getPitch()),hand,intent,
                String.valueOf(e.getFireTicks()),armor,point(exit),nav,String.valueOf(e.getNoDamageTicks()),
                off,String.valueOf(e.getRemainingAir()),at.getBlock().getType().name(),ticksUsed,hook,
                String.valueOf(e.getVelocity().length()),caught,String.valueOf(e.isInLava()),
                String.valueOf(e instanceof Player p && p.isSprinting()),
                String.valueOf(e instanceof Player p && p.isSneaking()),risk,other,self,center)+","+observation(e,state,remembered)+","+fluid(e)+","+
                (e==player?mode:"")+","+seatOrder(e)+standing(e)+","+(e==player?getPluginMeta().getVersion():"")+","+
                kits.getOrDefault(e,"")+","+(e instanceof Wolf w && pack.get(w)!=null?
                        String.valueOf(diveActive.getBoolean(diving.get(pack.get(w)))):"")+coat(e)+motive(e,state)+decisions(e);
    }
    private int outs;
    private void ringOut(Wolf w){
        String slot=id(w);
        String name=switch(slot){
            case "RED" -> "빨강";
            case "BLUE" -> "파랑";
            case "YELLOW" -> "노랑";
            case "GREEN" -> "초록";
            default -> slot;
        };
        Location at=w.getLocation();
        log.println(ticks+",ringout,"+slot+","+at.getX()+","+at.getY()+","+at.getZ()+","+w.getHealth()+
                ",".repeat(10)+"BELOW_ARENA"+",".repeat(15)+version+EMPTY);
        outs++;
        player.sendMessage(name+" 링아웃 | "+ticks+"틱 | 경기장 아래로 떨어졌습니다.");
        slots.remove(w);
        dismiss(w);
    }
    // Record only uncancelled jump events. A nearby steering request
    // identifies the intended pad. Later ground samples confirm landing.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void jump(com.destroystokyo.paper.event.entity.EntityJumpEvent event){
        if(player==null || log==null || !(event.getEntity() instanceof Wolf wolf) || !pack.containsKey(wolf))return;
        Location pad=null;
        Object state=states.get(pack.get(wolf));
        if(state!=null && footstep!=null)try{
            Object foot=footstep.get(state);
            long age=time.getLong(fang)-jumped.getLong(foot);
            if(age>=0 && age<=1)pad=(Location)landing.get(foot);
        }catch(IllegalAccessException unavailable){footstep=null;}
        var at=wolf.getLocation();
        String goal=pad==null?",,":pad.getX()+","+pad.getY()+","+pad.getZ();
        log.println(ticks+",jump,"+id(wolf)+","+at.getX()+","+at.getY()+","+at.getZ()+","+wolf.getHealth()+
                ",".repeat(10)+(pad==null?"JUMP":"JUMP_WITH_PAD")+",".repeat(8)+goal+",".repeat(5)+version+EMPTY);
    }
    @EventHandler public void sample(ServerTickEndEvent event){
        try {
            if(awaiting!=null)beginWild();
            if(player==null)return;
            boolean wildMode="WILD".equals(mode);
            if(player.getWorld()!=(wildMode?wild.world():world) || wildMode &&
                    (Math.abs(player.getLocation().getX()-28)>96 || Math.abs(player.getLocation().getZ()-10)>96)){
                finish("관찰 구역을 벗어났습니다");return;
            }
            if(wildMode){
                if(ticks==60)wild.release();
                if(ticks<60 || ticks%5==0)refreshResidents();
                confirmSeats();
            }
            if(scene!=null)scene.tick(ticks,raid,pack.keySet());
            if(raid!=null)raid.tick(ticks,pack.keySet());
            if(player==null)return;
            int alive=0,chasing=0,wet=0,back=0;
            long now=time.getLong(fang);
            log.println(position(player)+",,,"+player.isInWater()+",,,,,,,,"+
                    (player.hasActiveItem()?player.getActiveItem().getType():"-")+","+player.isBlocking()+",,,,,,,,,,,,"+crystalPositions()+","+version+","+detail(player,null,null,null));
            for(var members=pack.entrySet().iterator();members.hasNext();){
                var entry=members.next();
                Wolf w=entry.getKey();
                if(!w.isValid() || w.getWorld()!=player.getWorld())continue;
                Object c=entry.getValue();
                Object m=maneuvers.get(c),s=states.get(c);
                Location g=s==null?null:(Location)goal.get(s);
                boolean target=raid!=null?raid.of(w.getTarget())!=null:w.getTarget()==player, fleeing=retreat.getBoolean(c);
                // Score only temporary duel participants. Keep the final
                // measured position even for the last wolf of the round.
                boolean out="DUEL".equals(mode) && w.getLocation().getY()<base();
                if(!out)alive++;
                if(!out && target)chasing++;
                if(!out && w.isInWater())wet++;
                if(!out && fleeing)back++;
                log.println(position(w)+","+target+","+w.hasLineOfSight(player)+","+w.isInWater()+","+w.isSitting()
                    +","+fleeing+","+returning.getBoolean(c)+","+(post.get(c)!=null)+","+w.getPathfinder().hasPath()+",,,,,"
                    +w.isOnGround()+","+w.isUnderWater()+","+w.getFireTicks()+","+Math.max(0,nextAttack.getLong(c)-now)+","
                    +(m==null?0:Math.max(0,restUntil.getLong(m)-now))+","+(g==null?",,":g.getX()+","+g.getY()+","+g.getZ())+","
                    +evading.getBoolean(motion.get(c))+","+(escape.get(c)!=null)+","
                    +w.getLocation().subtract(0,.08,0).getBlock().getType()+",,,"+detail(w,s,g,(Location)escape.get(c)));
                if(out){ringOut(w);members.remove();}
            }
            if(raid!=null)for(var r:raid.standing())log.println(raider(r));
            terrain.sample();
            if(++ticks%10==0 && !defeated){
                if(log.checkError())throw new IOException("CSV write failed");
                String clock="경과 "+ticks/1200+"분 "+ticks/20%60+"초";
                player.sendActionBar(Component.text(raid!=null?clock+"  습격자 체력 "+raid.health()+"  늑대 "+alive+"  쫓는 늑대 "+chasing+
                    "  늑대 물기 "+raid.bites+"  내 타격 "+raid.hits+"  내가 맞음 "+raid.struck:clock+"  생존 "+alive+"  표적 "+chasing+"  입수 "+wet+
                    "  후퇴 "+back+"  물림 "+bites+"  타격 "+hits+(outs==0?"":"  링아웃 "+outs)+(wildMode?"  평판 "+reputation.invoke(null,player,wild.keeper()):"")));
            }
            if(defeated)finish("패배",true);
            else if(raid!=null){if(raid.over())finish("지켜냈습니다");}
            else if(!wildMode && alive==0 && (scene==null || !scene.lasts()))finish("DUEL".equals(mode)?"승리":"관찰 종료");
        }catch(Exception e){finish("기록 오류");getLogger().log(java.util.logging.Level.SEVERE,"sample",e);}
    }
    @EventHandler public void quit(PlayerQuitEvent e){if(e.getPlayer()==player || e.getPlayer()==awaiting)finish("접속 종료");}
    private String raider(GuardLabRaider r){
        var p=r.player;
        var at=p.getLocation();
        return ticks+",raider,"+id(p)+","+at.getX()+","+at.getY()+","+at.getZ()+","+p.getHealth()+",,,"+p.isInWater()+",".repeat(7)+
                r.style+"-"+r.state()+",,,"+p.isOnGround()+",".repeat(12)+version+","+at.getYaw()+","+at.getPitch()+","+
                p.getInventory().getItemInMainHand().getType()+",".repeat(LOADOUT-2)+(r.gems?"diamond":"iron")+",".repeat(EXTRA.split(",").length-1-LOADOUT)+p.getAttackCooldown()+PADDING;
    }
    @EventHandler public void death(PlayerDeathEvent e){
        if(raid!=null && raid.of(e.getEntity())!=null){
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
        if(e.getEntity()==player){
            // Preserve the remaining personal kit without also dropping copies.
            if("WILD".equals(mode)){e.setKeepLevel(true);e.setDroppedExp(0);}
            e.setKeepInventory(true);
            e.getDrops().clear();
            // Keep the wild recording through the end of this same tick.
            // A blast can change standing and kill the visitor between samples.
            if("WILD".equals(mode))defeated=true;
            else finish("패배",true);
        }
    }
    @EventHandler public void drop(EntityDeathEvent e){if(!"WILD".equals(mode) && pack.containsKey(e.getEntity()))e.getDrops().clear();}
    public void onDisable(){if(wild!=null)wild.shutdown();finish("서버 종료");}
    // A practice wolf that is taken away did not die or go missing.
    // Without this it stays on the player's own wolf list.
    private void dismiss(Wolf w){
        if(forget!=null)try{forget.invoke(roster,w);}
        catch(ReflectiveOperationException e){getLogger().log(java.util.logging.Level.WARNING,"Practice wolf stays listed",e);}
        w.remove();
    }
    private void finish(String why){
        finish(why,false);
    }
    private void finish(String why,boolean afterAttack){
        var raiders=raid;
        raid=null;
        var played=scene;
        if(player!=null && raiders!=null)player.sendMessage(why+" | "+ticks/20+"초  내가 맞음 "+raiders.struck+"  늑대 물기 "+raiders.bites+
                "  내 타격 "+raiders.hits+"  남은 늑대 "+pack.keySet().stream().filter(w->w.isValid() && !w.isDead()).count()+
                "  남은 습격자 "+raiders.left()+(raiders.styles().isEmpty()?"":" | "+raiders.styles()));
        else if(player!=null)player.sendMessage(why+" | "+ticks+"틱  물림 "+bites+"  타격 "+hits+(outs==0?"":"  링아웃 "+outs));
        player=null;
        if(awaiting!=null){awaiting=null;wild.release();}
        if(terrain!=null)terrain.close();
        if(log!=null){
            log.println(ticks+",end,P,,,,,,,,,,,,,,"+why+",,,,,,,,,,,,,,,"+version+EMPTY);
            log.close();log=null;
        }
        var remaining="WILD".equals(mode)?List.<Wolf>of():List.copyOf(pack.keySet());
        if("WILD".equals(mode)){wild.release();crystals.removeIf(c->c.getWorld()!=world);}
        pack.clear();slots.clear();kits.clear();mode=null;freshTrial=false;defeated=false;
        Runnable leave=()->{
            remaining.forEach(this::dismiss);
            if(raiders!=null)raiders.close();
            if(played!=null)played.clean();
        };
        if(played!=null){
            played.close();
            lastScene=played.kind;
            scene=null;
            played.ask();
        }
        if(afterAttack)Bukkit.getScheduler().runTask(this,leave);
        else leave.run();
    }
}
