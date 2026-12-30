package probe;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** One fight per generated sector, on a fresh copy of the survey world.
 * There is deliberately no arena builder or cleanup of flowing water. */
public final class RidgeProbe extends JavaPlugin implements Listener {
    private final int size=Integer.getInteger("lab.pack"), run=Integer.getInteger("lab.offset",0);
    private final int escort=Integer.getInteger("lab.escort",0);
    private final String firstSide=System.getProperty("lab.parity","");
    private final boolean parity=!firstSide.isEmpty(),hostOpens=firstSide.equals("host");
    private final String meeting=System.getProperty("lab.meeting","");
    private final boolean engage=meeting.equals("engage");
    private final boolean rivalGuards=engage||meeting.equals("posts")||meeting.equals("both")||meeting.equals("duel");
    private final boolean exchange=engage||meeting.equals("reply")||meeting.equals("duel");
    private final boolean spar=Boolean.getBoolean("lab.spar");
    private final boolean openingOnly=exchange&&!spar&&!engage||meeting.equals("opener")||meeting.equals("both");
    private final boolean limited=Boolean.getBoolean("lab.limited");
    private final int limit=Integer.getInteger("lab.span",640);
    private final String style=System.getProperty("lab.pattern");
    private final boolean offline=Boolean.getBoolean("lab.offline");
    private final boolean feral=Boolean.getBoolean("lab.feral");
    private final boolean strong=style.equals("wild")||style.equals("switch")||style.equals("vacant");
    private final boolean remote=offline||strong;
    private final Map<String,Site> areas=new LinkedHashMap<>();
    private final List<Round> rounds=new ArrayList<>();
    private final Map<UUID,Round> registry=new HashMap<>();
    private final Map<Long,Round> flow=new HashMap<>();
    private PrintWriter summary,hits,trace,levels,signals,lifecycle;
    private final String change=System.getProperty("lab.change","");
    private final boolean keepGear=change.equals("return")||change.equals("steady");
    private final boolean keepChasing=change.equals("disarm")||change.equals("steady");
    private PrintWriter decision;
    // Passive observer for active pack encounters. Called at MONITOR after TrailFang.
    // Read existing assignments; never ask the pack to plan or create a target.
    private PrintWriter coverLog, swordLog, sparLog, turnLog, gateLog;

    private void listenGate(String head)throws IOException,ReflectiveOperationException{
        var type=CoverRead.plugin.getClass();
        var relation=Class.forName(type.getPackageName()+".PackRelations",false,type.getClassLoader());
        java.lang.reflect.Field field;
        try{field=CoverRead.field(relation,"gateObserver");}
        catch(NoSuchFieldException ordinary){return;}
        gateLog=writer("gate.csv.gz");
        gateLog.println(head+"tick,attacker,nextDog,guard,retained,gap,reach");
        java.util.function.Consumer<Object[]> sink=c->{
            Wolf first=(Wolf)c[0];
            Round r=registry.get(first.getUniqueId());
            if(t<1||r==null||r.finished)return;
            int a=r.who(first),b=r.who((Wolf)c[1]),w=r.who((Wolf)c[2]);
            if(a==b||!(r.defender(w)&&r.rival(a)&&r.rival(b)||r.rival(w)&&r.defender(a)&&r.defender(b)))
                throw new AssertionError("Illegal second attacker");
            gateLog.println(r.prefix+t+","+a+","+b+","+w+","+((boolean)c[3]?1:0)+","+
                    q((double)c[4])+","+q((double)c[5]));
        };
        field.set(null,sink);
    }

    // Only disposable order trials publish a hook. Plain repetitions and
    // movement trials deliberately have no hook and need no turn log.
    private void listenTurns(String head)throws IOException,ReflectiveOperationException{
        var type=CoverRead.plugin.getClass();
        var relation=Class.forName(type.getPackageName()+".PackRelations",false,type.getClassLoader());
        java.lang.reflect.Field observer;
        try{observer=CoverRead.field(relation,"angleObserver");}
        catch(NoSuchFieldException ordinary){return;}
        turnLog=writer("turns.csv.gz");
        turnLog.println(head+"tick,action,dog,first,chosen,cosFirst,cosChosen,options,weak,age");
        java.util.function.Consumer<Object[]> sink=decision->{
            Wolf dog=(Wolf)decision[1];
            Round r=registry.get(dog.getUniqueId());
            if(t<1||r==null||r.finished)return;
            int i=r.who(dog),a=r.who((Wolf)decision[2]),b=r.who((Wolf)decision[3]);
            if(!(r.defender(i)&&r.rival(a)&&r.rival(b)||r.rival(i)&&r.defender(a)&&r.defender(b)))
                throw new AssertionError("Decision across rounds or allies");
            double x=(double)decision[4],y=(double)decision[5];
            turnLog.println(r.prefix+t+","+decision[0]+","+i+","+a+","+b+","+
                    (Double.isFinite(x)?q(x):"")+","+(Double.isFinite(y)?q(y):"")+","+
                    decision[6]+","+((boolean)decision[7]?1:0)+","+decision[8]);
        };
        observer.set(null,sink);
    }
    private TickCost timing;
    private static final class CoverRead {
        private static final Object plugin=Bukkit.getPluginManager().getPlugin("TrailFang");
        private static final Map<?,?> orders;
        private static final java.lang.reflect.Field clock,pet,end,response;
        static java.lang.reflect.Field field(Class<?> c,String name)throws ReflectiveOperationException{
            var f=c.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }
        static {
            try{
                var type=plugin.getClass();
                var owner=Class.forName(type.getPackageName()+".PackRelations",false,type.getClassLoader());
                var hit=Class.forName(owner.getName()+"$Hit",false,type.getClassLoader());
                clock=field(type,"time");
                orders=(Map<?,?>)field(owner,"fights").get(null);
                pet=field(hit,"pet");
                end=field(hit,"end");
                response=field(hit,"response");
            }catch(ReflectiveOperationException e){throw new AssertionError(e);}
        }
        static int witnesses(List<Wolf> group, Wolf source){
            int mask=0;
            try{
                long now=clock.getLong(plugin);
                for(int i=0;i<group.size();i++){
                    var w=group.get(i);
                    if(!w.isValid()||w.isDead())continue;
                    var state=GuardRead.state(w);
                    Object order=state==null?null:orders.get(state);
                    if(order!=null && end.getLong(order)==now+80
                            && source.getUniqueId().equals(pet.get(order))
                            && response.get(order).toString().equals("COVER"))mask|=1<<i;
                }
            }catch(ReflectiveOperationException e){throw new AssertionError(e);}
            if(Integer.bitCount(mask)>(Boolean.getBoolean("lab.screenTrial")?4:2))throw new AssertionError("Too many assignments for one attack");
            return mask;
        }
    }

    private final boolean rivalPlate=Boolean.getBoolean("lab.rivalPlate");
    private final boolean armorTrial=Boolean.getBoolean("lab.armorTrial");
    private PrintWriter plating,posture;
    private final boolean barding=Boolean.getBoolean("lab.barding");
    private final String support=System.getProperty("lab.support","none");
    private final boolean teamTrial=!offline && (barding||!support.equals("none"));
    private final boolean inspect=Boolean.getBoolean("lab.inspect");
    private final String coat=System.getProperty("lab.coat","netherite");
    private int t=-72,initial;
    private World world;

    private static int q(double v){return (int)Math.round(v*1000);}
    private static PrintWriter writer(String file)throws IOException{
        OutputStream out=Files.newOutputStream(Path.of("lab-"+file));
        if(file.endsWith(".gz"))out=new GZIPOutputStream(out);
        return new PrintWriter(new BufferedWriter(new OutputStreamWriter(out,StandardCharsets.US_ASCII)));
    }
    private static boolean live(LivingEntity e){return e.isValid()&&!e.isDead();}

    private final class Site {
        final String id;
        final int dx,dz;
        final List<Location> pads=new ArrayList<>();
        Location home,far;

        Site(String id,int dx,int dz){this.id=id;this.dx=dx;this.dz=dz;}

        void load(){
            home=pads.getFirst();
            int x=home.getBlockX(),z=home.getBlockZ();
            for(int i=(x-29)>>4;i<=(x+29)>>4;i++)for(int j=(z-29)>>4;j<=(z+29)>>4;j++)
                world.getChunkAt(i,j).addPluginChunkTicket(RidgeProbe.this);
            // Remove unrelated animals, never blocks or obstacles.
            for(Entity v:world.getNearbyEntities(home,32,48,32))
                if(v instanceof Mob)v.remove();
            for(Location a:pads){
                if(!RidgeSurvey.solid(a.getBlock().getRelative(BlockFace.DOWN))||!a.getBlock().isPassable()
                        ||a.getBlock().isLiquid()||!a.getBlock().getRelative(BlockFace.UP).isPassable())
                    throw new AssertionError("World differs from survey "+id+" "+a);
            }
            if(!remote)return;
            far=RidgeSurvey.remote(world,x,z,dx,dz);
            if(far==null)throw new AssertionError("No remote surface for "+id);
        }
    }

    @Override public void onEnable(){
        try{
            for(World v:Bukkit.getWorlds()){
                RidgeSurvey.conditions(v);
                v.setAutoSave(false);
                v.setGameRule(GameRules.SPAWNER_BLOCKS_WORK,false);
                v.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION,false);
                v.setGameRule(GameRules.MOB_DROPS,false);
                if(v.getEnvironment()==World.Environment.NORMAL)world=v;
            }
            if(world==null||world.getSeed()!=Long.getLong("ridge.seed")||!world.canGenerateStructures())
                throw new IllegalArgumentException("Not the survey world");
            world.setDifficulty(Difficulty.NORMAL);
            var wanted=List.of(System.getProperty("lab.lanes","all").split(","));
            for(String line:Files.readAllLines(Path.of("layout.csv"))){
                if(line.startsWith("area,"))continue;
                var a=line.split(",");
                if(!wanted.contains("all")&&!wanted.contains(a[0]))continue;
                var site=areas.computeIfAbsent(a[0],s->new Site(s,Integer.parseInt(a[2]),Integer.parseInt(a[3])));
                if(site.pads.size()!=2+Integer.parseInt(a[10]))throw new AssertionError("Misordered pads");
                site.pads.add(new Location(world,Integer.parseInt(a[11])+.5,Integer.parseInt(a[12]),Integer.parseInt(a[13])+.5));
            }
            if(areas.isEmpty())throw new AssertionError("No sites");
            if(Boolean.getBoolean("lab.timing"))timing=new TickCost();
            summary=writer("results.csv");
            hits=writer("hits.csv.gz");
            trace=writer("tracks.csv.gz");
            levels=writer("water.csv.gz");
            lifecycle=writer("lifecycle.csv.gz");
            String head="seed,area,run,style,team,";
            lifecycle.println(head+"tick,slot,event,chunkX,chunkZ");
            if(spar){
                if(!parity||!exchange||!support.equals("fight"))throw new IllegalArgumentException("Bad sparring mode");
                sparLog=writer("spar.csv.gz");
                sparLog.println(head+"tick,actor,lead,target,turn,charge,decision,front");
            }
            if(Boolean.getBoolean("lab.observeSword")){
                swordLog=writer("sword.csv.gz");
                swordLog.println(head+"tick,decision,aim,front,aimGap,frontGap");
            }
            if(Boolean.getBoolean("lab.observeCover") && teamTrial && !offline && escort>0 && Bukkit.getPluginManager().getPlugin("TrailFang")
                    .getPluginMeta().getVersion().equals("3.90.1")){
                coverLog=writer("cover.csv.gz");
                coverLog.println(head+"tick,victim,source,hp,wounded,orderMask,gap");
                if(Boolean.getBoolean("lab.screenTrial")){
                    listenTurns(head);
                    listenGate(head);
                }
            }
            if(!change.isEmpty()){
                if(!offline || escort==0 || !style.equals("switch"))throw new AssertionError("Invalid change trial");
                decision=writer("change.csv.gz");
                decision.println(head+"tick,policy,pieces,hand,towardPost,gap,nearest");
            }
            if(armorTrial){
                plating=writer("armor.csv.gz");
                plating.println(head+"tick,slot,event,value,source");
                if(offline){
                    posture=writer("posture.csv.gz");
                    posture.println(head+"tick,slot,seated,post,foe");
                }
            }
            summary.println(head+"tick,outcome,deaths,ownerDead,enemyDead,ownerHp,enemyHp,wolfHp,firstBite,bites,biteDamage,ownerHits,ownerDamage,ownerFall,enemyFall,dogHits,sweeps,dogDamage,dogFall,drown,lava,ports,wet,river,bucket,slow,stuck,flowStuck,splashHits,splashDamage,wolfTicks,ownerWalk,enemyWalk,ownerInput,enemyInput,attempt,pour,picked,flowCount,peakWet,away,longest,homeTicks,empty,pressure,exile,return,bitesAfter,invalid,checked,hid,returned,afterReturn,environmentKills,afterOwner"+(limited?",delayed,capped,offTarget":"")+(teamTrial?",helper,barding,helperStrikes,helperHits,helperHp,blockedByPack,helperWolf,broken":"")+(offline?",feral,logout,absenceChecks,maxRange,tracking,firstLock,biters":"")+(escort>0?",escort,escortDeaths,escortHp,guardWolfHits,escortWolfHits,guardWolfDmg,escortWolfDmg,firstCross,firstRetaliation,guardWolfTicks,escortWolfTicks,escortChecks,escortMoving,escortOther,friendly,blocked,escortTeleports,guardPlayerHits,bladeDamage,guardLoss,escortLoss,guardOnGuard,escortOnEscort,guardBiters,escortBiters":"")+(support.equals("defend")||spar?",petStrikes,petBlocks":"")
                    +(meeting.isEmpty()?"":",rivalGuards,openingOnly,rivalSeated,rivalOnOwner,rivalElsewhere,rivalRose,firstRise,firstAim")+(parity?",ironPair,hostOpens":""));
            hits.println(head+"tick,victim,source,type,damage,x,y,z,wet,placed");
            trace.println(head+"tick,slot,x,y,z,hp,wet,placed,ground,target,why");
            levels.println(head+"tick,x,y,z,action");
            if(inspect){
                signals=writer("windows.csv.gz");
                signals.println(head+"tick,slot,d,xz,dy,sight,reach,sword,target,wait,attempt,grace,speed,wet,placed,ground,why,pause,hp,foeHp,cool,ownerGap,rush");
            }
            Bukkit.getPluginManager().registerEvents(this,this);
            Bukkit.getScheduler().runTaskTimer(this,this::step,24,1);
        }catch(Throwable e){fail(e);}
    }

    private void fail(Throwable e){
        getLogger().log(java.util.logging.Level.SEVERE,"RIDGE_FAIL",e);
        Bukkit.getScheduler().cancelTasks(this);
        Bukkit.shutdown();
    }
    private void step(){
        try{
            if(initial<areas.size()){
                new ArrayList<>(areas.values()).get(initial++).load();return;
            }
            // The last completed server tick belongs to the previous call.
            // Do not report setup, teardown or a partially observed final tick.
            if(timing!=null && t>0)timing.read(areas.size(),style,t);
            t++;
            if(t==-71){
                Bukkit.getServerTickManager().setTickRate(Integer.getInteger("lab.rate",80));
                for(Site site:areas.values())rounds.add(new Round(site));
            }
            boolean done=true;
            for(var row:rounds) {
                if(row.finished)continue;
                row.play();done&=row.finished;
            }
            if(!done)return;
            for(PrintWriter f:List.of(summary,hits,trace,levels,lifecycle)){
                f.close();if(f.checkError())throw new IOException("output");
            }
            if(sparLog!=null){sparLog.close();if(sparLog.checkError())throw new IOException("spar");}
            if(swordLog!=null){swordLog.close();if(swordLog.checkError())throw new IOException("sword");}
            if(coverLog!=null){coverLog.close();if(coverLog.checkError())throw new IOException("cover");}
            if(decision!=null){decision.close();if(decision.checkError())throw new IOException("change");}
            if(armorTrial){plating.close();if(plating.checkError())throw new IOException("armor");}
            if(posture!=null){posture.close();if(posture.checkError())throw new IOException("posture");}
            if(inspect){signals.close();if(signals.checkError())throw new IOException("windows");}
            if(turnLog!=null){turnLog.close();if(turnLog.checkError())throw new IOException("turns");}
            if(gateLog!=null){gateLog.close();if(gateLog.checkError())throw new IOException("gate");}
            if(timing!=null)timing.save();
            getLogger().info("RIDGE_OK "+rounds.size()+" "+run+" "+style+" "+size);
            Bukkit.getScheduler().cancelTasks(this);
            // All captures are closed. These synthetic accounts and the
            // world are disposable. Saving 32 player files on this tick
            // can stall shutdown when several test servers share a disk.
            // The measured logout at -12 still follows the normal path.
            for (var r:rounds) {
                r.enemy.bukkit.setPersistent(false);
                r.enemy.leave();
                if(!offline){
                    r.owner.bukkit.setPersistent(false);
                    r.owner.leave();
                }
            }
            Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,80);
        }catch(Throwable e){fail(e);}
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void logout(org.bukkit.event.player.PlayerQuitEvent e){
        if(!offline)return;
        var match=registry.get(e.getPlayer().getUniqueId());
        if(match!=null && match.owner.bukkit==e.getPlayer())match.loggedOut++;
    }
    // Observation only. An entity can be removed from the world's
    // current population without having died (e.g. a shelter unload).
    private void logLife(Entity entity,String action){
        if(t<1 || !(entity instanceof Wolf))return;
        Round match=registry.get(entity.getUniqueId());
        if(match==null||match.finished)return;
        int slot=match.who(entity);
        if(slot<0)return;
        Location at=entity.getLocation();
        // Armor can take the entire blow after EntityDamageEvent. Count
        // the two camps' actual deaths when measuring offline plated packs.
        if(offline && armorTrial && action.equals("DIED")){
            if(slot<size)match.guardLoss++;else match.escortLoss++;
        }
        lifecycle.println(match.prefix+t+","+slot+","+action+","+(at.getBlockX()>>4)+","+(at.getBlockZ()>>4));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void died(org.bukkit.event.entity.EntityDeathEvent e){logLife(e.getEntity(),"DIED");}
    @EventHandler(priority=EventPriority.MONITOR)
    public void removed(org.bukkit.event.entity.EntityRemoveEvent e){logLife(e.getEntity(),"REMOVE_"+e.getCause());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void unloaded(org.bukkit.event.world.EntitiesUnloadEvent e){
        if(t>0)for(Entity entity:e.getEntities())logLife(entity,"UNLOAD");
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void loaded(org.bukkit.event.world.EntitiesLoadEvent e){
        if(t>0)for(Entity entity:e.getEntities())logLife(entity,"LOAD");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageEvent e){
        Round r=registry.get(e.getEntity().getUniqueId());
        if(r!=null&&!r.finished && t>=1 && e.getFinalDamage()>0)r.hit(e);
        if(armorTrial && t>=1 && r!=null && !r.finished && e.getFinalDamage()==0 && e.getDamage()>0
                && e.getEntity() instanceof Wolf w && e instanceof EntityDamageByEntityEvent contact
                && w.getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.BODY).getType()==Material.WOLF_ARMOR){
            // Keep separate: a zero HP event with a coat is not a damaging bite.
            plating.println(r.prefix+t+","+r.who(w)+",ZERO,"+q(e.getDamage())+","+r.who(contact.getDamager()));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleported(EntityTeleportEvent e){
        Round r=registry.get(e.getEntity().getUniqueId());
        if(r!=null && !r.finished && t>0 && e.getEntity() instanceof Wolf){
            if(r.rival(r.who(e.getEntity())))r.escortTeleports++;else r.ports++;
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void follow(BlockFromToEvent e){
        if(t<1 || e.getBlock().getWorld()!=world || e.getBlock().getType()!=Material.WATER)return;
        Round r=flow.get(e.getBlock().getBlockKey());
        if(r==null || r.finished || e.getToBlock().getType()==Material.WATER)return;
        r.note(e.getToBlock(),"SPREAD");
    }

    private final class Round {
        final Site a;
        final Fake owner,enemy;
        final String prefix;
        final Map<UUID,Integer> actors=new HashMap<>();
        final List<Wolf> pack=new ArrayList<>();
        final List<BiteMeter> meters=new ArrayList<>();
        final BitSet hid=new BitSet(),returned=new BitSet();
        int afterReturn,environmentKills,afterOwner;
        final double[] xs=new double[size],zs=new double[size];
        Vec3 ow,ew;
        Location lastO,lastE;
        ItemStack[] backup;
        Block source,wish;
        final Random rng;
        final int side,period,rush,zig;
        boolean finished,closing;
        double travelO,travelE;
        int nextSwing,fill,attempt,pour,picked,movingO,movingE,flowCount,ports,invalid,checks,
                first=-1,bites,bitten,ownerHits,ownerDamage,ownerFall,enemyFall,dogHits,sweeps,dogDamage,
                dogFall,drown,lava,wet,river,bucket,slow,stuck,flowStuck,splashHits,splashDamage,
                ticks,peakWet,away,longest,homeTicks,empty,pressure,exile=-1,back=-1,bitesAfter,
                nextBucket,bucketAt,opened;
        Round(Site site)throws Exception{
            a=site;
            prefix=world.getSeed()+","+a.id+","+run+","+style+","+size+",";
            int index=Integer.parseInt(a.id.substring(1));
            int uid=1000*(1+run)+index;
            rng=new Random(world.getSeed()+run*132241L+index*7231L);
            side=rng.nextBoolean()?1:-1;
            period=135+rng.nextInt(49);rush=55+rng.nextInt(26);zig=20+rng.nextInt(17);
            nextBucket=7+rng.nextInt(14);
            Location h=remote?a.far:a.home;
            Location f=remote?a.home:a.pads.get(1);
            owner=new Fake(new UUID(7812,uid),"Scout"+uid,world,h.getX(),h.getY(),h.getZ());
            enemy=new Fake(new UUID(7823,uid),"Trail"+uid,world,f.getX(),f.getY(),f.getZ());
            register(owner.bukkit,-2);register(enemy.bukkit,-1);
            owner.onMotion=v->ow=v;enemy.onMotion=v->ew=v;
            dress(owner,"IRON_",false);
            if(!support.equals("none"))owner.bukkit.getInventory().setItem(0,ItemStack.of(Material.IRON_SWORD));
            dress(enemy,parity||coat.equals("iron")?"IRON_":"NETHERITE_",strong);
            var inv=enemy.bukkit.getInventory();
            var sword=ItemStack.of(parity?Material.IRON_SWORD:Material.NETHERITE_SWORD);
            if(strong)sword.addEnchantment(Enchantment.SWEEPING_EDGE,3);
            inv.setItem(0,sword);
            if(!parity)inv.setItem(1,ItemStack.of(Material.WATER_BUCKET));
            inv.setHeldItemSlot(0);
            lastO=h;lastE=f;
        }

        // The second player's wolves follow their owner or sit on genuine guard duty.
        // Never seed grudges, force targets or suppress collisions. An escort
        // in front of its owner's sword can waste a real chance to attack.
        final List<Wolf> opposing=new ArrayList<>();
        final List<Location> starts=new ArrayList<>();
        final List<BiteMeter> opposingMeters=new ArrayList<>();
        int rivalSeated,rivalOnOwner,rivalElsewhere,firstRise=-1,firstAim=-1;
        final BitSet risen=new BitSet();
        int guardWolfHits,escortWolfHits,guardWolfDmg,escortWolfDmg,firstCross=-1,
                firstRetaliation=-1,guardWolfTicks,escortWolfTicks,escortChecks,escortMoving,escortOther,
                friendly,blocked,escortTeleports,guardPlayerHits,bladeDamage,
                guardLoss,escortLoss,guardOnGuard,escortOnEscort;
        final BitSet guardBiters=new BitSet(),escortBiters=new BitSet();
        boolean rival(int k){return k>=size && k<size+escort;}
        boolean defender(int k){return k>=0 && k<size;}

        void bringEscorts(){
            record Tile(Location pad,double cost) {}
            List<Tile> options=new ArrayList<>();
            var h=offline?a.home:enemy.bukkit.getLocation();
            for(int i=-10;i<=10;i++)for(int j=-10;j<=10;j++){
                double distance=Math.hypot(i,j);
                if(distance<2.3 || distance>10)continue;
                double behind=i*a.dx+j*a.dz;
                int x=h.getBlockX()+i,z=h.getBlockZ()+j;
                if(!world.isChunkLoaded(x>>4,z>>4))continue;
                int height=world.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING_NO_LEAVES)+1;
                if(Math.abs(height-h.getY())>4)continue;
                Block b=world.getBlockAt(x,height,z);
                var foot=b.getRelative(BlockFace.DOWN);
                if(!RidgeSurvey.solid(foot) || Tag.LOGS.isTagged(foot.getType()) || Tag.LEAVES.isTagged(foot.getType())
                        || foot.getType()==Material.MAGMA_BLOCK || foot.getType()==Material.CACTUS
                        || foot.getType()==Material.CAMPFIRE || !free(b) || !free(b.getRelative(BlockFace.UP)))continue;
                Location q=new Location(world,x+.5,height,z+.5);
                if(!offline&&(owner.bukkit.getLocation().distanceSquared(q)<5.25 ||
                        enemy.bukkit.getLocation().distanceSquared(q)<5.25))continue;
                boolean used=false;
                for(var g:pack)if(g.getLocation().distanceSquared(q)<2.1){used=true;break;}
                if(used)continue;
                double cost=Math.abs(distance-3.55)+.68*Math.abs(height-h.getY())+1.75*Math.max(0,1.8-behind);
                options.add(new Tile(q,cost));
            }
            options.sort(java.util.Comparator.comparingDouble(Tile::cost));
            if(options.size()<escort)throw new AssertionError("Missing second pack spawn pads "+a.id);
            for(int i=0;i<escort;i++){
                Location q=options.get(i).pad;
                var w=world.spawn(q,Wolf.class,v->{
                    v.setTamed(true);v.setAdult();v.setOwner(enemy.bukkit);
                    v.setHealth(v.getAttribute(Attribute.MAX_HEALTH).getValue());
                    v.setSitting(rivalGuards);
                });
                if(rivalPlate)w.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR));
                starts.add(q);opposing.add(w);register(w,size+i);
            }
        }
        boolean free(Block b){
            return b.isPassable()&&!b.isLiquid()&&b.getType()!=Material.POWDER_SNOW&&
                    b.getType()!=Material.SWEET_BERRY_BUSH&&b.getType()!=Material.FIRE;
        }

        void recordCross(int victim,int sourceId,int loss,boolean lethal){
            if(defender(victim)){
                if(lethal && !(offline && armorTrial))guardLoss++;
                if(sourceId==-1){guardPlayerHits++;bladeDamage+=loss;}
                if(defender(sourceId))guardOnGuard++;
                if(rival(sourceId)){
                    escortBiters.set(sourceId-size);
                    escortWolfHits++;escortWolfDmg+=loss;
                    if(firstRetaliation<0)firstRetaliation=t;
                }
            }
            if(rival(victim)){
                if(lethal && !(offline && armorTrial))escortLoss++;
                if(sourceId==-1)friendly++;
                if(rival(sourceId))escortOnEscort++;
                if(defender(sourceId)){
                    guardBiters.set(sourceId);
                    guardWolfHits++;guardWolfDmg+=loss;
                    if(firstCross<0)firstCross=t;
                }
            }
        }

        // Capture actual item damage and disappearance, separately from the
        // health ledger. No replacement, repair or combat changes in this observer.
        final Map<Integer,Integer> wear=new HashMap<>();
        void inspectArmor(boolean initial){
            for(int k=0;k<size+escort;k++){
                Wolf dog=k<size?pack.get(k):opposing.get(k-size);
                if(!initial&&!live(dog))continue;
                ItemStack item=dog.getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.BODY);
                int damage=item.getType()==Material.WOLF_ARMOR
                        ? ((org.bukkit.inventory.meta.Damageable)item.getItemMeta()).getDamage() : -1;
                if(initial){
                    if(damage!=((k<size?barding:rivalPlate)?0:-1))throw new AssertionError("Wrong coat "+a.id+" "+k);
                    wear.put(k,damage);
                    plating.println(prefix+t+","+k+",START,"+damage+",-3");
                }else if(wear.get(k)!=damage){
                    int old=wear.put(k,damage);
                    if(old<0 || damage>=0 && damage<old)throw new AssertionError("Coat recovered "+a.id+" "+k);
                    plating.println(prefix+t+","+k+","+(damage<0?"BROKEN":"WEAR")+","+damage+",-3");
                }
            }
        }

        void readEscorts(){
            for(int i=0;i<opposing.size();i++){
                var w=opposing.get(i);
                if(!live(w))continue;
                if((w.isSitting()&&!rivalGuards) || !enemy.bukkit.getUniqueId().equals(w.getOwnerUniqueId()) ||
                        !w.isCollidable() || !w.getCollidableExemptions().isEmpty())throw new AssertionError("Escort invalid "+a.id+" "+i);
                // A sentry whose owner struck first can still be sitting.
                // The return point is recorded only when the wolf leaves.
                if(t==6)GuardRead.check(w,rivalGuards,!w.isSitting());
                escortChecks++;
                var target=w.getTarget();
                if(!meeting.isEmpty()){
                    if(w.isSitting())rivalSeated++;
                    else if(rivalGuards){
                        risen.set(i);
                        if(firstRise<0)firstRise=t;
                    }
                    if(who(target)==-2){
                        if(firstAim<0)firstAim=t;
                        rivalOnOwner++;
                    }
                    else if(target!=null&&!defender(who(target)))rivalElsewhere++;
                }
                if(defender(who(target)))escortWolfTicks++;
                else if(target!=null)escortOther++;
                if(w.getLocation().distanceSquared(starts.get(i))>=2.25)escortMoving++;
                var meter=opposingMeters.get(i);
                meter.read();
                frame(w,size+i,meter.motive(),false);
            }
        }

        void register(Entity e,int slot){
            actors.put(e.getUniqueId(),slot);registry.put(e.getUniqueId(),this);
        }
        int who(Entity v){return v==null?-3:actors.getOrDefault(v.getUniqueId(),-3);}
        void dress(Fake f,String type,boolean enchanted){
            ItemStack[] pieces=new ItemStack[4];
            int k=0;
            for(String part:new String[]{"BOOTS","LEGGINGS","CHESTPLATE","HELMET"}){
                ItemStack s=ItemStack.of(Material.valueOf(type+part));
                if(enchanted)s.addEnchantment(Enchantment.PROTECTION,4);
                pieces[k++]=s;
            }
            f.bukkit.getInventory().setArmorContents(pieces);
        }
        void spawn(){
            for(int i=0;i<size;i++) {
                var start=a.pads.get(i+2);
                Wolf wolf=world.spawn(start,Wolf.class,w->{
                    w.setTamed(true);w.setAdult();w.setOwner(owner.bukkit);
                    w.setHealth(w.getAttribute(Attribute.MAX_HEALTH).getValue());w.setSitting(true);
                });
                if(barding)wolf.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR));
                pack.add(wolf);register(wolf,i);
                xs[i]=wolf.getX();zs[i]=wolf.getZ();
            }
        }

        boolean placed(LivingEntity v) {
            if(!v.isInWater())return false;
            var feet=v.getLocation().getBlock();
            if(flow.get(feet.getBlockKey())==this && feet.getType()==Material.WATER)return true;
            // Bounding boxes can touch the flow with only one corner.
            for(double x:new double[]{-.29,.29})for(double z:new double[]{-.29,.29}){
                Block b=v.getLocation().add(x,0,z).getBlock();
                if(b.getType()==Material.WATER && flow.get(b.getBlockKey())==this)return true;
            }
            return false;
        }
        void note(Block b,String action){
            if(!action.equals("PICKUP")){
                flow.put(b.getBlockKey(),this);
                if(action.equals("SPREAD"))flowCount++;
            }
            levels.println(prefix+t+","+b.getX()+","+b.getY()+","+b.getZ()+","+action);
        }
        void hit(EntityDamageEvent e) {
            LivingEntity v=(LivingEntity)e.getEntity();
            int k=who(v),from=e instanceof EntityDamageByEntityEvent h?who(h.getDamager()):-3;
            int loss=q(e.getFinalDamage());
            var cause=e.getCause();
            boolean fell=cause==EntityDamageEvent.DamageCause.FALL;
            boolean poured=placed(v);
            if(escort>0)recordCross(k,from,loss,e.getFinalDamage()>=v.getHealth()+v.getAbsorptionAmount());
            if(coverLog!=null && rival(from) && (defender(k)||k==-2) && cause==EntityDamageEvent.DamageCause.ENTITY_ATTACK){
                Wolf source=opposing.get(from-size);
                double hp=source.getHealth()+source.getAbsorptionAmount();
                int mask=CoverRead.witnesses(pack,source);
                coverLog.println(prefix+t+","+k+","+from+","+q(hp)+","+(hp<=32?1:0)+","+mask+","+
                        q(source.getLocation().distance(owner.bukkit.getLocation())));
            }
            if(k==-2) {
                if(t>1){ownerHits++;ownerDamage+=loss;}
                if(fell)ownerFall++;
            }else if(k==-1){
                if(defender(from)){
                    if(offline)participants.set(from);
                    bites++;bitten+=loss;
                    if(first<0)first=t;
                    if(t>=260)bitesAfter++;
                    if(hid.get(from))afterReturn++;
                    if(!offline && !live(owner.bukkit))afterOwner++;
                }else if(from==-2){
                    helperHits++;helperHp+=loss;
                }else if(e.getFinalDamage()>=v.getHealth()+v.getAbsorptionAmount())environmentKills++;
                if(fell)enemyFall++;
            }else if(defender(k)){
                if(from==-2)helperWolf++;
                dogHits++;dogDamage+=loss;
                if(cause==EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)sweeps++;
                if(fell)dogFall++;
                if(cause==EntityDamageEvent.DamageCause.DROWNING)drown++;
                if(cause==EntityDamageEvent.DamageCause.LAVA)lava++;
                if(from==-1 && v.isInWater()){splashHits++;splashDamage+=loss;}
            }
            if(t==1 && from==-1 && k==(remote?0:-2))opened++;
            hits.println(prefix+t+","+k+","+from+","+cause+","+loss+","+q(v.getX())+","+q(v.getY())+","+q(v.getZ())+","+(v.isInWater()?1:0)+","+(poured?1:0));
        }
        // Both players use local terrain and inertia. No position writes or
        // immunity after spawn. A jump is an ordinary ground jump at a lip.
        boolean walk(Fake f,double ax,double az,double speed,boolean respectRiver){
            var p=f.bukkit;
            Vec3 v=f.nms.getDeltaMovement();
            boolean swim=p.isInWater();
            double len=Math.hypot(ax,az);
            if(len<.22 || v.horizontalDistance()>.174 || !swim && (!p.isOnGround()||Math.abs(v.y)>.12))return false;
            double ux=ax/len,uz=az/len;
            double best=-10,vx=0,vz=0,up=0;
            for(double turn:new double[]{0,.49,-.49,.96,-.96,1.40,-1.40,1.85,-1.85}){
                double angle=turn*side;
                double x=ux*Math.cos(angle)-uz*Math.sin(angle),z=uz*Math.cos(angle)+ux*Math.sin(angle);
                double dist=swim?.92:1.09;
                var a=p.getLocation().add(x*dist,0,z*dist).getBlock();
                if(!world.isChunkLoaded(a.getX()>>4,a.getZ()>>4))continue;
                boolean step=!a.isPassable();
                if(step && (!a.getRelative(BlockFace.UP,2).isPassable() || !RidgeSurvey.solid(a)))continue;
                if(!a.getRelative(BlockFace.UP).isPassable())continue;
                int depth=0;
                Block land=step?a:a.getRelative(BlockFace.DOWN);
                while(depth<3 && land.isPassable() && !land.isLiquid()){
                    ++depth;land=land.getRelative(BlockFace.DOWN);
                }
                boolean river=a.getType()==Material.WATER||land.getType()==Material.WATER;
                if(depth>2||land.getType()==Material.LAVA||a.getType()==Material.LAVA||
                        land.getType()==Material.MAGMA_BLOCK||a.getType()==Material.POWDER_SNOW)continue;
                double weight=Math.cos(angle)-.07*depth+(step?-.09:0);
                if(river&&respectRiver&&!swim && flow.get(a.getBlockKey())==null)weight-=.75;
                if(weight>best){
                    best=weight;vx=x;vz=z;
                    up=swim?(step&&f.nms.horizontalCollision?.30:v.y<.05?.04:0):step?.42:0;
                }
            }
            if(best<=-5){
                if(swim && v.y<.05)f.nms.setDeltaMovement(v.add(0,.04,0));
                return false;
            }
            double add=swim?.02:speed;
            f.nms.setDeltaMovement(v.add(vx*add,up,vz*add));
            return true;
        }
        boolean reach(LivingEntity v){
            return enemy.bukkit.getLocation().distanceSquared(v.getLocation())<=20.25
                    && enemy.nms.isWithinAttackRange(enemy.nms.getInventory().getItem(0),
                        ((org.bukkit.craftbukkit.entity.CraftLivingEntity)v).getHandle().getBoundingBox(),0)
                    && enemy.bukkit.hasLineOfSight(v);
        }
        Wolf nearest(boolean blade){
            Wolf wolf=null;double best=Double.MAX_VALUE;
            for(Wolf w:pack)if(live(w)){
                double d=w.getLocation().distanceSquared(enemy.bukkit.getLocation());
                if(d<best && (!blade||reach(w))){wolf=w;best=d;}
            }
            return wolf;
        }
        // Reaction sensitivity, not a model of a specific player. Re-aim
        // at a different actor only after four ticks. Turning and using the
        // bucket share a single angular budget per tick. The initial attack
        // is identical to the unrestricted test.
        LivingEntity aim;
        int reconsider,turned,delayed,capped,offTarget;
        void turn(Location where){
            if(!limited || t<=1){enemy.look(where);return;}
            if(turned==t)throw new AssertionError("Two turns in one tick");
            turned=t;
            Location eye=enemy.bukkit.getEyeLocation();
            var direction=where.toVector().subtract(eye.toVector());
            if(direction.lengthSquared()<.00001)return;
            Location wanted=eye.clone().setDirection(direction);
            double delta=Math.IEEEremainder(wanted.getYaw()-eye.getYaw(),360);
            double pitch=wanted.getPitch()-eye.getPitch();
            double factor=Math.max(1,Math.hypot(delta,pitch)/26);
            if(factor>1)capped++;
            float yaw=(float)(eye.getYaw()+delta/factor);
            enemy.nms.setYRot(yaw);enemy.nms.setYHeadRot(yaw);
            enemy.nms.setXRot((float)(eye.getPitch()+pitch/factor));
        }

        void focus(){
            if(t>=reconsider){
                LivingEntity next=closing && reach(owner.bukkit)?owner.bukkit:nearest(true);
                if(next==null)next=closing?owner.bukkit:nearest(false);
                if(next!=null && enemy.bukkit.hasLineOfSight(next))aim=next;
                else aim=null;
                reconsider=t+4;
            }else delayed++;
            if(aim!=null && live(aim) && enemy.bukkit.hasLineOfSight(aim))
                turn(aim.getLocation().add(0,aim.getHeight()*.52,0));
            else{
                // Look along the current path, not through a solid wall.
                var v=enemy.nms.getDeltaMovement();
                if(v.horizontalDistance()>.015)turn(enemy.bukkit.getEyeLocation().add(v.x,0,v.z));
            }
        }

        // Log the result of the existing trace. No second ray is cast and
        // the simulated player never swings through a friendly wolf.
        void sword(String action, LivingEntity wanted, LivingEntity front){
            if(swordLog==null)return;
            var here=enemy.bukkit.getLocation();
            swordLog.println(prefix+t+","+action+","+who(wanted)+","+who(front)+","
                    +(wanted!=null && wanted.getWorld()==world?q(wanted.getLocation().distance(here)):-1)+","
                    +(front!=null && front.getWorld()==world?q(front.getLocation().distance(here)):-1));
        }

        void aimedSwing(){
            var eye=enemy.bukkit.getEyeLocation();
            var stop=world.rayTraceBlocks(eye,eye.getDirection(),4.5,FluidCollisionMode.NEVER,true);
            double reach=stop!=null?stop.getHitPosition().distance(eye.toVector()):4.5;
            var hit=world.rayTraceEntities(eye,eye.getDirection(),reach,0,
                    e->actors.containsKey(e.getUniqueId())&&e!=enemy.bukkit);
            if(hit==null || !(hit.getHitEntity() instanceof LivingEntity first) || !live(first) || !reach(first)){
                if(nearest(true)!=null || !offline && reach(owner.bukkit))offTarget++;
                sword("MISS",aim,null);
                return;
            }
            if(escort>0&&rival(who(first))){sword("HOLD",aim,first);blocked++;return;}
            sword("ATTACK",aim,first);
            enemy.bukkit.attack(first);
            nextSwing=t+13+run%3;
        }

        void swing(LivingEntity v){
            if(v==null || !reach(v)){sword("FAR",v,null);return;}
            enemy.look(v.getLocation().add(0,v.getHeight()*.52,0));
            var eye=enemy.bukkit.getEyeLocation();
            var hit=world.rayTraceEntities(eye,eye.getDirection(),4.5,0,
                    e->actors.containsKey(e.getUniqueId())&&e!=enemy.bukkit);
            if(hit==null || !(hit.getHitEntity() instanceof LivingEntity first) || !live(first) || !reach(first)){
                sword("MISS",v,null);return;
            }
            if(escort>0&&rival(who(first))){sword("HOLD",v,first);blocked++;return;}
            sword("ATTACK",v,first);
            enemy.bukkit.attack(first);
            nextSwing=t+13+run%3;
        }

        Block target(Wolf w){
            var p=enemy.bukkit;
            var eye=p.getEyeLocation();
            double x=p.getX()*.66+w.getX()*.34,z=p.getZ()*.66+w.getZ()*.34;
            Block best=null;double cost=4.6;
            for(int u=-2;u<=2;u++)for(int v=-2;v<=2;v++){
                for(int y=1;y>=-2;y--){
                    var b=world.getBlockAt(Location.locToBlock(x)+u,p.getLocation().getBlockY()+y,Location.locToBlock(z)+v);
                    if(!RidgeSurvey.solid(b) || !b.getRelative(BlockFace.UP).isEmpty())continue;
                    var at=b.getLocation().add(.5,.96,.5);
                    if(at.distanceSquared(eye)>4.46*4.46 || at.getY()>=eye.getY())continue;
                    double price=Math.hypot(at.getX()-x,at.getZ()-z)+Math.abs(y+1)*.4;
                    if(price>=cost)continue;
                    var ray=world.rayTraceBlocks(eye,at.toVector().subtract(eye.toVector()),4.5,FluidCollisionMode.NEVER);
                    if(ray==null||!b.equals(ray.getHitBlock())||ray.getHitBlockFace()!=BlockFace.UP)continue;
                    cost=price;best=b;
                }
            }
            return best;
        }
        boolean useBucket(Wolf dog){
            if(style.equals("dry")||strong||t<nextBucket)return false;
            boolean scoop=source!=null;
            if(scoop&&!style.equals("kite"))return false;
            var p=enemy.bukkit;
            var inv=p.getInventory();
            if(wish==null){
                if(scoop && source.getLocation().distanceSquared(p.getLocation())>21)return false;
                wish=scoop?source:target(dog);
                if(wish==null){nextBucket=t+9;return false;}
                bucketAt=t+2+run%2;
                inv.setHeldItemSlot(1);
            }
            turn(wish.getLocation().add(.5,scoop?.48:.96,.5));
            if(t<bucketAt)return true;
            if(!scoop)attempt++;
            var ray=p.rayTraceBlocks(4.5,scoop?FluidCollisionMode.SOURCE_ONLY:FluidCollisionMode.NEVER);
            nextBucket=t+8;
            if(ray!=null&&wish.equals(ray.getHitBlock())&&(scoop || ray.getHitBlockFace()==BlockFace.UP
                    && wish.getRelative(BlockFace.UP).isEmpty())){
                var e=enemy.nms;
                e.gameMode.useItem(e,e.level(),e.getMainHandItem(),InteractionHand.MAIN_HAND);
                if(scoop&&inv.getItemInMainHand().getType()==Material.WATER_BUCKET&&source.getType()!=Material.WATER){
                    note(source,"PICKUP");source=null;picked++;nextBucket=t+12;
                }else if(!scoop && inv.getItemInMainHand().getType()==Material.BUCKET&&
                        wish.getRelative(BlockFace.UP).getType()==Material.WATER){
                    source=wish.getRelative(BlockFace.UP);
                    note(source,"POUR");pour++;nextBucket=t+28+run%3*9;
                }
            }
            inv.setHeldItemSlot(0);wish=null;
            return true;
        }
        void swap(){
            if(!style.equals("switch")||t!=260||keepGear)return;
            var inv=enemy.bukkit.getInventory();
            backup=inv.getArmorContents();
            for(int k=0;k<4;k++)inv.setItem(9+k,backup[k]);
            inv.setArmorContents(new ItemStack[4]);
            inv.setItem(2,inv.getItem(0));
            inv.setItem(0,ItemStack.of(Material.WOODEN_SWORD));
        }
        // The two guards' handlers use the same local dodge and tether. No
        // sword swings after t=1. Both input vectors are chosen before tick().
        boolean evade(Fake who, Fake other, List<Wolf> threats){
            Location here=who.bukkit.getLocation(), there=other.bukkit.getLocation();
            double distance=Double.POSITIVE_INFINITY;
            for(Wolf w:threats){
                if(!live(w) || !who.bukkit.hasLineOfSight(w))continue;
                double d=here.distanceSquared(w.getLocation());
                if(d<distance){there=w.getLocation();distance=d;}
            }
            double x=here.getX()-there.getX(),z=here.getZ()-there.getZ();
            double sep=Math.max(.05,Math.hypot(x,z));
            double pressure=Math.clamp((2.95-sep)*1.6,-1.15,2.3);
            int flip=side*(t/zig%2==0?1:-1);
            double dx=(x*pressure+z*flip*1.8)/sep;
            double dz=(z*pressure-x*flip*1.8)/sep;
            double cx=(a.home.getX()+a.pads.get(1).getX())*.5-here.getX();
            double cz=(a.home.getZ()+a.pads.get(1).getZ())*.5-here.getZ();
            double bias=Math.clamp((Math.hypot(cx,cz)-3)*.07,0,.42);
            if(!spar)who.look(there.clone().add(0,Double.isFinite(distance)?.43:1,0));
            return walk(who,dx+cx*bias,dz+cz*bias,.095,true);
        }

        // Both owners use the same recovery, visibility, turn budget and first
        // intersection. Only the first hit on each side is scripted.
        final class Swordsman {
            LivingEntity locked;
            int turnCost;
            boolean ready(Fake who, LivingEntity target) {
                return live(target) && who.bukkit.hasLineOfSight(target)
                        && who.nms.isWithinAttackRange(who.nms.getInventory().getItem(0),
                                ((org.bukkit.craftbukkit.entity.CraftLivingEntity)target).getHandle().getBoundingBox(),0);
            }
            void track(Fake who, Fake other, List<Wolf> threats) {
                if((t-2)%4==0){
                    locked=null;
                    if(ready(who,other.bukkit))locked=other.bukkit;
                    else{
                        double best=Double.POSITIVE_INFINITY;
                        Location here=who.bukkit.getLocation();
                        for(Wolf w:threats){
                            if(!live(w)||!who.bukkit.hasLineOfSight(w))continue;
                            double d=here.distanceSquared(w.getLocation());
                            if(d<best){locked=w;best=d;}
                        }
                        if(locked==null&&who.bukkit.hasLineOfSight(other.bukkit))locked=other.bukkit;
                    }
                }
                turnCost=0;
                if(locked==null||!live(locked)||!who.bukkit.hasLineOfSight(locked))return;
                Location eye=who.bukkit.getEyeLocation();
                var direction=locked.getLocation().add(0,locked.getHeight()*.52,0).toVector().subtract(eye.toVector());
                if(direction.lengthSquared()<.00001)return;
                Location wanted=eye.clone().setDirection(direction);
                double yaw=Math.IEEEremainder(wanted.getYaw()-eye.getYaw(),360);
                double pitch=wanted.getPitch()-eye.getPitch();
                double length=Math.hypot(yaw,pitch),factor=Math.max(1,length/26);
                float angle=(float)(eye.getYaw()+yaw/factor);
                who.nms.setYRot(angle);who.nms.setYHeadRot(angle);
                who.nms.setXRot((float)(eye.getPitch()+pitch/factor));
                turnCost=q(length/factor);
            }
            void attempt(Fake actor,Fake other,boolean lead){
                var player=actor.bukkit;
                boolean home=actor==owner;
                LivingEntity front=null;
                String action;
                double charge=actor.nms.getAttackStrengthScale(0);
                if(!live(player)||!live(other.bukkit))action="END";
                else if(charge<.96)action="WAIT";
                else if(locked==null||!ready(actor,locked))action="FAR";
                else{
                    var eye=player.getEyeLocation();
                    var stop=world.rayTraceBlocks(eye,eye.getDirection(),4.5,FluidCollisionMode.NEVER,true);
                    double length=stop==null?4.5:stop.getHitPosition().distance(eye.toVector());
                    var hit=length<.001?null:world.rayTraceEntities(eye,eye.getDirection(),length,0,
                            e->actors.containsKey(e.getUniqueId())&&e!=player);
                    if(hit!=null && hit.getHitEntity() instanceof LivingEntity v)front=v;
                    if(front==null||!ready(actor,front))action="MISS";
                    else if(home?defender(who(front)):rival(who(front))){
                        action="HOLD";
                        if(!home)blocked++;
                        else if(locked==other.bukkit)blockedByPack++;
                        else petBlocks++;
                    }else{
                        if(front!=other.bukkit && !(home?rival(who(front)):defender(who(front))))
                            throw new AssertionError("Invalid mirror target");
                        action="ATTACK";
                        if(home){
                            if(front==other.bukkit)helperStrikes++;
                            else petStrikes++;
                        }
                        player.attack(front);
                    }
                }
                sparLog.println(prefix+t+","+who(player)+","+(lead?1:0)+","+who(locked)+","+turnCost+","+
                        q(charge)+","+action+","+who(front));
            }
        }
        final Swordsman homeBlade=spar?new Swordsman():null,awayBlade=spar?new Swordsman():null;
        void sparring(){
            homeBlade.track(owner,enemy,opposing);
            awayBlade.track(enemy,owner,pack);
            // Alternate precedence for the two sequential attack() calls.
            boolean lead=(t%2==0)==hostOpens;
            if(lead)homeBlade.attempt(owner,enemy,true);
            awayBlade.attempt(enemy,owner,!lead);
            if(!lead)homeBlade.attempt(owner,enemy,false);
        }

        void equalKit(){
            var ai=owner.bukkit.getInventory();
            var bi=enemy.bukkit.getInventory();
            if(ai.getItemInMainHand().getType()!=Material.IRON_SWORD ||
                    !ai.getItemInMainHand().equals(bi.getItemInMainHand()) ||
                    !Arrays.equals(ai.getArmorContents(),bi.getArmorContents()) ||
                    ai.contains(Material.WATER_BUCKET)||bi.contains(Material.WATER_BUCKET) ||
                    owner.bukkit.getHealth()!=20 || enemy.bukkit.getHealth()!=20)
                throw new AssertionError("Unequal start "+a.id);
        }

        boolean complete(){
            if(ownerLost()||!live(enemy.bukkit)||nearest(false)==null)return true;
            if(!parity)return false;
            for(Wolf w:opposing)if(live(w))return false;
            return true;
        }

        void input(){
            if(!offline)owner.drain();
            enemy.drain();
            if(!offline&&ow!=null){owner.nms.setDeltaMovement(ow);ow=null;}
            if(ew!=null){enemy.nms.setDeltaMovement(ew);ew=null;}
            var p=enemy.bukkit;var o=owner.bukkit;
            Wolf w=nearest(false);
            if(t>1 && parity){
                if(evade(owner,enemy,opposing))movingO++;
                if(evade(enemy,owner,pack))movingE++;
            }else if(t>1 && w!=null){
                swap();
                double x=p.getX()-(offline?a.home.getX():o.getX()),z=p.getZ()-(offline?a.home.getZ():o.getZ()),gap=Math.max(.1,Math.hypot(x,z));
                int flip=side*(t/zig%2==0?1:-1);
                closing=!remote&&!style.equals("kite")&&t%period>period-rush;
                if(!remote){
                    double ox=a.home.getX()-o.getX(),oz=a.home.getZ()-o.getZ();
                    double away=Math.max(.25,4.65-gap);
                    double strafe=flip*(gap<6?2.3:1.6);
                    if(walk(owner,ox-x/gap*away-z/gap*strafe,oz-z/gap*away+x/gap*strafe,.07,true))movingO++;
                    owner.look(p.getLocation().add(0,1,0));
                }
                double wx=p.getX()-w.getX(),wz=p.getZ()-w.getZ(),r=Math.max(.1,Math.hypot(wx,wz));
                double vx,vz;
                if(closing){vx=-x;vz=-z;}
                else if(!strong&&t<19){vx=a.dx*6;vz=a.dz*6;}
                else{
                    double retreat=Math.clamp((2.87-r)*1.95,-2.3,2.6);
                    double sweep=strong?.65:style.equals("kite")?1.33:1;
                    vx=(wx*retreat+wz*sweep*flip)/r;
                    vz=(wz*retreat-wx*sweep*flip)/r;
                    if(!strong&&gap>16){vx-=x*.18;vz-=z*.18;}
                    if(!keepChasing&&strong&&t>=260&&style.equals("switch") && t<370){
                        vx=a.home.getX()-p.getX();vz=a.home.getZ()-p.getZ();
                    }
                }
                if(decision!=null && t>=259){
                    var kit=enemy.bukkit.getInventory();
                    int pieces=0;
                    for(var item:kit.getArmorContents())if(item!=null&&!item.getType().isAir())pieces++;
                    boolean back=!keepChasing && t>=260 && t<370;
                    if(back && (Math.abs(vx+x)>.00001 || Math.abs(vz+z)>.00001))throw new AssertionError("Wrong direction");
                    decision.println(prefix+t+","+change+","+pieces+","+kit.getItemInMainHand().getType()+","+
                            (back?1:0)+","+q(gap)+","+q(r));
                }
                if(walk(enemy,vx,vz,.10,!style.equals("kite")))movingE++;
                if(!limited)enemy.look(closing?o.getEyeLocation():w.getLocation().add(0,.43,0));
            }
            if(!offline)owner.tick();
            enemy.tick();
            if(!offline)travelO+=Math.sqrt(Math.pow(lastO.getX()-o.getX(),2)+Math.pow(lastO.getZ()-o.getZ(),2));
            travelE+=Math.sqrt(Math.pow(lastE.getX()-p.getX(),2)+Math.pow(lastE.getZ()-p.getZ(),2));
            if(!offline)lastO=o.getLocation();
            lastE=p.getLocation();
        }

        // The player's client tick has run. The wolves' next AI pass has not.
        // Each opportunity is a situation, not an assertion that a bite failed.
        void observe(Wolf wolf,int slot,BiteMeter meter,boolean started){
            var p=enemy.bukkit;
            Location a=wolf.getLocation(),b=p.getLocation();
            double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ(),dd=a.distanceSquared(b);
            double radius=Math.clamp(1.3+.5*(wolf.getWidth()+p.getWidth()),1.6,2.75);
            boolean sight=wolf.hasLineOfSight(p);
            double speed=Math.hypot(a.getX()-xs[slot],a.getZ()-zs[slot]);
            boolean wet=wolf.isInWater();
            int grace=Math.max(0,p.getNoDamageTicks()-p.getMaximumNoDamageTicks()/2);
            signals.println(prefix+t+","+slot+","+q(Math.sqrt(dd))+","+q(Math.hypot(dx,dz))+","+q(a.getY()-b.getY())+","
                    +(sight?1:0)+","+(dd<=radius*radius&&sight?1:0)+","+(reach(wolf)?1:0)+","
                    +(wolf.getTarget()==p?1:0)+","+meter.left+","+(started?1:0)+","+grace+","+q(speed)+","
                    +(wet?1:0)+","+(placed(wolf)?1:0)+","+(wolf.isOnGround()?1:0)+","+meter.motive()+","+meter.waitReason()+","
                    +q(wolf.getHealth())+","+q(p.getHealth())+","+q(p.getAttackCooldown())+","
                    +q(b.distance(owner.bukkit.getLocation()))+","+(closing?1:0));
        }

        void frame(LivingEntity v,int slot,String why,boolean force){
            if(force || t==1 || t%4==0)
                trace.println(prefix+t+","+slot+","+q(v.getX())+","+q(v.getY())+","+q(v.getZ())+","
                        +q(v.getHealth())+","+(v.isInWater()?1:0)+","+(placed(v)?1:0)+","+(v.isOnGround()?1:0)+","
                        +(v instanceof Mob m?who(m.getTarget()):-3)+","+why);
        }
        // A sword blow absorbed by a scute coat can leave an offline
        // guard watching for a second incident. At t=1 every guard has
        // already passed the sit and position checks before the attack.
        // Log what it did rather than waking it or treating silence as a
        // server failure. A standing guard still needs its real post.
        final int[] postureLast=new int[size];
        java.lang.reflect.Field homePost;
        void observeSeat(Wolf w,int k){
            try{
                Object c=GuardRead.state(w);
                if(c==null)throw new AssertionError("Lost guard "+k);
                if(homePost==null)homePost=CoverRead.field(c.getClass(),"sitHome");
                boolean hasPost=homePost.get(c)!=null;
                boolean sits=w.isSitting(),foe=w.getTarget()==enemy.bukkit;
                int value=(hasPost?2:0)|(sits?1:0)|(foe?4:0);
                if(t==1||t==6||value!=postureLast[k])
                    posture.println(prefix+t+","+k+","+(sits?1:0)+","+(hasPost?1:0)+","+(foe?1:0));
                postureLast[k]=value;
                if(t==6){
                    if(!hasPost&&!sits)throw new AssertionError("Guard lost its post "+a.id+" slot="+k);
                    if(!hasPost&&!(barding&&sits&&!foe))throw new AssertionError("Unexpected held seat "+a.id+" slot="+k);
                    if(hasPost)GuardRead.check(w,true,true);
                }
            }catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
        }
        void read(){
            int soaked=0,close=0;
            if(!offline)frame(owner.bukkit,-2,"OWNER",false);
            frame(enemy.bukkit,-1,closing?"ASSAULT":"KITE",false);
            for(int k=0;k<size;k++){
                var w=pack.get(k);
                if(!live(w))continue;
                if(!w.isCollidable()||!w.getCollidableExemptions().isEmpty())throw new AssertionError("Collision override");
                checks++;
                if(posture!=null && t<=160)observeSeat(w,k);
                else if(t==6)GuardRead.check(w,true,true);
                if(offline){
                    if(!owner.bukkit.getUniqueId().equals(w.getOwnerUniqueId()))throw new AssertionError("Changed tamer");
                    if(w.getTarget()==enemy.bukkit && firstLock<0)firstLock=t;
                    if(w.getTarget()==enemy.bukkit)volley++;
                    maxRange=Math.max(maxRange,q(w.getLocation().distance(a.home)));
                }
                var meter=meters.get(k);
                boolean started=meter.read();
                if(inspect)observe(w,k,meter,started);
                if(meter.hidden) {
                    hid.set(k);
                    if(exile<0)exile=t;
                }
                if(w.getTarget()==enemy.bukkit && hid.get(k) && !meter.hidden) {
                    returned.set(k);
                    if(back<0)back=t;
                }
                if(rival(who(w.getTarget())))guardWolfTicks++;
                else if(w.getTarget()!=null&&w.getTarget()!=enemy.bukkit)invalid++;
                ticks++;
                if(w.getLocation().distanceSquared(a.home)<36)close++;
                if(w.getLocation().distanceSquared(enemy.bukkit.getLocation())<16)pressure++;
                if(w.isInWater()){
                    wet++;soaked++;
                    boolean cast=placed(w);
                    if(cast)bucket++;else river++;
                    if(Math.hypot(w.getX()-xs[k],w.getZ()-zs[k])<.10){
                        slow++;
                        if(reach(w) && w.getLocation().distanceSquared(enemy.bukkit.getLocation())>1.9*1.9){
                            stuck++;if(cast)flowStuck++;
                        }
                    }
                }
                xs[k]=w.getX();zs[k]=w.getZ();
                frame(w,k,meter.motive(),false);
            }
            if(escort>0)readEscorts();
            peakWet=Math.max(peakWet,soaked);
            if(close>0){homeTicks++;away=0;}else{empty++;longest=Math.max(longest,++away);}
        }

        int petStrikes,petBlocks;
        int helperHits,helperHp,helperStrikes,blockedByPack,helperWolf,broken;
        final BitSet unarmored=new BitSet();

        // Identical movement, gear and incoming attack order in both controls.
        // The owner never strikes through a friendly animal or a wall.
        void help(){
            if(!(support.equals("fight") || support.equals("defend")) || !(exchange&&t==1) && (openingOnly||t<9)
                    || !live(owner.bukkit) || !live(enemy.bukkit)
                    || owner.nms.getAttackStrengthScale(0)<.96 || !owner.bukkit.hasLineOfSight(enemy.bukkit)
                    || !owner.nms.isWithinAttackRange(owner.nms.getInventory().getItem(0),enemy.nms.getBoundingBox(),0))return;
            var eye=owner.bukkit.getEyeLocation();
            var stop=world.rayTraceBlocks(eye,eye.getDirection(),4.5,FluidCollisionMode.NEVER,true);
            double length=stop==null?4.5:stop.getHitPosition().distance(eye.toVector());
            var hit=world.rayTraceEntities(eye,eye.getDirection(),length,0,
                    e->actors.containsKey(e.getUniqueId()) && e!=owner.bukkit);
            if(hit==null)return;
            if(hit.getHitEntity() instanceof Wolf){blockedByPack++;return;}
            if(hit.getHitEntity()!=enemy.bukkit)return;
            helperStrikes++;
            owner.bukkit.attack(enemy.bukkit);
        }

        // Face a standing enemy wolf only if a direct swing at its owner
        // was unavailable. Do not swing through a wall, an ally or a crowd.
        // Use actual reach, recovery and attack() just like the other player.
        void fend(){
            if(!support.equals("defend") || t<9 || !live(owner.bukkit) || !live(enemy.bukkit)
                    || owner.nms.getAttackStrengthScale(0)<.96)return;
            var p=owner.bukkit;
            var weapon=owner.nms.getInventory().getItem(0);
            var here=p.getLocation();
            Wolf target=null;
            double best=Double.POSITIVE_INFINITY;
            for(var w:opposing){
                if(!live(w) || !p.hasLineOfSight(w))continue;
                double d=here.distanceSquared(w.getLocation());
                if(d>=best || !owner.nms.isWithinAttackRange(weapon,
                        ((org.bukkit.craftbukkit.entity.CraftLivingEntity)w).getHandle().getBoundingBox(),0))continue;
                best=d;target=w;
            }
            if(target==null)return;
            owner.look(target.getLocation().add(0,target.getHeight()*.52,0));
            var eye=p.getEyeLocation();
            var stop=world.rayTraceBlocks(eye,eye.getDirection(),4.5,FluidCollisionMode.NEVER,true);
            double length=stop==null?4.5:stop.getHitPosition().distance(eye.toVector());
            var hit=world.rayTraceEntities(eye,eye.getDirection(),length,0,
                    e->actors.containsKey(e.getUniqueId()) && e!=p);
            if(hit==null || !(hit.getHitEntity() instanceof Wolf first) || !live(first))return;
            if(!rival(who(first))){petBlocks++;return;}
            if(!p.hasLineOfSight(first)||!owner.nms.isWithinAttackRange(weapon,
                    ((org.bukkit.craftbukkit.entity.CraftLivingEntity)first).getHandle().getBoundingBox(),0))return;
            petStrikes++;
            p.attack(first);
        }

        int loggedOut,absenceChecks,maxRange,volley,firstLock=-1;
        final BitSet participants=new BitSet();
        boolean ownerLost(){return !offline && !live(owner.bukkit);}

        void play(){
            if(t==-30)spawn();
            if(offline && t==-12)owner.leave();
            // A genuine sit order has the same lead time on both sides.
            if(escort>0 && t==(rivalGuards?-30:0))bringEscorts();
            if(t<=0) {
                if(!offline || t< -12)owner.tick();
                enemy.tick();return;
            }
            if(offline){
                if(loggedOut!=1 || Bukkit.getPlayer(owner.bukkit.getUniqueId())!=null || owner.bukkit.isOnline() ||
                        world.getPlayers().contains(owner.bukkit))throw new AssertionError("Owner still online "+a.id);
                absenceChecks++;
            }
            if(t==1){
                for(int i=0;i<size;i++){
                    Wolf v=pack.get(i);
                    GuardRead.check(v,true,false);
                    if(barding && v.getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.BODY).getType()!=Material.WOLF_ARMOR)
                        throw new AssertionError("Missing armor");
                    if(v.getLocation().distanceSquared(a.pads.get(i+2))>.36)throw new AssertionError("Start shifted "+a.id);
                    meters.add(new BiteMeter(v));
                }
                for(int i=0;i<opposing.size();i++){
                    Wolf w=opposing.get(i);
                    if(!live(w) || w.getLocation().distanceSquared(starts.get(i))>.36)throw new AssertionError("Escort moved before trial "+a.id);
                    if(rivalGuards)GuardRead.check(w,true,false);
                    opposingMeters.add(new BiteMeter(w));
                }
                if(armorTrial)inspectArmor(true);
            }
            if(complete()){finish();return;}
            input();
            if(complete()){finish();return;}
            if(t==1){
                if(parity)equalKit();
                if(hostOpens){
                    owner.look(enemy.bukkit.getLocation().add(0,enemy.bukkit.getHeight()*.52,0));
                    help();
                }
                swing(remote?pack.getFirst():owner.bukkit);
                if(opened!=1)throw new AssertionError("Missing physical hit "+a.id+" "+owner.bukkit.getLocation()+" "+enemy.bukkit.getLocation());
            }else if(spar){
                sparring();
            }else if(!parity && !useBucket(nearest(false))){
                if(limited)focus();
                if(!openingOnly && t>=nextSwing && enemy.nms.getAttackStrengthScale(0)>=.91){
                    if(limited)aimedSwing();
                    else swing(closing&&reach(owner.bukkit)?owner.bukkit:nearest(true));
                }
            }
            if(teamTrial){
                // A same-tick reply still needs a recovered swing, range,
                // the first ray intersection and an actual damage event.
                if(t==1 && exchange)owner.look(enemy.bukkit.getLocation().add(0,enemy.bukkit.getHeight()*.52,0));
                int before=helperStrikes;
                // During symmetric sparring, sparring() already made
                // exactly one sword decision per actor this tick. The
                // ordinary support logic is only for the opening reply.
                if(!hostOpens && (!spar || t==1))help();
                if(exchange && (openingOnly||t==1) && (helperHits!=1 || helperStrikes!=1))throw new AssertionError("Opening reply "+a.id+" "+helperHits+"/"+helperStrikes);
                if(!spar && helperStrikes==before)fend();
                if(barding)for(int i=0;i<size;i++)if(!unarmored.get(i)&&live(pack.get(i))
                        &&pack.get(i).getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.BODY).getType().isAir()){
                    unarmored.set(i);broken++;
                }
            }
            if(armorTrial)inspectArmor(false);
            read();
            if(t>=limit||complete())finish();
        }
        void finish(){
            if(finished)throw new AssertionError("Double finish");
            if(armorTrial)inspectArmor(false);
            finished=true;
            int lost=0,hp=0;
            boolean dead=ownerLost(),kill=!live(enemy.bukkit);
            for(var w:pack)if(!live(w))lost++;else hp+=q(w.getHealth());
            String result=dead?"OWNER":kill?"FOE":lost==size?"PACK":parity&&escortLoss==escort?"RIVALS":"LIMIT";
            StringJoiner row=new StringJoiner(",");
            for(Object i:new Object[]{t,result,lost,dead?1:0,kill?1:0,offline?-1:q(owner.bukkit.getHealth()),q(enemy.bukkit.getHealth()),hp,
                    first,bites,bitten,ownerHits,ownerDamage,ownerFall,enemyFall,dogHits,sweeps,dogDamage,
                    dogFall,drown,lava,ports,wet,river,bucket,slow,stuck,flowStuck,splashHits,splashDamage,
                    ticks,q(travelO),q(travelE),movingO,movingE,attempt,pour,picked,flowCount,peakWet,away,longest,
                    homeTicks,empty,pressure,exile,back,bitesAfter,invalid,checks,hid.cardinality(),returned.cardinality(),afterReturn,environmentKills,afterOwner})row.add(String.valueOf(i));
            if(limited)row.add(""+delayed).add(""+capped).add(""+offTarget);
            if(teamTrial)for(Object value:new Object[]{support.equals("fight")||support.equals("defend")?1:0,barding?1:0,helperStrikes,
                    helperHits,helperHp,blockedByPack,helperWolf,broken})row.add(String.valueOf(value));
            if(offline)for(Object value:new Object[]{feral?1:0,loggedOut,absenceChecks,maxRange,volley,firstLock,
                    participants.cardinality()})row.add(String.valueOf(value));
            if(escort>0){
                int lostRivals=0,hpRivals=0;
                for(Wolf v:opposing)if(!live(v))lostRivals++;else hpRivals+=q(v.getHealth());
                for(int value:new int[]{escort,lostRivals,hpRivals,guardWolfHits,escortWolfHits,guardWolfDmg,escortWolfDmg,
                        firstCross,firstRetaliation,guardWolfTicks,escortWolfTicks,escortChecks,escortMoving,escortOther,
                        friendly,blocked,escortTeleports,guardPlayerHits,bladeDamage,guardLoss,escortLoss,guardOnGuard,
                        escortOnEscort,guardBiters.cardinality(),escortBiters.cardinality()})row.add(""+value);
            }
            if(support.equals("defend")||spar){row.add(""+petStrikes);row.add(""+petBlocks);}
            if(!meeting.isEmpty())for(int v:new int[]{rivalGuards?1:0,openingOnly?1:0,rivalSeated,rivalOnOwner,rivalElsewhere,
                    risen.cardinality(),firstRise,firstAim})
                row.add(String.valueOf(v));
            if(parity)row.add("1").add(hostOpens?"1":"0");
            summary.println(prefix+row);
            getLogger().info("RIDGE_MATCH "+a.id+" "+result+" "+t+" "+lost+" "+bites+" "+pour);
        }
    }
}
