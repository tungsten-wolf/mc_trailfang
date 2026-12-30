package probe;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.craftbukkit.entity.CraftMob;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;

/** Uses the frozen, generated world from BastionSurvey. A mob receives its first
 * target at spawn only. Allow ordinary damage, including accidental crossfire. */
public final class BastionProbe extends JavaPlugin implements Listener {
    private static final int PACK=Integer.getInteger("lab.pack",3), CYCLES=Integer.getInteger("lab.cycles",1),
        OFFSET=Integer.getInteger("lab.offset",0), SPAN=Integer.getInteger("lab.span",1200),
        EVERY=Integer.getInteger("lab.cooldown",120);
    private static final String KIT=System.getProperty("lab.kit","iron"), PATTERN=System.getProperty("lab.pattern","mixed");
    private final Map<String,Site> sites=new LinkedHashMap<>();
    private final Map<UUID,Trial> active=new HashMap<>();
    private final List<Trial> trials=new ArrayList<>();
    private World w;
    private PrintWriter rows,frames,events;
    private int start,cycle,tick=-61;
    private record Pad(int x,int y,int z,int walk,boolean square){}
    private final class Site {
        final String name;
        final int part;
        final List<Pad> pads=new ArrayList<>();
        Location center;
        Site(String name,int part){this.name=name;this.part=part;}
        void ready(){
            Pad p=pads.getFirst();
            center=position(p,false);
            for(int cx=(p.x-30)>>4;cx<=(p.x+30)>>4;cx++)
                for(int cz=(p.z-30)>>4;cz<=(p.z+30)>>4;cz++)w.getChunkAt(cx,cz).addPluginChunkTicket(BastionProbe.this);
            if(!stand(p.x,p.y,p.z))throw new AssertionError("Spawn outside structure "+name+" "+center);
            purge();
        }
        void purge(){
            for(Entity v:w.getNearbyEntities(center,55,64,55))
                if(v instanceof Mob||v instanceof Projectile||v instanceof Item||v instanceof ExperienceOrb)v.remove();
        }
    }
    private Location position(Pad p,boolean big){
        return new Location(w,p.x+(big?1:.5),p.y,p.z+(big?1:.5));
    }
    private boolean stand(int x,int y,int z){
        if(!w.isChunkLoaded(x>>4,z>>4)||y<3||y>125)return false;
        var foot=w.getBlockAt(x,y,z);
        var floor=foot.getRelative(BlockFace.DOWN);
        return foot.getType().isAir()&&foot.getRelative(BlockFace.UP).getType().isAir()
            && floor.getType()!=Material.MAGMA_BLOCK && floor.getBlockData().isFaceSturdy(BlockFace.UP,BlockSupport.FULL);
    }
    private static PrintWriter out(String file)throws IOException{
        OutputStream sink=Files.newOutputStream(Path.of("lab-"+file));
        if(file.endsWith(".gz"))sink=new GZIPOutputStream(sink);
        return new PrintWriter(new BufferedWriter(new OutputStreamWriter(sink,StandardCharsets.US_ASCII)));
    }
    private static int q(double n){return (int)Math.round(n*1000);}
    @Override public void onEnable(){
        try{
            w=Bukkit.getWorlds().stream().filter(v->v.getEnvironment()==World.Environment.NETHER).findFirst().orElseThrow();
            for(World v:Bukkit.getWorlds()){
                v.setGameRule(GameRules.SPAWN_MOBS,false);
                v.setGameRule(GameRules.SPAWNER_BLOCKS_WORK,false);
                v.setGameRule(GameRules.MOB_DROPS,false);
                v.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION,false);
                v.setGameRule(GameRules.MOB_GRIEFING,false);
            }
            w.setDifficulty(Difficulty.NORMAL);
            var selected=List.of(System.getProperty("lab.lanes","all").split(","));
            for(String line:Files.readAllLines(Path.of("layout.csv"))){
                if(line.startsWith("site,"))continue;
                String[] a=line.split(",");
                if(!selected.contains("all")&&!selected.contains(a[0]))continue;
                Site s=sites.computeIfAbsent(a[0],n->new Site(n,Integer.parseInt(a[1])));
                s.pads.add(new Pad(Integer.parseInt(a[2]),Integer.parseInt(a[3]),Integer.parseInt(a[4]),
                        Integer.parseInt(a[5]),a[6].equals("1")));
            }
            if(sites.isEmpty())throw new IllegalArgumentException("Empty trial");
            rows=out("trials.csv");
            rows.println("site,piece,run,pack,kit,pattern,span,cooldown,ticks,dead,hp,waves,piglin,brute,hoglin,crossbow,undelivered,mobHits,ownerDamage,shotHits,shotDamage,envHits,envDamage,mobLost,wolfKills,wolfHits,wolfDamage,wolfLost,bites,bitDamage,mobOwnerTicks,mobWolfTicks,firstSwitch,mutualBlocked,mutualErased,mutualLive,crossHits,crossDamage,moveTicks,travel,forcedPackets,lavaTicks,wolfLava,foesLeft,firstHit,firstBite,contacts");
            events=out("events.csv.gz");
            events.println("site,run,t,action,slot,other,type,value,x,y,z");
            frames=out("frames.csv.gz");
            frames.println("site,run,t,slot,kind,x,y,z,hp,goal,ground,fire,lava");
            Bukkit.getPluginManager().registerEvents(this,this);
            Bukkit.getScheduler().runTaskTimer(this,this::run,40,1);
        }catch(Throwable e){fail(e);}
    }
    private void fail(Throwable e){
        getLogger().log(java.util.logging.Level.SEVERE,"BASTION_FAIL",e);
        Bukkit.getScheduler().cancelTasks(this);
        Bukkit.shutdown();
    }
    private void run(){
        try{
            if(start<sites.size()){
                new ArrayList<>(sites.values()).get(start++).ready();
                return;
            }
            tick++;
            if(tick==-60){
                Bukkit.getServerTickManager().setTickRate(Integer.getInteger("lab.rate",100));
                for(Site site:sites.values()){
                    site.purge();
                    trials.add(new Trial(site,OFFSET+cycle));
                }
            }
            boolean done=true;
            for(Trial trial:trials)if(!trial.finished){
                trial.play();
                done&=trial.finished;
            }
            if(!done)return;
            rows.flush();frames.flush();events.flush();
            getLogger().info("BASTION_ROUND "+(OFFSET+cycle)+" "+tick);
            for(Trial trial:trials)trial.clean();
            trials.clear();active.clear();
            if(++cycle<CYCLES){tick=-61;return;}
            for(var stream:List.of(rows,events,frames)){
                stream.close();
                if(stream.checkError())throw new IOException("Cannot save data");
            }
            getLogger().info("BASTION_OK");
            Bukkit.getScheduler().cancelTasks(this);
            Bukkit.shutdown();
        }catch(Throwable e){fail(e);}
    }

    private static boolean pig(Entity a){return a instanceof Piglin||a instanceof PiglinBrute;}
    private static boolean pair(Entity a,Entity b){
        return a instanceof Hoglin&&pig(b)||pig(a)&&b instanceof Hoglin;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void aggro(EntityTargetLivingEntityEvent e){
        var trial=active.get(e.getEntity().getUniqueId());
        if(trial==null||!pair(e.getEntity(),e.getTarget()))return;
        e.setCancelled(true);
        trial.blocked++;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void contact(EntityDamageEvent e){
        var trial=active.get(e.getEntity().getUniqueId());
        if(trial!=null&&!trial.finished&&tick>=1&&e.getFinalDamage()>0)trial.hit(e);
    }
    private final class Trial {
        final Site site;
        final int run;
        final Fake owner;
        final List<Mob> hostiles=new ArrayList<>();
        final List<Wolf> dogs=new ArrayList<>();
        final Map<UUID,Integer> slots=new HashMap<>();
        final List<Want> queued=new ArrayList<>();
        final Random rng;
        final String prefix;
        private record Want(int type,double angle,double radius,boolean ranged){}
        Vec3 packet;
        Location dest;
        boolean finished;
        double travel,phase;
        int waves,piglin,brute,hoglin,archer,ownerHits,loss,arrows,shotDamage,envHits,envDamage,killed,
            dogHits,dogLoss,bites,bitten,mobOwner,mobWolf,firstSwitch=-1,blocked,cleared,mutual,crossHits,crossDamage,
            moved,packets,lava,wolfLava,firstHit=-1,firstBite=-1,contacts,nextDodge=1;
        Trial(Site s,int run)throws Exception{
            this.site=s;this.run=run;
            prefix=site.name+","+run+",";
            rng=new Random(23177L*run+site.name.hashCode());
            phase=rng.nextDouble()*Math.PI*2;
            Location a=site.center;
            int number=trials.size()+100*(run+1);
            owner=new Fake(new UUID(7544,number),"Keep"+number,w,a.getX(),a.getY(),a.getZ());
            if(owner.bukkit.getWorld()!=w)throw new AssertionError("Wrong dimension");
            owner.onMotion=v->packet=v;
            reg(owner.bukkit,-1);
            String alloy=KIT.equals("diamond")?"DIAMOND_":"IRON_";
            var inv=owner.bukkit.getInventory();
            inv.setHelmet(ItemStack.of(Material.valueOf(alloy+"HELMET")));
            inv.setChestplate(ItemStack.of(Material.valueOf(alloy+"CHESTPLATE")));
            inv.setLeggings(ItemStack.of(Material.valueOf(alloy+"LEGGINGS")));
            inv.setBoots(ItemStack.of(Material.valueOf(alloy+"BOOTS")));
        }
        void reg(Entity v,int slot){
            slots.put(v.getUniqueId(),slot);
            active.put(v.getUniqueId(),this);
        }
        int slot(Entity v){return v==null?-99:slots.getOrDefault(v.getUniqueId(),-98);}
        boolean alive(LivingEntity v){return v.isValid()&&!v.isDead();}
        void event(String action,LivingEntity v,Entity other,String type,int n){
            events.println(prefix+tick+","+action+","+slot(v)+","+slot(other)+","+type+","+n+","+q(v.getX())+","+q(v.getY())+","+q(v.getZ()));
        }

        Location pick(int type,double angle,double rad){
            boolean big=type==2;
            boolean dog=type==3;
            Location a=owner.bukkit.getLocation(),chosen=null;
            double best=1e10;
            for(Pad p:site.pads){
                if(big&&!p.square||dog&&p.walk>6)continue;
                Location q=position(p,big);
                double d=q.distance(a);
                if(d<(dog?1.05:2.60)||Math.abs(q.getY()-a.getY())>4&&!dog&&tick==1)continue;
                double delta=Math.atan2(q.getZ()-a.getZ(),q.getX()-a.getX())-angle;
                double score=Math.abs(d-rad)+2.8*(1-Math.cos(delta))+.35*p.walk+.95*Math.abs(q.getY()-a.getY());
                if(score>=best)continue;
                if(!stand(p.x,p.y,p.z)||big&&(!stand(p.x+1,p.y,p.z)||!stand(p.x,p.y,p.z+1)||!stand(p.x+1,p.y,p.z+1)))continue;
                double r=big?.72:.34;
                BoundingBox box=new BoundingBox(q.getX()-r,q.getY(),q.getZ()-r,q.getX()+r,q.getY()+(dog?.91:2),q.getZ()+r);
                if(!w.getNearbyEntities(box,v->v instanceof LivingEntity&&!v.isDead()).isEmpty())continue;
                best=score;chosen=q;
            }
            return chosen;
        }
        void pups(){
            for(int i=0;i<PACK;i++){
                Location at=pick(3,phase+(1+i*2.0/Math.max(PACK,1))*Math.PI,1.7);
                if(at==null)throw new AssertionError("No start at "+site.name);
                Wolf pet=w.spawn(at,Wolf.class,v->{
                    v.setTamed(true);v.setAdult();v.setOwner(owner.bukkit);v.setSitting(false);
                    v.setHealth(v.getAttribute(Attribute.MAX_HEALTH).getValue());
                    if(KIT.equals("coat"))v.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR));
                });
                reg(pet,i);
                dogs.add(pet);
                event("start",pet,null,"WOLF",q(pet.getHealth()));
            }
        }
        void wave(){
            double angle=phase+waves*2.4;
            boolean xbow=PATTERN.equals("mixed")&&(run+waves)%2==1;
            // Reserve the broadest standing pad for the hoglin first.
            for(int k:new int[]{2,0,1}){
                int dir=(run%2==0?1:-1)*k;
                queued.add(new Want(k,angle+dir*Math.PI*2/3,4.8+rng.nextDouble()*2,xbow&&k==0));
            }
            waves++;
        }
        void introduce(Want want,Location at){
            at.setDirection(owner.bukkit.getLocation().toVector().subtract(at.toVector()));
            Mob m=switch(want.type){
                case 0->w.spawn(at,Piglin.class,v->{
                    v.setAdult();v.setIsAbleToHunt(false);
                    v.getEquipment().setItemInMainHand(ItemStack.of(want.ranged?Material.CROSSBOW:Material.GOLDEN_SWORD));
                    v.getEquipment().setItemInOffHand(null);
                });
                case 1->w.spawn(at,PiglinBrute.class,v->v.getEquipment().setItemInMainHand(ItemStack.of(Material.GOLDEN_AXE)));
                case 2->w.spawn(at,Hoglin.class,v->{v.setAdult();v.setIsAbleToBeHunted(false);});
                default->throw new AssertionError();
            };
            if(!alive(m)||m.collidesAt(at))throw new AssertionError("Blocked spawn "+site.name+" "+m.getType()+" "+at);
            if(want.type==0)piglin++;else if(want.type==1)brute++;else hoglin++;
            if(want.ranged)archer++;
            reg(m,Math.max(PACK,10)+hostiles.size());
            hostiles.add(m);
            event("spawn",m,null,m.getType().name(),want.ranged?1:0);
            m.setTarget(owner.bukkit);
            var brain=((CraftMob)m).getHandle().getBrain();
            if(brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null)!=owner.nms)
                brain.setMemory(MemoryModuleType.ATTACK_TARGET,owner.nms);
        }
        LivingEntity goal(Mob m){
            var brain=((CraftMob)m).getHandle().getBrain();
            var ref=brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            LivingEntity target=ref==null?m.getTarget():(LivingEntity)ref.getBukkitEntity();
            if(pair(m,target)){
                brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
                if(pair(m,m.getTarget()))m.setTarget(null);
                cleared++;
            }
            if(pig(m)&&brain.hasMemoryValue(MemoryModuleType.ANGRY_AT)){
                var tag=brain.getMemory(MemoryModuleType.ANGRY_AT).orElse(null);
                if(tag!=null&&Bukkit.getEntity(tag) instanceof Hoglin){
                    brain.eraseMemory(MemoryModuleType.ANGRY_AT);
                    cleared++;
                }
            }
            ref=brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            target=ref==null?m.getTarget():(LivingEntity)ref.getBukkitEntity();
            if(pair(m,target)||pair(m,m.getTarget()))mutual++;
            return target;
        }
        void hit(EntityDamageEvent e){
            if(!(e.getEntity() instanceof LivingEntity v))return;
            int n=q(e.getFinalDamage());
            Entity other=e.getDamageSource().getCausingEntity();
            boolean arrow=e instanceof EntityDamageByEntityEvent by&&by.getDamager() instanceof Projectile;
            event("hit",v,other,e.getCause().name(),n);
            if(v==owner.bukkit){
                if(firstHit<0)firstHit=tick;
                if(other instanceof Mob){
                    ownerHits++;loss+=n;
                    if(arrow){arrows++;shotDamage+=n;}
                }else{envHits++;envDamage+=n;}
            }else if(v instanceof Wolf){dogHits++;dogLoss+=n;}
            else if(other instanceof Wolf){
                if(firstBite<0)firstBite=tick;
                bites++;bitten+=n;
                if(e.getFinalDamage()>=v.getHealth())killed++;
            }
            if(pair(v,other)){crossHits++;crossDamage+=n;}
        }
        boolean step(Location at,double x,double z){
            int y=at.getBlockY();
            for(double r:new double[]{.55,1.25,1.9}){
                int i=(int)Math.floor(at.getX()+x*r),k=(int)Math.floor(at.getZ()+z*r);
                if(stand(i,y,k))continue;
                if(stand(i,y+1,k)){y++;continue;}
                if(stand(i,y-1,k)){y--;continue;}
                return false;
            }
            return true;
        }
        void dodge(){
            Location a=owner.bukkit.getLocation();
            if(tick>=nextDodge){
                nextDodge=tick+5+(tick+run)%3;
                double high=-1e10;
                dest=null;
                for(int j=0;j<12;j++){
                    double angle=phase+j*Math.PI/6;
                    double dx=Math.cos(angle),dz=Math.sin(angle);
                    if(!step(a,dx,dz))continue;
                    Location b=a.clone().add(2*dx,0,2*dz);
                    double nearest=36,pressure=0;
                    for(Mob m:hostiles)if(alive(m)){
                        double d=m.getLocation().distanceSquared(b);
                        nearest=Math.min(nearest,d);
                        if(d<25)pressure+=1/(1+d);
                    }
                    double score=Math.sqrt(nearest)-pressure*5-.055*b.distanceSquared(site.center);
                    if(a.distanceSquared(site.center)>121)score-=b.distance(site.center);
                    if(score>high){high=score;dest=b;}
                }
            }
            if(dest==null)return;
            owner.look(dest.clone().add(0,1.45,0));
            var v=owner.nms.getDeltaMovement();
            if(!owner.nms.onGround()||v.horizontalDistance()>.195||Math.abs(v.y)>.1)return;
            double dx=dest.getX()-a.getX(),dz=dest.getZ()-a.getZ(),r=Math.hypot(dx,dz);
            if(r<.15||!step(a,dx/r,dz/r))return;
            double up=a.clone().add(dx/r*.63,0,dz/r*.63).getBlock().getType().isSolid()?.42:0;
            owner.nms.setDeltaMovement(v.add(.12*dx/r,up,.12*dz/r));
        }

        void frame(LivingEntity v,Entity other){
            if(!v.isCollidable()||!v.getCollidableExemptions().isEmpty())throw new AssertionError("Body exemptions");
            contacts++;
            if(tick%2==0||tick==1)frames.println(prefix+tick+","+slot(v)+","+v.getType()+","+q(v.getX())+","+q(v.getY())+","+q(v.getZ())+","+q(v.getHealth())+","+slot(other)+","+(v.isOnGround()?1:0)+","+(v.getFireTicks()>0?1:0)+","+(v.isInLava()?1:0));
        }
        void play()throws Exception{
            if(tick<1){
                owner.tick();
                if(tick==-8)pups();
                return;
            }
            if(!alive(owner.bukkit)){report();return;}
            owner.drain();
            if(packet!=null){owner.nms.setDeltaMovement(packet);packet=null;packets++;}
            if((tick-1)%EVERY==0)wave();
            if(!queued.isEmpty()&&tick%5==1){
                for(var it=queued.iterator();it.hasNext();){
                    var want=it.next();
                    Location at=pick(want.type,want.angle,want.radius);
                    if(at!=null){introduce(want,at);it.remove();}
                }
            }
            Location before=owner.bukkit.getLocation();
            dodge();
            owner.tick();
            if(!alive(owner.bukkit)){report();return;}
            double step=before.distance(owner.bukkit.getLocation());
            travel+=step;
            if(step>.06)moved++;
            if(owner.bukkit.isInLava())lava++;
            frame(owner.bukkit,null);
            for(Wolf v:dogs)if(alive(v)){
                if(v.isInLava())wolfLava++;
                frame(v,v.getTarget());
            }
            for(Mob m:hostiles)if(alive(m)){
                var target=goal(m);
                if(target==owner.bukkit)mobOwner++;
                if(target instanceof Wolf){mobWolf++;if(firstSwitch<0)firstSwitch=tick;}
                frame(m,target);
            }
            if(tick>=SPAN)report();
        }
        void report(){
            if(mutual>0)throw new AssertionError("Mutual targeting persisted");
            long left=hostiles.stream().filter(this::alive).count();
            long gone=dogs.stream().filter(v->!alive(v)).count();
            rows.println(site.name+","+site.part+","+run+","+PACK+","+KIT+","+PATTERN+","+SPAN+","+EVERY+","+tick+","+
                (alive(owner.bukkit)?0:1)+","+q(owner.bukkit.getHealth())+","+waves+","+piglin+","+brute+","+hoglin+","+archer+","+queued.size()+","+
                ownerHits+","+loss+","+arrows+","+shotDamage+","+envHits+","+envDamage+","+(hostiles.size()-left)+","+killed+","+
                dogHits+","+dogLoss+","+gone+","+bites+","+bitten+","+mobOwner+","+mobWolf+","+firstSwitch+","+
                blocked+","+cleared+","+mutual+","+crossHits+","+crossDamage+","+moved+","+q(travel)+","+packets+","+
                lava+","+wolfLava+","+left+","+firstHit+","+firstBite+","+contacts);
            finished=true;
            for(Mob m:hostiles)if(alive(m))m.remove();
            for(Wolf d:dogs)if(alive(d))d.remove();
            owner.leave();
        }
        void clean(){site.purge();}
    }
}
