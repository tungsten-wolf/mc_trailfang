package probe;

import java.util.ArrayList;
import java.util.List;
import java.io.*;
import java.util.zip.GZIPOutputStream;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.craftbukkit.entity.CraftLivingEntity;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Mortal guard fights. Both actors use survival movement and actual items. */
final class FloodLane extends FieldProbe.Lane {
    private final String terrain,style,policy,gear,duty;
    private final boolean distant;
    private int fled=-1,reengage=-1,hidden,maxHidden,escaped,stillHidden,wary,neutralHit,afterSwap,nearExit;
    private Fake visitor;
    private final int team,sign;
    private final List<Dog> dogs=new ArrayList<>();
    private Fake raider;
    private Vec3 rec,own;
    private Location source,aim;
    private int nextPour,attempt,pours,pickups,nextHit=1,hits,tries,sweep,splashHits,clusters,peakSweep,sweepAt=-1,sweepNow;
    private int t,stop,hot,fallen,deaths,maxWet,maxSlow,wetHead,wetAll,lastBite=-1,biteTime=-1,noBite,biteGap;
    private int bitesAll,hurtOwner,foeFall,foeKill,ownerKill,ownerClose,breach,wide,behind,boxed,cover,blockedFills,retreat;
    private int inFight,targ,wet,slow,wetSlow,outreach,stalled,stalledWet,readyWet,streak,air,wetAir,contacts,stack;
    private double loss,swordLoss,sweepLoss,lossWet,lossOwner,biteLoss,speedWet,speedDry;
    private PrintWriter frames;
    private String row;
    private boolean aiming,leave;
    private double endOwnerHp,endFoeHp,endPackHp;
    private String result;
    private boolean divingForOwner;
    private final java.util.Random mix;
    private final int phase,period,raidWindow,turnEvery;
    private int distinct,swings,readyContact,unused,spare,invulnerable,cutOff,stuckHit,ownerFullHit;
    private int reserves,stood,armed,quiet,skipped,rearmed,window=-1;
    private ItemStack[] backup;
    private int aimAt;

    FloodLane(FieldProbe app,String scene,int index) {
        super(app,scene,index);
        String[] v=scene.split("_");
        terrain=v[1];style=v[2];policy=v[3];team=Integer.parseInt(v[4]);gear=v[5];
        duty=v.length==6?"GUARD":v[6];
        distant=duty.equals("WILD")||duty.equals("VACANT");
        if(!List.of("GUARD","VACANT","WILD","NEAR").contains(duty))throw new IllegalArgumentException(scene);
        if(!List.of("PLAIN","POST","HALL","RIDGE","LAVA","LANES","STAIR").contains(terrain)
            || !List.of("KITE","STAND","RAID","RUN","CIRCLE","PUSH","BACK","RUSH","TURN","SWAP","HUNT","TRAP").contains(style)
            || !List.of("DRY","FEINT","FEET","SELF","CYCLE","STREAM","DROP","CROSS").contains(policy)
            || !List.of("PLATE","DEPTH","IRON","HEAVY","EDGE","COAT").contains(gear)
            || !List.of(1,3,6,12).contains(team))throw new IllegalArgumentException(scene);
        sign=run%2==0?1:-1;
        // A separate stream for fresh opponents. Shared across sizes and
        // candidates, independent of mob AI and the server's random tick order.
        mix=new java.util.Random(0x27f4dd28L+run*49667L);
        period=125+mix.nextInt(93);
        phase=mix.nextInt(42);
        raidWindow=44+mix.nextInt(48);
        turnEvery=21+mix.nextInt(27);
        nextPour=terrain.equals("POST")?4:9+run/2%3*4;
        if(fresh())nextPour=6+mix.nextInt(18);
    }

    private boolean fresh() {return style.equals("RUSH")||style.equals("TURN");}

    @Override int length(){return duty.equals("GUARD")?540:960;}

    @Override void build(){
        deck(-11,33,12);
        if(!duty.equals("GUARD")){
            for(int x=-6;x<=5;x++)for(int v=-1;v<=1;v++)world.getChunkAt(x,(z>>4)+v).addPluginChunkTicket(app);
            deck(-86,84,12);
            for(int y=0;y<=2;y++){
                for(int x:new int[]{-28,-56,46,68})fill(x,x,y,-3,3,Material.STONE);
                for(int k:new int[]{-12,12})fill(-86,84,y,k,k,Material.STONE);
                for(int x:new int[]{-86,84})fill(x,x,y,-12,12,Material.STONE);
            }
        }
        for(int y=0;y<3;y++){
            fill(-11,33,y,-12,-12,Material.STONE);
            fill(-11,33,y,12,12,Material.STONE);
            fill(-11,-11,y,-12,12,Material.STONE);
            fill(33,33,y,-12,12,Material.STONE);
            if(!duty.equals("GUARD")){
                fill(-11,-11,y,-9,9,Material.AIR);
                fill(33,33,y,-9,9,Material.AIR);
            }
            if(terrain.equals("HALL")||terrain.equals("LANES")){
                for(int k:new int[]{-1,1})fill(4,21,y,k*2,k*2,Material.STONE);
            }
        }
        if(terrain.equals("HALL")) fill(4,21,2,-1,1,Material.STONE);
        if(terrain.equals("STAIR")) {
            fill(6,17,0,-7,7,Material.STONE);
            fill(9,14,1,-7,7,Material.STONE);
        }
        if(ledge()){
            for(int y=-5;y<=-1;y++)for(int side:new int[]{-1,1}){
                int l=side<0?-11:2,h=side<0?-2:11;
                fill(4,21,y,l,h,y==-5?Material.OBSIDIAN:y==-4&&terrain.equals("LAVA")?Material.LAVA:Material.AIR);
            }
        }
    }
    boolean ledge(){return terrain.equals("RIDGE")||terrain.equals("LAVA");}
    boolean lane(){return ledge()||terrain.equals("HALL")||terrain.equals("LANES");}
    @Override void spawn() throws Exception {
        owner=fake(0,distant?-78.5:1.5,distant?7:0);
        raider=fake(1,distant?.75:3.75,0);
        if(!duty.equals("GUARD")){
            visitor=fake(2,1.5,8.5);
            actors.add(visitor.bukkit);
        }
        actors.add(raider.bukkit);
        raider.onMotion=v->rec=v;
        owner.onMotion=v->own=v;
        var inv=raider.bukkit.getInventory();
        boolean iron=gear.equals("IRON");
        boolean heavy=gear.equals("HEAVY");
        ItemStack[] pieces=new ItemStack[4];
        String[] slots={"BOOTS","LEGGINGS","CHESTPLATE","HELMET"};
        for(int k=0;k<4;k++) {
            pieces[k]=ItemStack.of(Material.valueOf((iron?"IRON_":"NETHERITE_")+slots[k]));
            if(heavy)pieces[k].addEnchantment(Enchantment.PROTECTION,4);
        }
        if(gear.equals("DEPTH")||heavy)pieces[0].addEnchantment(Enchantment.DEPTH_STRIDER,3);
        inv.setArmorContents(pieces);
        var sword=ItemStack.of(iron?Material.IRON_SWORD:Material.NETHERITE_SWORD);
        if(gear.equals("EDGE")||heavy)sword.addEnchantment(Enchantment.SWEEPING_EDGE,3);
        inv.setItem(0,sword);
        inv.setItem(1,ItemStack.of(Material.WATER_BUCKET));
        inv.setHeldItemSlot(0);
        for(int i=0;i<team;i++){
            double gap=i%3==0?0:i%3==1?-1.2:1.2;
            Wolf pet=pet(-1.5-1.16*(i/3),gap*sign);
            pet.setSitting(true);
            if(gear.equals("COAT"))pet.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR));
            if(wolf==null)wolf=pet;
            dogs.add(new Dog(pet));
        }
        raider.look(owner.bukkit.getEyeLocation());
        if(traced()){
            frames=new PrintWriter(new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(
                    new FileOutputStream("flood-"+kind+"-"+run+".csv.gz")),java.nio.charset.StandardCharsets.UTF_8)));
            frames.println("tick,slot,x,y,z,hp,wet,slow,reachable,bite,attack,close,srcX,srcZ,wait,why,immune");
        }
    }

    private boolean alive(LivingEntity v){return v.isValid()&&!v.isDead();}
    private double dist(LivingEntity v){return v.getLocation().distanceSquared(raider.bukkit.getLocation());}
    private Wolf closest(boolean canHit) {
        Wolf target=null;
        double best=Double.POSITIVE_INFINITY;
        for(Dog d:dogs)if(alive(d.pet)){
            double r=dist(d.pet);
            if(r<best&&(!canHit||reachable(d.pet))){target=d.pet;best=r;}
        }
        return target;
    }
    // Same geometric reach as the server, for the test sword. No packet tolerance.
    private boolean reachable(LivingEntity v) {
        var a=raider.nms;
        return dist(v)<20.25 && a.isWithinAttackRange(a.getInventory().getItem(0),
                ((CraftLivingEntity)v).getHandle().getBoundingBox(),0) && raider.bukkit.hasLineOfSight(v);
    }
    private void move(Fake f,double ax,double az,double speed){
        double len=Math.hypot(ax,az);
        var v=f.nms.getDeltaMovement();
        boolean water=f.bukkit.isInWater();
        if(!water&&(!f.nms.onGround()||Math.abs(v.y)>.1)||len<.25||v.horizontalDistance()>.17)return;
        double accel=water?Math.min(.02,speed):speed;
        double lift=water&&v.y<.05?.04:0;
        if(!water&&terrain.equals("STAIR")&&Math.abs(ax)>.3
                &&f.bukkit.getLocation().add(Math.signum(ax)*.65,0,0).getBlock().getType().isSolid())lift=.42;
        f.nms.setDeltaMovement(v.add(accel*ax/len,lift,accel*az/len));
    }

    void input(int tick) {
        if(raider==null)return;
        raider.drain();owner.drain();
        if(tick>1 && stop==0 && alive(raider.bukkit)){
            if(rec!=null){raider.nms.setDeltaMovement(rec);rec=null;}
            if(own!=null){owner.nms.setDeltaMovement(own);own=null;}
            var p=raider.bukkit;
            double x=p.getX(),dz=p.getZ()-z-.5;
            divingForOwner=style.equals("RAID") && tick%162>75 ||
                    style.equals("RUSH") && (tick+phase)%period>=period-raidWindow;
            if(!distant&&alive(owner.bukkit)){
                double ox=owner.bukkit.getX();
                double side=sign*(tick/42%2==0?2.15:-2.15);
                double goal=style.equals("RAID")&&tick>=74?.5:1.5;
                if(fresh()){
                    goal=1.1+.7*Math.sin(tick*.034+phase);
                    side=sign*2.35*Math.cos((tick+phase)*Math.PI/turnEvery);
                }
                move(owner,goal-ox,z+.5+side-owner.bukkit.getZ(),.062);
            }
            Wolf w=closest(false);
            if(w!=null){
                double dx=x-w.getX(),away=p.getZ()-w.getZ(),r=Math.hypot(dx,away);
                boolean parallel=lane()&&x>3&&x<22;
                double post=terrain.equals("POST")?3.5:9.5;
                double gx=post,gz=0;
                if(style.equals("STAND")||style.equals("PUSH")){
                    if(style.equals("PUSH")&&tick>36&&r>2.35)gx=w.getX()+1.8;
                }else if(divingForOwner){
                    gx=owner.bukkit.getX();
                    gz=owner.bukkit.getZ()-z-.5;
                }else if(style.equals("RUN")){
                    if(x>25)leave=true;else if(x<3)leave=false;
                    gx=leave?1:27;
                }else if(style.equals("CIRCLE")){
                    gx=9+Math.sin(tick*.026)*6;
                    gz=sign*6*Math.cos(tick*.026);
                }else{
                    if(tick>17||terrain.equals("POST")){
                        double scale=Math.clamp((2.82-r)*1.85,-1.85,2.35)/Math.max(r,.1);
                        gx=x+dx*scale;
                        gz=dz+away*scale;
                        if(fresh()){
                            double sweep=sign*((tick+phase)/turnEvery%2==0?1.15:-1.15)/Math.max(.1,r);
                            gx+=away*sweep;gz-=dx*sweep;
                        }else if(!style.equals("BACK"))gz+=sign*(tick/36%2==0?.95:-.95);
                    }
                }
                if(!style.equals("RAID")&&!divingForOwner)gx=Math.max(2.8,gx);
                if((style.equals("SWAP")||style.equals("TRAP"))||style.equals("HUNT")){
                    if(tick>190&&tick<280){gx=10;gz=0;}
                    if(tick>=280||style.equals("HUNT")&&r>3.8){
                        if(r>3.2){gx=w.getX();gz=w.getZ()-z-.5;}
                        if((style.equals("SWAP")||style.equals("TRAP"))&&tick>=280){gx=-2;gz=0;}
                    }
                }
                move(raider,Math.min(gx,29)-x,(parallel?0:Math.clamp(gz,-8,8))-dz,.093);
                if(!aiming)raider.look(w.getLocation().add(0,.42,0));
            }
        }
        if(visitor!=null)visitor.tick();
        if(alive(raider.bukkit))raider.tick();
    }

    private Location target(Wolf w) {
        var p=raider.bukkit;
        boolean self=policy.equals("SELF")||policy.equals("CYCLE")||policy.equals("DROP");
        double x=self?p.getX():w.getX(),y=self?p.getY():w.getY(),k=self?p.getZ():w.getZ();
        if(policy.equals("STREAM")||policy.equals("FEINT")){x=.7*p.getX()+.3*w.getX();k=.7*p.getZ()+.3*w.getZ();}
        if(policy.equals("CROSS")){x=.5*(p.getX()+w.getX());k+=sign*1.16;}
        if(terrain.equals("POST")&&!self&&p.getX()<4.25){x=0.5;k=z+.5;}
        Location dest=new Location(world,Math.floor(x)+.5,Math.floor(y)+.1,Math.floor(k)+.5);
        for(int h=0;h<3;h++){
            if(dest.getBlock().getType().isSolid())break;
            dest.subtract(0,1,0);
        }
        return dest.getBlock().getLocation().add(.5,.95,.5);
    }
    boolean bucket(Wolf w) {
        if(policy.equals("DRY"))return false;
        var f=raider.bukkit;
        var inv=f.getInventory();
        if(!aiming) {
            if(t<nextPour)return false;
            if(source!=null&&!policy.equals("CYCLE")&&!policy.equals("DROP"))return false;
            Location want=source==null?target(w):source;
            if(want.distanceSquared(f.getEyeLocation())>4.48*4.48){
                if(source!=null)blockedFills++;
                return false;
            }
            aim=want;aiming=true;aimAt=t+2+run/2%2;
            inv.setHeldItemSlot(1);
        }
        raider.look(aim);
        if(t<aimAt)return true;
        aiming=false;
        if(policy.equals("FEINT")){
            attempt++;nextPour=t+36;
        }else{
            var a=raider.nms;
            boolean scoop=source!=null;
            var look=f.rayTraceBlocks(4.5,scoop?org.bukkit.FluidCollisionMode.SOURCE_ONLY:org.bukkit.FluidCollisionMode.NEVER);
            Block b=look==null?null:look.getHitBlock();
            if(scoop)nextPour=t+5;else{attempt++;nextPour=t+9;}
            if(b!=null&&(scoop?b.equals(source.getBlock()):look.getHitBlockFace()==org.bukkit.block.BlockFace.UP&&b.getRelative(0,1,0).isEmpty())){
                a.gameMode.useItem(a,a.level(),a.getMainHandItem(),InteractionHand.MAIN_HAND);
                if(!scoop&&inv.getItemInMainHand().getType()==Material.BUCKET&&b.getRelative(0,1,0).getType()==Material.WATER){
                    source=b.getRelative(0,1,0).getLocation().add(.5,.45,.5);
                    pours++;
                    nextPour=t+(policy.equals("DROP")?8:28+run/2%3*9);
                    note("POUR",source);
                }else if(scoop&&inv.getItemInMainHand().getType()==Material.WATER_BUCKET&&b.getType()!=Material.WATER){
                    note("FILL",source);
                    source=null;pickups++;nextPour=t+14;
                }
            }
        }
        inv.setHeldItemSlot(0);
        return true;
    }
    private void note(String name,Location a){
        app.getLogger().info("FLOOD_"+name+" "+kind+" "+run+" "+t+" "+a.getBlockX()+" "+(a.getBlockY()-FieldProbe.Y)+" "+(a.getBlockZ()-z));
    }
    private void hit(LivingEntity v) {
        if(v==null||!reachable(v))return;
        raider.look(v.getLocation().add(0,v.getHeight()*.52,0));
        // A nearer body can intercept an aimed swing.
        var eye=raider.bukkit.getEyeLocation();
        var result=world.rayTraceEntities(eye,eye.getDirection(),4.5,0,e->e==owner.bukkit||actors.contains(e)&&e!=raider.bukkit);
        if(result==null||!(result.getHitEntity() instanceof LivingEntity first)||!alive(first)||!reachable(first))return;
        tries++;
        raider.bukkit.attack(first);
        nextHit=t+13+run/4%3;
    }
    @Override void play(int tick) {
        if(stop!=0)return;
        t=tick;
        if(t==1)for(var d:dogs)GuardRead.check(d.pet,true,false);
        var p=raider.bukkit;
        Wolf first=closest(false);
        if(window>0 && lastBite<window)unused++;
        window=-1;
        if(!alive(p)||!alive(owner.bukkit)||first==null){finish();return;}
        if(t==1){
            hit(distant?wolf:owner.bukkit);
            if(tries!=1||(distant?wolfHits:ownerHits)!=1)throw new AssertionError("Missing opening hit "+kind+" "+run);
        }else if(!bucket(first)&&t>=nextHit&&raider.nms.getAttackStrengthScale(0)>=.91){
            if(divingForOwner&&reachable(owner.bukkit))hit(owner.bukkit);
            else hit(closest(true));
        }
        if(!alive(p)||!alive(owner.bukkit)||closest(false)==null){finish();return;}
        if(t==240&&(style.equals("SWAP")||style.equals("TRAP"))){
            var inv=p.getInventory();
            backup=inv.getArmorContents();
            for(int k=0;k<backup.length;k++)inv.setItem(9+k,backup[k]);
            inv.setArmorContents(new ItemStack[4]);
            var hand=inv.getItem(0);
            inv.setItem(2,hand);
            inv.setItem(0,ItemStack.of(Material.WOODEN_SWORD));
        }
        if(t==295 && style.equals("TRAP")){
            var inv=p.getInventory();
            inv.setArmorContents(backup);
            for(var part:inv.getArmorContents())if(part==null||part.getType().isAir())
                throw new AssertionError("Raider did not put armor back on");
            for(int k=0;k<backup.length;k++)inv.setItem(9+k,null);
            var bait=inv.getItem(0);
            inv.setItem(0,inv.getItem(2));
            inv.setItem(2,bait);
            rearmed=1;
        }
        if(!duty.equals("GUARD")&&t%5==0){
            int count=0;
            for(var d:dogs)if(alive(d.pet)){
                boolean out=GuardRead.gone(d.pet);
                if(out)count++;
                if(d.pet.getLocation().distanceSquared(d.post)>24*24)d.ran=true;
                if(d.pet.getTarget()==p&&fled>0&&reengage<0&&!out)reengage=t;
                if(d.pet.getTarget()==p&&out)wary++;
            }
            if(count>0&&fled<0)fled=t;
            maxHidden=Math.max(count,maxHidden);
            stillHidden=count;
            hidden+=count*5;
        }
        int loaded=0;
        int wetNow=0,slowNow=0,in=0,group=0,open=0,press=0,home=0;
        boolean ready=raider.bukkit.getInventory().getHeldItemSlot()==0&&t>=nextHit&&raider.nms.getAttackStrengthScale(0)>=.91;
        for(Dog d:dogs)if(alive(d.pet)){
            d.read(ready);
            if(d.damp){wetNow++;if(d.pinned)slowNow++;}
            if(d.inRange)in++;
            if(d.inRange && d.pet.getTarget()==p && d.clock.left==0)loaded++;
            if(d.gap)open++;
            if(dist(d.pet)<25)press++;
            if(d.pet.getLocation().distanceSquared(d.post)<16)home++;
            if(d.crowd)group++;
        }
        // Per-server-tick opportunity measures, not a count of wasted bites.
        if(loaded>0){
            if(p.getNoDamageTicks()>p.getMaximumNoDamageTicks()/2)invulnerable++;
            else {
                readyContact++;
                if(loaded>1)spare+=loaded-1;
                window=t;
            }
        }
        if(open>0 && ready && in==0)cutOff++;
        if(wetNow>0)wetHead++;
        if(wetNow==dogs.size())wetAll++;
        if(group>=2)boxed++;
        if(in>=2)stack++;
        if(in>=1)contacts++;
        if(press>=2)wide++;
        if(open>0&&in==0)noBite++;
        if(press==0&&p.getX()>12)retreat++;
        if(home==0&&p.getX()<3)breach++;
        if(home>0)cover++;
        if(owner.bukkit.getLocation().distanceSquared(p.getLocation())<=12.25)ownerClose++;
        if(p.getY()<FieldProbe.Y-1.5)foeFall++;
        maxWet=Math.max(maxWet,wetNow);maxSlow=Math.max(maxSlow,slowNow);
        if(lastBite>0&&t-lastBite>10&&in==0)biteGap++;
        frame(-2,owner.bukkit,0,0,0,0,0);
        frame(-1,p,0,0,0,0,0);
    }
    private void frame(int slot,LivingEntity v,int a,int b,int c,int d,int e){
        if(frames==null)return;
        frames.println(t+","+slot+","+Math.round(v.getX()*1000)+","+Math.round((v.getY()-FieldProbe.Y)*1000)+","
                +Math.round((v.getZ()-z-.5)*1000)+","+Math.round(v.getHealth()*1000)+","+(v.isInWater()?1:0)+","
                +a+","+b+","+c+","+d+","+e+","+(source==null?"-99,-99":source.getBlockX()+","+(source.getBlockZ()-z))+","
                +(slot<0?"0,"+(slot==-2?"OWNER":"PLAYER"):dogs.get(slot).clock.left+","+dogs.get(slot).clock.motive())
                +","+v.getNoDamageTicks());
    }

    private final class Dog {
        final Wolf pet;
        final Location post;
        boolean ran,checked,damp,pinned,gap,inRange,drop,burn,crowd;
        int consecutive;
        BiteMeter clock;
        boolean contributed;
        double lastX,lastZ;
        Dog(Wolf w){pet=w;post=w.getLocation();lastX=w.getX();lastZ=w.getZ();}
        void read(boolean ready){
            var p=raider.bukkit;
            if(clock==null)clock=new BiteMeter(pet);
            if(clock.read())swings++;
            if(pet.getTarget()==p && !clock.hidden) {
                if(pet.getLocation().distanceSquared(p.getLocation())>16)reserves++;
                else armed++;
            }
            if(pet.isSitting())stood++;
            if(clock.hidden)quiet++;
            if(clock.hidden && pet.getTarget()==p)skipped++;
            if(!pet.isCollidable() || !p.isCollidable() || !pet.getCollidableExemptions().isEmpty()
                    || !p.getCollidableExemptions().isEmpty())throw new AssertionError("Collision change");
            if(pet.getTarget()==p){
                if(t>=6&&!checked){GuardRead.check(pet,true,true);checked=true;}
                targ++;
            }else if(pet.getTarget()!=null) throw new AssertionError("Unexpected target "+kind+" "+pet.getTarget());
            if(pet.getY()<FieldProbe.Y-1.5)drop=true;
            if(pet.getFireTicks()>0||pet.isInLava())burn=true;
            double speed=Math.hypot(pet.getX()-lastX,pet.getZ()-lastZ);
            lastX=pet.getX();lastZ=pet.getZ();
            damp=pet.isInWater();pinned=speed<.10;
            boolean hit=reachable(pet);
            double reach=Math.clamp(1.3+.5*(p.getWidth()+pet.getWidth()),1.6,2.75);
            inRange=dist(pet)<=reach*reach&&pet.hasLineOfSight(p);
            gap=hit&&!inRange;
            inFight++;
            if(damp){wet++;speedWet+=speed;}else speedDry+=speed;
            if(pinned){slow++;if(damp)wetSlow++;}
            if(gap){
                outreach++;
                if(pinned){
                    stalled++;
                    if(damp){
                        stalledWet++;
                        if(ready)readyWet++;
                    }
                }
            }
            if(gap&&pinned&&damp){streak=Math.max(streak,++consecutive);}else consecutive=0;
            if(!pet.isOnGround()&&pet.getVelocity().getY()>.1){air++;if(damp)wetAir++;}
            crowd=false;
            for(Dog d:dogs)if(d!=this&&alive(d.pet)){
                double dx=d.pet.getX()-lastX,dz=d.pet.getZ()-lastZ;
                if(dx*dx+dz*dz<.92*.92&&Math.abs(d.pet.getY()-pet.getY())<.9){
                    crowd=true;
                    if(gap&&pinned&&dx*(p.getX()-lastX)+dz*(p.getZ()-lastZ)<0){behind++;break;}
                }
            }
            frame(dogs.indexOf(this),pet,pinned?1:0,hit?1:0,inRange?1:0,pet.getTarget()==p?1:0,crowd?1:0);
        }
    }

    int who(Entity e) {
        if(e==owner.bukkit)return -2;
        if(e==raider.bukkit)return -1;
        for(int i=0;i<team;i++)if(e==dogs.get(i).pet)return i;
        return -3;
    }
    @Override void hurt(EntityDamageEvent e,int tick) {
        if(stop!=0||e.getFinalDamage()<=0)return;
        super.hurt(e,tick);
        int v=who(e.getEntity()),a=e instanceof EntityDamageByEntityEvent h?who(h.getDamager()):-3;
        double n=e.getFinalDamage();
        if(visitor!=null&&e.getEntity()==visitor.bukkit&&a>=0)neutralHit++;
        if(v==-1&&a>=0&&tick>=241)afterSwap++;
        if(v>=0){
            loss+=n;
            if(a==-1){
                if(e.getEntity().isInWater()){splashHits++;lossWet+=n;}
                if(e.getCause()==EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) {
                    if(sweepAt!=tick){sweepAt=tick;clusters++;sweepNow=0;}
                    peakSweep=Math.max(peakSweep,++sweepNow);
                    sweep++;sweepLoss+=n;
                }else {hits++;swordLoss+=n;
                    var d=dogs.get(v);
                    if(d.damp && d.gap && d.pinned)stuckHit++;
                }
            }
        }else if(v==-1&&a>=0){
            var d=dogs.get(a);
            if(!d.contributed){distinct++;d.contributed=true;}
            bitesAll++;biteLoss+=n;lastBite=tick;if(biteTime<0)biteTime=tick;}
        else if(v==-2&&tick>1){
            hurtOwner++;lossOwner+=n;
            if(e.getCause()==EntityDamageEvent.DamageCause.ENTITY_ATTACK)ownerFullHit++;
        }
        app.getLogger().info("FLOOD_HIT "+kind+" "+run+" "+tick+" "+v+" "+a+" "+e.getCause()+" "+f(n)+" "
            +(e.getEntity().isInWater()?1:0)+" "+f(e.getEntity().getX())+" "+f(e.getEntity().getZ()-z-.5));
    }
    // Several lanes share a clock. Finish a lane immediately when a side
    // falls. Later hits against an idle player can never change the verdict.
    private void finish(){
        if(stop!=0)return;
        stop=t;
        for(var d:dogs){
            if(d.clock!=null && alive(d.pet) && d.clock.read())swings++;
            if(!alive(d.pet))deaths++;
            else endPackHp+=d.pet.getHealth();
            if(d.drop)fallen++;
            if(d.ran)escaped++;
            if(d.burn)hot++;
        }
        foeKill=alive(raider.bukkit)?0:1;
        ownerKill=alive(owner.bukkit)?0:1;
        endOwnerHp=ownerKill==0?owner.bukkit.getHealth():0;
        endFoeHp=foeKill==0?raider.bukkit.getHealth():0;
        result=ownerKill>0?"OWNER":foeKill>0?"FOE":deaths==team?"PACK":"LIMIT";
    }
    @Override void close(){
        finish();
        if(frames!=null){frames.close();if(frames.checkError())throw new IllegalStateException("trace");}
        row=String.join(",",""+terrain,""+style,""+policy,""+team,""+gear,""+t,""+attempt,""+pours,""+pickups,""+blockedFills,""+tries,""+hits,""+sweep,""+clusters,""+peakSweep,""+splashHits,f(swordLoss),f(sweepLoss),f(loss),f(lossWet),f(lossOwner),""+hurtOwner,""+deaths,""+foeKill,""+ownerKill,""+fallen,""+hot,""+foeFall,""+bitesAll,""+biteTime,f(biteLoss),""+lastBite,""+biteGap,""+inFight,""+targ,""+wet,""+slow,""+wetSlow,""+outreach,""+stalled,""+stalledWet,""+readyWet,""+streak,""+air,""+wetAir,f(speedWet),f(speedDry),""+wetHead,""+wetAll,""+maxWet,""+maxSlow,""+contacts,""+stack,""+noBite,""+wide,""+behind,""+boxed,""+cover,""+breach,""+ownerClose,""+retreat,duty,""+fled,""+reengage,""+hidden,""+maxHidden,""+escaped,""+stillHidden,""+wary,""+neutralHit,""+afterSwap,""+distinct,""+swings,""+readyContact,""+unused,""+spare,""+invulnerable,""+cutOff,""+stuckHit,""+ownerFullHit,""+reserves,""+stood,""+armed,""+quiet,""+skipped,""+rearmed,result,f(endOwnerHp),f(endFoeHp),f(endPackHp));
        // The lane is over and these fake player IDs do not appear in another
        // phase. Avoid blocking all lanes on hundreds of player-data saves.
        owner.bukkit.setPersistent(false);
        raider.bukkit.setPersistent(false);
        if(visitor!=null){actors.remove(visitor.bukkit);visitor.bukkit.setPersistent(false);visitor.leave();}
        actors.remove(raider.bukkit);
        raider.leave();
        super.close();
    }
    @Override String header(){return super.header()+",terrain,style,policy,team,gear,t,attempt,pours,pickups,blockedFills,tries,hits,sweep,clusters,peakSweep,splashHits,swordLoss,sweepLoss,loss,lossWet,lossOwner,hurtOwner,deaths,foeKill,ownerKill,fallen,hot,foeFall,bitesAll,biteTime,biteLoss,lastBite,biteGap,inFight,targ,wet,slow,wetSlow,outreach,stalled,stalledWet,readyWet,streak,air,wetAir,speedWet,speedDry,wetHead,wetAll,maxWet,maxSlow,contacts,stack,noBite,wide,behind,boxed,cover,breach,ownerClose,retreat,duty,fled,reengage,hidden,maxHidden,escaped,stillHidden,wary,neutralHit,afterSwap,distinct,swings,readyContact,unused,spare,invulnerable,cutOff,stuckHit,ownerFullHit,reserves,seated,armed,quiet,skipped,rearmed,result,endOwnerHp,endFoeHp,endPackHp";}
    @Override String row(){return super.row()+","+row;}
}
