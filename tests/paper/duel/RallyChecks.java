package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.*;
import java.util.function.ToIntBiFunction;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.craftbukkit.entity.CraftWolf;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Terrain-specific Paper encounters. Only this disposable plugin knows
 * the seed, layout, score, release tick, or identity of the separated wolf. */
public final class RallyChecks extends DuelChecks {
    private static final String[] FIELDS={"rim","cut","flow","pond","split","bend"};
    private static final String HUNTER=System.getProperty("rival","");
    private static final int COUNT=Integer.getInteger("wolves",1);
    private static final int MAX_TICKS=462;
    private int horizon, stream;
    private static final int F=FLOOR;
    private record Step(int tick,int state,int action) {}
    private static final class Trace {
        final ArrayList<Step> steps=new ArrayList<>();
        final double[] reward=new double[MAX_TICKS+1];
        final Location[] path=new Location[MAX_TICKS+1];
        final Random random;
        Wolf wolf;
        Trace(int seed,int i){random=new Random(491891L+seed*1007663L+1367L*i);}
    }
    private final Trace[] tr=new Trace[COUNT];
    private int seed, field, lastField=-1, release, delay, cooldown, focus, hand;
    private int firstExit, firstJoin, firstBite, joins, stable, unsupported, exposure, hits, sweeps;
    private int blade, unanswered, longestChain, turnBite, trapped, crowd, early, later, idle, overspeed;
    private int reengage, assist, earlyEscape, soloExposure, overlap;
    private double bestWater, bestPartner;
    private int sourceX(){return stream==1?2:stream==3?4:0;}
    private int sourceZ(){return stream==2?4:1;}
    private boolean collect, script;
    private double x,y,z,x0,z0,yaw,pitch,limit,noise;
    private Rival rival;
    private Location start;

    // Terrain changes are always separated by teardown ticks.
    private void terrain() {
        int layout=field*4+stream;
        if(lastField==layout)return;
        lastField=layout;
        fill(-18,18,F-6,F+5,-15,15,Material.AIR);
        fill(-18,18,F-6,F-5,-15,15,Material.STONE);
        if(field<=1){
            fill(-16,16,F-4,F-1,0,0,Material.GLASS);
            fill(0,0,F-1,F-1,0,0,Material.AIR);
            fill(4,16,F-4,F-1,-6,6,Material.GRASS_BLOCK);
            fill(-16,-5,F-4,F-1,-5,5,Material.STONE);
            if(field==1) {
                // A second safe exit towards the near bank.
                fill(-4,3,F-4,F-2,1,5,Material.GRASS_BLOCK);
                fill(-2,1,F-4,F+1,-1,-1,Material.GLASS);
            }
            return;
        }
        fill(-16,16,F-4,F-1,-13,13,Material.GRASS_BLOCK);
        if(field==2) {
            // A source flowing into a right angle between glass and a stone wall.
            fill(-9,3,F,F+3,-1,-1,Material.GLASS);
            fill(-1,-1,F,F+2,0,4,Material.STONE);
            // Install the already spread gradient before there is a wolf.
            // The first episode must not get a dry head start.
            int sx=sourceX(),sz=sourceZ();
            for(int u=0;u<=sx+7;u++)for(int v=0;v<=sz+7;v++){
                int depth=Math.abs(u-sx)+Math.abs(v-sz);
                if(depth>7)continue;
                var water=(org.bukkit.block.data.Levelled)Material.WATER.createBlockData();
                water.setLevel(depth);
                world.getBlockAt(u,F,v).setBlockData(water,false);
            }
        } else if(field==3) {
            fill(-12,3,F-2,F-1,-10,10,Material.WATER);
            fill(4,5,F-1,F-1,-10,10,Material.WATER);
            fill(-12,4,F,F+1,-11,-11,Material.GLASS);
        } else if(field==4) {
            // Two routes past the same obstacle, with enough room to brake.
            fill(2,3,F,F+2,-2,2,Material.OAK_LEAVES);
            fill(6,6,F,F+1,-1,0,Material.GLASS);
        } else {
            fill(1,6,F-1,F-1,-3,1,Material.WATER);
            fill(2,5,F-2,F-2,-2,0,Material.WATER);
            fill(0,0,F,F+2,2,4,Material.GLASS);
            fill(4,4,F,F+2,-5,-4,Material.STONE);
        }
    }

    private Location spawn(int i,Random rng){
        if(i==0) {
            double shift=(rng.nextDouble()-.5)*.78;
            return switch(field) {
                case 0,1 -> new Location(world,.34+.36*rng.nextDouble(),F-1,.5+shift);
                case 2 -> new Location(world,.37+.30*rng.nextDouble(),F,.58+shift*.56);
                case 3 -> new Location(world,.18+rng.nextDouble(),F-(seed%2==0?1.32:.55),shift);
                default -> new Location(world,-1.8,F,shift);
            };
        }
        double a=6.45+rng.nextDouble()*1.35;
        double offset=(i==1?0:i==2?1:-1)*1.67;
        if(field<=1)return new Location(world,a+(i==1?0:1),F,.5+hand*offset);
        if(field==2)return new Location(world,a,F,2.9+offset);
        if(field==3)return new Location(world,a+.8,F,offset);
        return new Location(world,a+1.3,F,(field==4?hand*3.45:hand*3.8)+offset);
    }

    @Override void prepare() {
        resetScene();
        seed=Integer.parseInt(scene.substring(3));
        field=seed/24%FIELDS.length;
        stream=field==2?seed%24/6:0;
        horizon=field==2?MAX_TICKS:286;
        collect=scene.startsWith("fit");
        script=HUNTER.isEmpty();
        var rng=new Random(192737L+seed*1343369L);
        hand=rng.nextBoolean()?1:-1;
        release=90+rng.nextInt(31);
        cooldown=11+rng.nextInt(4);
        limit=14+rng.nextDouble()*20;
        delay=1+rng.nextInt(4);
        noise=rng.nextDouble()*1.8;
        focus=0;
        firstExit=firstJoin=firstBite=turnBite=-1;
        joins=stable=unsupported=exposure=hits=sweeps=blade=unanswered=longestChain=0;
        trapped=crowd=early=later=idle=overspeed=0;
        reengage=assist=-1;
        earlyEscape=soloExposure=overlap=0;
        bestWater=0;
        bestPartner=10;
        terrain();
        x=x0=switch(field){
            case 0,1 -> -1.36-rng.nextDouble()*.61;
            case 2 -> 1.84+rng.nextDouble()*.62;
            case 3 -> -1.55-rng.nextDouble()*.40;
            default -> -4.3-rng.nextDouble()*.42;
        };
        z=z0=switch(field){
            case 0,1 -> .37+rng.nextDouble()*.25;
            case 2 -> 1.77+rng.nextDouble()*.40;
            default -> (rng.nextDouble()-.5)*1.25;
        };
        y=field==3?F-1.5:F;
        rival=script?null:new Rival(seed,k->Character.digit(HUNTER.charAt(k),36),true);
        strikeAt=7;
        if(collect)try{
            var fn=type("Rally").getDeclaredField("experiment");
            fn.setAccessible(true);
            fn.set(null,(ToIntBiFunction<UUID,Integer>)this::choose);
        }catch(Exception e){throw new IllegalStateException("Expected disposable exploration JAR",e);}
        owner.place(-9,F,-9,true);
        enemy.place(x,y,z,field!=3);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        for(int i=0;i<COUNT;i++){
            var a=spawn(i,rng);
            var w=world.spawn(a,Wolf.class,r->{
                r.setAdult();
                r.addScoreboardTag("trailfang.rush");
                if(!scene.startsWith("raw")){
                    r.addScoreboardTag("trailfang.learned");
                    if(COUNT>1)r.addScoreboardTag("trailfang.squad");
                }
                r.setTamed(true);
                r.setOwner(Bukkit.getOfflinePlayer(guardOwner));
                r.setSitting(true);
                r.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                r.setHealth(400);
            });
            Bukkit.getMobGoals().removeGoal(w,VanillaGoal.SIT_WHEN_ORDERED_TO);
            tr[i]=new Trace(seed,i);
            tr[i].wolf=w;
            pack.add(w);
            if(i==0)start=a;
        }
    }

    private int choose(UUID id,int state) {
        if(!collect || t<2 || t>=horizon)return 0;
        for(Trace a:tr)if(a.wolf.getUniqueId().equals(id)){
            if(!a.steps.isEmpty() && a.steps.getLast().tick==t)return a.steps.getLast().action;
            int action=a.random.nextInt(6);
            a.steps.add(new Step(t,state,action));
            return action;
        }
        throw new IllegalStateException("Unexpected actor");
    }

    private void outcomes(Trace a,int index) {
        for(int k=0;k<a.steps.size();k++){
            var step=a.steps.get(k);
            var next=k+1<a.steps.size()?a.steps.get(k+1):null;
            int until=next==null?horizon:next.tick;
            if(until<=step.tick)throw new IllegalStateException("Overlapping orders");
            double gain=0,discount=1;
            for(int u=step.tick;u<until;u++){
                gain+=discount*a.reward[u];
                discount*=.951;
            }
            log("step "+(seed*4+index)+","+step.tick+","+step.state+","+step.action+","+
                    Math.round(gain*100000)+","+(until-step.tick)+","+(next==null?-1:next.state));
        }
    }

    private void credit(int i,double own,double shared) {
        for(int k=0;k<COUNT;k++)tr[k].reward[t]+=i==k?own:shared;
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void strike(EntityDamageByEntityEvent e){
        if(scene==null || t<0 || t>=horizon || e.getFinalDamage()<=0)return;
        if(e.getDamager()==enemy.bukkit && e.getEntity() instanceof Wolf w && pack.contains(w)) {
            int i=pack.indexOf(w);
            if(e.getCause()==DamageCause.ENTITY_SWEEP_ATTACK) {
                sweeps++;
                credit(i,-2.8,-1.25);
            }else if(e.getCause()==DamageCause.ENTITY_ATTACK) {
                hits++;
                if(rival!=null)rival.hit(t);
                longestChain=Math.max(longestChain,++unanswered);
                credit(i,-5.8-(unanswered>1?2:0),-2.3);
            }else return;
            if(i==0)blade++;
        } else if(e.getEntity()==enemy.bukkit && pack.contains(e.getDamager())){
            int i=pack.indexOf(e.getDamager());
            unanswered=0;
            if(rival!=null)rival.bitten();
            if(t<release)early++;
            else {
                later++;
                if(turnBite<0)turnBite=t-release;
            }
            if(i==0 && firstBite<0)firstBite=t;
            if(i!=0 && assist<0)assist=t;
            if(i==0 && firstJoin>=0 && reengage<0){
                reengage=t-firstJoin;
                credit(0,5.5,2.25);
            }
            credit(i,5.2,2.15);
        }
    }

    private void enemyMove() {
        int past=Math.max(0,t-delay);
        int selected=focus;
        double cost=Double.MAX_VALUE;
        for(int i=0;i<COUNT;i++){
            var a=tr[i].path[past];
            double range=Math.hypot(x-a.getX(),z-a.getZ());
            double v=range+Math.abs(a.getY()-y)-(i==focus?(rival!=null && rival.stick()?1.7:.3):0);
            if(t<36 && i>0)v+=1;
            if(v<cost){cost=v;selected=i;}
        }
        focus=selected;
        var a=tr[focus].path[past];
        if(t<release){
            if(rival!=null){
                rival.walk(t,a,x,z,cooldown);
                double bound=field<=1?.54:1.02;
                x=Math.clamp(x+rival.dx(),x0-bound,x0+bound);
                z=Math.clamp(z+rival.dz(),z0-(field<=1?.22:bound),z0+(field<=1?.22:bound));
            } else z=z0+hand*(field<=1?.13:.42)*Math.sin(t*.094);
        }else {
            // A real opening on the same side of the obstacle. No swings.
            double step=field==3?.09:.148;
            double end=x0-(field<=1?2.9:field==2?0:3.8);
            if(field==3) {
                x+=Math.clamp(7.9-x,-step,step);
                z+=Math.clamp(5.2-z,-.058,.058);
                double bed=x<4?F-1.50:x<6?F-.59:F;
                y+=Math.clamp(bed-y,-.12,.23);
            } else x+=Math.clamp(end-x,-step,step);
            if(field==2)z+=Math.clamp((stream==0?5.9:9.6)-z,-step,step);
        }
        enemy.place(x,y,z,field!=3);
        var eye=enemy.bukkit.getEyeLocation();
        var aim=t<release?a.clone().add(0,.43,0):field==2?eye.clone().add(0,0,6):
                field==3?eye.clone().add(6,0,4):eye.clone().add(-6,0,0);
        var look=eye.clone().setDirection(aim.toVector().subtract(eye.toVector()));
        if(t==0){yaw=look.getYaw();pitch=look.getPitch();}
        yaw+=Math.clamp(Math.IEEEremainder(look.getYaw()+noise*Math.sin(t*.39)-yaw,360),-limit,limit);
        pitch+=Math.clamp(look.getPitch()+noise*Math.cos(t*.25)-pitch,-limit,limit);
        eye.setYaw((float)yaw);
        eye.setPitch((float)pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(6)));
    }

    private static double horizontal(Location a,Location b) {
        return Math.hypot(a.getX()-b.getX(),a.getZ()-b.getZ());
    }

    private void scoreTick() {
        var eye=enemy.bukkit.getEyeLocation();
        var point=enemy.bukkit.getLocation();
        var ray=eye.getDirection();
        double firstHit=Double.POSITIVE_INFINITY;
        Wolf victim=null;
        boolean covered=false, exposedFirst=false;
        int threatened=0;
        var a=tr[0].path[t];
        double nearest=Double.POSITIVE_INFINITY;
        for(int i=0;i<COUNT;i++){
            var r=tr[i];
            Wolf w=r.wolf;
            var b=r.path[t];
            var box=w.getBoundingBox();
            var v=((CraftWolf)w).getHandle();
            if(v.getMoveControl().getSpeedModifier()>1.000001 || v.getSpeed()>.345001f ||
                    w.getAttribute(Attribute.MOVEMENT_SPEED).getValue()>.345001) {
                if(overspeed<4)log("speedCheck "+scene+","+t+","+i+","+v.getMoveControl().getSpeedModifier()
                        +","+v.getSpeed()+","+w.getAttribute(Attribute.MOVEMENT_SPEED).getValue()+","
                        +w.isInWater()+","+w.isSitting()+","+(w.getTarget()==enemy.bukkit)+","
                        +Bukkit.getMobGoals().getRunningGoals(w).stream().map(g->g.getKey().toString()).toList());
                overspeed++;
            }
            if(b.getY()<F-2.55 && fallen.add(w.getUniqueId()))credit(i,-38,-12);
            double d=b.distanceSquared(point);
            boolean close=d<=1.65*1.65;
            if(close && w.hasLineOfSight(enemy.bukkit))covered=true;
            if(t<release) {
                double dx=Math.max(0,Math.abs(b.getX()-x)-.5*w.getWidth());
                double dz=Math.max(0,Math.abs(b.getZ()-z)-.5*w.getWidth());
                double dy=Math.max(0,Math.max(box.getMinY()-eye.getY(),eye.getY()-box.getMaxY()));
                if(dx*dx+dy*dy+dz*dz<=9 && w.hasLineOfSight(enemy.bukkit)){
                    if(!close){
                        exposure++;
                        if(i==0)exposedFirst=true;
                        threatened++;
                        r.reward[t]-=.038;
                    }
                    var hit=box.rayTrace(eye.toVector(),ray,3);
                    if(hit!=null) {
                        double distance=hit.getHitPosition().distanceSquared(eye.toVector());
                        if(distance<firstHit){victim=w;firstHit=distance;}
                    }
                }
            }else if(!close)r.reward[t]-=.036;
            if(i>0 && !fallen.contains(w.getUniqueId()) && w.isOnGround() && !w.isInWater()
                    && tr[0].wolf.hasLineOfSight(w))nearest=Math.min(nearest,a.distance(b));
            for(int j=0;j<i;j++)if(b.distanceSquared(tr[j].path[t])<.90*.90){
                crowd++;
                if(t<release)overlap++;
                r.reward[t]-=.063;
                tr[j].reward[t]-=.063;
            }
        }
        if(!covered){
            unsupported+=threatened;
            if(exposedFirst)soloExposure++;
            if(threatened>0)for(var r:tr)r.reward[t]-=.022;
        }
        // Keep the same stagnation threshold for the legacy and new swimmer.
        // Ignore the brief slowing during a change of direction.
        if(t>=12 && horizontal(a,tr[0].path[t-10])<(tr[0].wolf.isInWater()?.12:.36)
                && a.distanceSquared(point)>1.65*1.65) {
            idle++;
            tr[0].reward[t]-=.06;
        }
        var wolf=tr[0].wolf;
        boolean landed=wolf.isOnGround() && !wolf.isInWater() && a.getY()>=F-.04 &&
                !fallen.contains(wolf.getUniqueId());
        // In the cut, reaching the wide lower bank is also a safe exit.
        // Still require five dry ticks there, with support under the paws.
        if(field==1 && a.getY()>=F-1.04 && a.getZ()>=1.65 && wolf.isOnGround()
                && !wolf.isInWater() && !fallen.contains(wolf.getUniqueId()))landed=true;
        boolean out=landed && horizontal(a,start)>=1.36;
        if(!out && firstExit<0 && field<4) {
            trapped++;
            tr[0].reward[t]-=.085;
        }
        stable=out?stable+1:0;
        if(stable>=5 && firstExit<0) {
            firstExit=t;
            if(field<4)credit(0,9.,2.2);
        }
        // First passage only. Surface distance cannot be farmed by
        // swimming in circles. Geometry is a training reward, never input
        // to the wolf. Only compact local states enter the shipped table.
        if(firstExit>=0 && t<release)earlyEscape=1;
        if(collect && !fallen.contains(wolf.getUniqueId())){
            if(field==2 && firstExit<0 && wolf.isInWater()){
                double depth=Math.abs(a.getX()-sourceX()-.5)+Math.abs(a.getZ()-sourceZ()-.5);
                double startDepth=Math.abs(start.getX()-sourceX()-.5)+Math.abs(start.getZ()-sourceZ()-.5);
                double gain=Math.min(8,depth)-startDepth;
                if(gain>bestWater){
                    credit(0,1.8*(gain-bestWater),.24*(gain-bestWater));
                    bestWater=gain;
                }
            }
            if(firstJoin<0 && nearest<bestPartner && nearest>=.92 && t>=4){
                double gain=Math.min(.40,bestPartner-nearest);
                credit(0,.94*gain,.54*gain);
                bestPartner=nearest;
            }
        }
        boolean joined=landed && (field>=4 || firstExit>=0) && nearest>=.92 && nearest<=4.25;
        joins=joined?joins+1:0;
        if(joins>=6 && firstJoin<0){
            firstJoin=t;
            credit(0,6.75,3.1);
        }
        if(joined && covered)credit(0,.047,.022);
        if(victim!=null && (rival==null?t>=strikeAt:rival.ready(t))){
            new PlayerArmSwingEvent(enemy.bukkit,EquipmentSlot.HAND).callEvent();
            enemy.bukkit.attack(victim);
            if(rival!=null)rival.swung(t);
            strikeAt=t+cooldown;
        }
    }

    @Override void play() throws Exception {
        owner.place(-9,F,-9,true);
        for(var r:tr)r.path[t]=r.wolf.getLocation();
        enemyMove();
        if(t==2){
            engage();
            for(int i=0;i<COUNT;i++){
                Object c=pet(tr[i].wolf);
                var get=type("Pack").getDeclaredMethod("state",c.getClass());
                get.setAccessible(true);
                ((Random)field(get.invoke(null,c),"random")).setSeed(seed*37009L+241L*i);
            }
        }
        if(t>=2 && t<horizon){
            scoreTick();
            if(Boolean.getBoolean("trace")){
                for(int i=0;i<COUNT;i++){
                    var w=tr[i].wolf;
                    var b=tr[i].path[t];
                    var n=((CraftWolf)w).getHandle();
                    Object state=((Map<?,?>)field(type("Pack"),"data")).get(pet(w));
                    Object rec=null;
                    if(state!=null)try {
                        rec=field(state,"rally");
                    }catch(NoSuchFieldException ignored) {}
                    Object order=rec==null?null:field(rec,"step");
                    Location goal=state==null?null:(Location)field(state,"goal");
                    log("walk "+String.join(",",scene,""+t,""+i,""+b.getX(),""+b.getY(),""+b.getZ(),
                            ""+w.isOnGround(),""+w.isInWater(),""+w.getPathfinder().hasPath(),""+w.isJumping(),
                            ""+x,""+y,""+z,""+yaw,""+hits,""+sweeps,""+early,""+later,""+n.getMoveControl().getSpeedModifier(),
                            ""+(order==null?-1:field(order,"phase")),""+(goal==null?0:goal.getX()),
                            ""+(goal==null?0:goal.getY()),""+(goal==null?0:goal.getZ()),
                            ""+w.hasLineOfSight(enemy.bukkit),""+w.isUnderWater(),""+w.getLocation().getBlock().getBlockData().getAsString().replace(',','/')));
                }
            }
        }
        if(t>=horizon) {
            if(collect)for(int i=0;i<COUNT;i++)outcomes(tr[i],i);
            log("result "+String.join(",",scene,""+seed,FIELDS[field],""+COUNT,""+release,""+hits,""+sweeps,
                ""+blade,""+longestChain,""+exposure,""+unsupported,""+crowd,""+idle,""+trapped,
                ""+firstExit,""+firstJoin,""+firstBite,""+early,""+later,""+turnBite,""+fallen.size(),""+ports,""+overspeed,
                ""+reengage,""+assist,""+earlyEscape,""+soloExposure,""+overlap));
            cleanUp();
        }
    }
}
