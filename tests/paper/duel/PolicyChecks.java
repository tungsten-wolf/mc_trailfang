package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.craftbukkit.entity.CraftWolf;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Random;
import java.util.function.IntUnaryOperator;

/** Simulated reaction delays and mouse tracking for one isolated Paper process.
 * No real client, saved player, live match or network is used as an opponent. */
public final class PolicyChecks extends DuelChecks {
    private record Step(int tick,int state,int action) {}
    private static final int COUNT=Integer.getInteger("wolves",1);
    private static final boolean COUNTER=Boolean.getBoolean("counter");
    private static final boolean SOLO=Boolean.getBoolean("solo");
    private static final boolean COVER=Boolean.getBoolean("cover");
    private static final String PARTNERS=System.getProperty("partners","");
    private static final String RIVAL=System.getProperty("rival","");
    private static final class Trace {
        final ArrayList<Step> steps=new ArrayList<>();
        final double[] reward=new double[OPEN+2];
        final Location[] path=new Location[OPEN+2];
        final Random rng;
        Wolf wolf;

        Trace(long seed){rng=new Random(seed);}

        int choose(int tick,int state,int count){
            int action=rng.nextInt(count);
            // Only the last order before the physics update is acted on.
            if(!steps.isEmpty() && steps.getLast().tick()==tick)steps.removeLast();
            steps.add(new Step(tick,state,action));
            return action;
        }
    }
    private final Trace[] traces=new Trace[COUNT];
    private Trace human;
    private boolean collect, learned, adversary, randomRival, controlRival;
    private int speedFlags, speedTicks;
    private Rival rival;
    private int seed, pattern, lag, delay, cooldown, chain, worst, previous, focus, crowd, crossfire;
    private int close, rear, locked, aligned, firstBite, attacks, exposure;
    private int supported, supportedTicks, openTicks, openRun, longestOpen;
    private double x, z, rate, speed, width, startX, phase, limit, yaw, pitch, noise;
    private double low, high;
    private boolean right;

    private int counter(int state) {
        int count=COUNT==1?14:28;
        if(randomRival)return human.rng.nextInt(count);
        if(controlRival)return Character.digit(System.getProperty("control").charAt(state),36);
        if(!adversary)return Character.digit(RIVAL.charAt(state),36);
        return human.choose(t,state,count);
    }

    private int choose(java.util.UUID id,int state) {
        if(!collect || adversary || t<2 || t>=OPEN)return 0;
        for(int i=0;i<COUNT;i++) {
            Trace tr=traces[i];
            if(id!=null && !tr.wolf.getUniqueId().equals(id))continue;
            // Rotate the explorer independently of the twelve patterns.
            // The other actors execute their trained policy and do not
            // contribute fictitious exploratory actions to the data.
            if(!PARTNERS.isEmpty() && i!=seed/12%COUNT)return PARTNERS.charAt(state)-'0';
            return tr.choose(t,state,COUNT==1 && !COUNTER?10:8);
        }
        throw new IllegalStateException("No such actor");
    }

    @Override void prepare(){
        resetScene();
        focus=crowd=crossfire=0;
        String mode=scene.substring(0,3);
        adversary=mode.equals("cpu") || mode.equals("npc");
        randomRival=mode.equals("rnd");
        controlRival=mode.equals("ctl");
        collect=adversary || mode.equals("mix") || mode.equals("fit");
        learned=!mode.equals("raw") && !mode.equals("old") && !mode.equals("npc");
        seed=Integer.parseInt(scene.substring(3));
        var rng=new Random(1585717L+seed*1000033L);
        human=new Trace(328933L+seed*100033L);
        // The scenario random stream is never read by the policy.
        pattern=seed%12;
        lag=rng.nextDouble()<.43?0:2+rng.nextInt(3);
        delay=switch(rng.nextInt(10)){
            case 0 -> 1;
            case 1,2,3,4 -> 2;
            case 5,6,7 -> 3;
            default -> 4;
        };
        limit=10+rng.nextDouble()*21;
        noise=rng.nextDouble()*2.4;
        cooldown=11+rng.nextInt(6);
        boolean combo=Boolean.getBoolean("combo");
        if(combo) {
            // The shorter tap-and-release profile. No captured paths,
            // user identifiers, client readings or combat traces are replayed.
            lag=seed%4==0?3:4;
            delay=seed%5==0?1:seed%5==1?3:2;
            cooldown=11+seed%3;
        }
        right=rng.nextBoolean();
        double gap=4.28+rng.nextDouble()*4.4;
        speed=.092+rng.nextDouble()*.138;
        rate=.024+rng.nextDouble()*.041;
        width=speed/rate;
        phase=rng.nextDouble()*Math.PI*2;
        startX=pattern==1 || pattern==3 || pattern==7?-5:pattern==2?5:0;
        x=startX;z=0;
        chain=worst=close=rear=locked=aligned=attacks=exposure=0;
        supported=supportedTicks=openTicks=openRun=longestOpen=0;
        speedFlags=speedTicks=0;
        firstBite=previous=-1;
        low=high=0;
        rival=switch(mode) {
            case "cpu","npc","mix","old","new","rnd","ctl","bot" -> new Rival(seed,this::counter,combo);
            default -> null;
        };
        if(collect && !adversary){
            try {
                var field=type(COUNTER?"RushCounter":COUNT==1?"RushPolicy":"RushFormation").getDeclaredField("experiment");
                field.setAccessible(true);
                if(COUNT==1)field.set(null,(IntUnaryOperator)state->choose(null,state));
                else field.set(null,(java.util.function.ToIntBiFunction<java.util.UUID,Integer>)this::choose);
            } catch(Exception e){throw new IllegalStateException("Use only the training build",e);}
        }
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        for(int i=0;i<COUNT;i++){
            int col=i%2;
            double offset=switch(i){case 1 -> -3;case 2 -> 3;case 3 -> 5;default -> 0;};
            var loc=new Location(world,x-gap-col,FLOOR,right?offset:-offset);
            var w=world.spawn(loc,Wolf.class,pet->{
                pet.addScoreboardTag("trailfang.rush");
                if(learned || SOLO)pet.addScoreboardTag("trailfang.learned");
                if(learned && COUNT>1)pet.addScoreboardTag("trailfang.squad");
                pet.setAdult();pet.setTamed(true);pet.setOwner(Bukkit.getOfflinePlayer(guardOwner));pet.setSitting(true);
                pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);pet.setHealth(400);
            });
            traces[i]=new Trace(328933L+seed*100033L+809L*i);
            traces[i].wolf=w;
            pack.add(w);
            Bukkit.getMobGoals().removeGoal(w,VanillaGoal.SIT_WHEN_ORDERED_TO);
        }
    }

    private void move(int tick) {
        double angle=rate*tick;
        double oscillation=width*(Math.sin(phase+angle)-Math.sin(phase));
        x=startX;z=0;
        switch(pattern){
            case 1 -> x+=Math.min(21,speed*tick);
            case 2 -> x-=Math.min(21,speed*tick);
            case 3 -> { x+=.50*speed*tick; z=.80*oscillation; }
            case 4 -> z=oscillation;
            case 5 -> { x=width*Math.sin(angle);z=width*(Math.cos(angle)-1); }
            case 6 -> { x=oscillation*.7; z=oscillation*.7; }
            case 7 -> { x+=Math.min(20,Math.max(0,tick-38)*speed); z=2*Math.sin(angle); }
            case 8 -> x=oscillation;
            case 9 -> { x=width*(Math.cos(angle)-1); z=width*Math.sin(angle); }
            case 10 -> { x=.40*oscillation; z=.62*width*Math.sin(1.4*angle); }
            case 11 -> { x=width*(Math.sin(angle)*.61); z=.44*width*Math.sin(2*angle); }
            default -> {}
        }
        if (!right)z=-z;
        x=Math.clamp(x,-18,18);
        z=Math.clamp(z,-18,18);
    }

    // Shared credit rewards a teammate creating an opening. Direct
    // consequences remain stronger for the animal actually involved.
    private void credit(int actor,double gain,double shared){
        if(adversary)return;
        for(int i=0;i<COUNT;i++)traces[i].reward[t]+=i==actor?gain:shared;
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void strike(EntityDamageByEntityEvent e){
        if(scene==null || t<0 || t>=OPEN || e.getFinalDamage()<=0)return;
        if(e.getDamager()==enemy.bukkit && pack.contains(e.getEntity())) {
            int actor=pack.indexOf(e.getEntity());
            if(e.getCause()==org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK){
                human.reward[t]+=1.55;
                credit(actor,-2.4,-.80);
                return;
            }
            if(e.getCause()!=org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK)return;
            chain=previous>=0 && t-previous<=28?chain+1:1;
            worst=Math.max(worst,chain);
            if(rival!=null)rival.hit(t);
            human.reward[t]+=4.0+(chain>1?1.4:0);
            credit(actor,-5.0-(chain>1?1.40:0),-1.70);
            previous=t;
        }else if(e.getEntity()==enemy.bukkit && pack.contains(e.getDamager())){
            chain=0;
            previous=-1;
            if(rival!=null)rival.bitten();
            human.reward[t]-=4.5;
            credit(pack.indexOf(e.getDamager()),COVER?5.5:5,COVER?3.2:2.50);
            if(firstBite<0)firstBite=t;
        }
    }

    private void outcomes(Trace trace,int stream) {
        var steps=trace.steps;
        for(int k=0;k<steps.size();k++) {
            var step=steps.get(k);
            var next=k+1<steps.size()?steps.get(k+1):null;
            int end=next==null?OPEN:next.tick();
            if(end<=step.tick())throw new IllegalStateException("Overlapping decisions");
            double gain=0,discount=1;
            for(int u=step.tick();u<end;u++){
                gain+=discount*trace.reward[u];
                discount*=.951;
            }
            log("step "+stream+","+step.tick()+","+step.state()+","+step.action()+","+
                Math.round(gain*100000)+","+(end-step.tick())+","+(next==null?-1:next.state()));
        }
    }

    // Target switches use only delayed positions. The reactive opponent
    // learns when to keep tracking its victim or look for an easier swing.
    private Location observeTarget() {
        int tick=Math.max(0,t-lag-delay);
        if(COUNT==1)return traces[0].path[tick];
        double rad=Math.toRadians(yaw),best=Double.POSITIVE_INFINITY;
        boolean stay=rival!=null && rival.stick();
        int pick=focus;
        for(int i=0;i<COUNT;i++){
            var pos=traces[i].path[tick];
            double dx=pos.getX()-x,dz=pos.getZ()-z;
            double d=Math.hypot(dx,dz);
            double dot=t==0?1:(-dx*Math.sin(rad)+dz*Math.cos(rad))/Math.max(.01,d);
            double cost=d+(1-dot)*(stay?2.5:.55)-(i==focus?(stay?1.7:.3):0);
            if(cost<best){best=cost;pick=i;}
        }
        focus=pick;
        return traces[pick].path[tick];
    }

    private void track(Trace trace,int index) throws Exception {
        var w=trace.wolf;
        Object c=pet(w);
        var get=type("Pack").getDeclaredMethod("state",c.getClass());
        get.setAccessible(true);
        Object state=get.invoke(null,c);
        var tr=field(state,"rushTrial");
        var p=field(tr,"policy");
        var foe=((java.util.Map<?,?>)field(state,"enemies")).get(enemy.bukkit.getUniqueId());
        Location dest=(Location)field(state,"goal");
        var pos=trace.path[t];
        var velocity=w.getVelocity();
        long now=(long)field(fang,"time");
        log("motion "+String.join(",",scene,""+t,""+index,""+w.isOnGround(),
            ""+pos.getX(),""+pos.getY(),""+pos.getZ(),""+x,""+z,""+yaw,
            ""+velocity.getX(),""+velocity.getZ(),
            ""+(dest==null?"":dest.getX()),""+(dest==null?"":dest.getZ()),
            ""+(now-(long)field(tr,"last")),""+(p==null?-1:field(p,"choice")),
            ""+(foe==null?-1:field(foe,"chain")),""+(foe==null?-1:now-(long)field(foe,"direct")),
            ""+direct,""+bites,""+sweep));
    }

    private void measure(Location eye) {
        int priorClose=close, priorExposure=exposure;
        var b=enemy.bukkit.getLocation();
        double rad=Math.toRadians(yaw);
        var ray=eye.getDirection();
        double firstHit=Double.POSITIVE_INFINITY;
        Wolf victim=null;
        boolean legal=false,any=false,front=false,back=false;
        double closest=Double.POSITIVE_INFINITY;
        for(int i=0;i<COUNT;i++){
            var trace=traces[i];
            var w=trace.wolf;
            var a=trace.path[t];
            var box=w.getBoundingBox();
            if(!collect){
                // Read only the native controller and attributes, never the
                // distance travelled (collisions and hits can add motion).
                var v=((CraftWolf)w).getHandle();
                speedTicks++;
                if(v.getMoveControl().getSpeedModifier()>1.000001 || v.getSpeed()>.345001f ||
                        w.getAttribute(Attribute.MOVEMENT_SPEED).getValue()>.345001){
                    if(speedFlags++==0)log("speedCheck "+scene+","+t+","+i+","+
                            v.getMoveControl().getSpeedModifier()+","+v.getSpeed()+","+
                            w.getAttribute(Attribute.MOVEMENT_SPEED).getValue()+","+
                            Bukkit.getMobGoals().getRunningGoals(w).stream().map(g->g.getKey().toString()).toList());
                }
            }
            double wx=a.getX()-x,wz=a.getZ()-z;
            double d2=a.distanceSquared(b);
            closest=Math.min(closest,d2);
            if(d2<=1.65*1.65){
                close++;
                if(wx*Math.sin(rad)-wz*Math.cos(rad)>0){
                    rear++;back=true;
                    trace.reward[t]+=.047;
                    human.reward[t]-=.047;
                    if(Math.hypot(wx-.5*Math.sin(rad),wz+.5*Math.cos(rad))<=.46){
                        locked++;
                        trace.reward[t]+=PARTNERS.isEmpty()?.035:.077;
                        human.reward[t]-=.035;
                    }
                }else front=true;
            }else if(i==0 && close==0 && t<45){
                low=Math.min(low,a.getZ());high=Math.max(high,a.getZ());
            }
            if(COUNT>1 && d2<16){
                // A pair counts once, with both members near the target.
                // Reversing the collar order must not change this test.
                for(int j=0;j<i;j++)if(traces[j].path[t].distanceSquared(b)<16 &&
                        traces[j].path[t].distanceSquared(a)<1.05*1.05){
                    crowd++;
                    // During unilateral refinement the other actors are
                    // predictable enough to penalize stacking more heavily.
                    double cost=PARTNERS.isEmpty()?.064:.132;
                    traces[j].reward[t]-=cost;
                    trace.reward[t]-=cost;
                }
            }
            double dx=Math.max(0,Math.abs(wx)-w.getWidth()/2);
            double dz=Math.max(0,Math.abs(wz)-w.getWidth()/2);
            double dy=Math.max(0,Math.max(box.getMinY()-eye.getY(),eye.getY()-box.getMaxY()));
            boolean inReach=dx*dx+dy*dy+dz*dz<=9;
            any|=inReach;
            if(inReach && d2>1.65*1.65){
                exposure++;
                trace.reward[t]-=.028;
                human.reward[t]+=.012;
            }
            if(!inReach)trace.reward[t]-=.017;
            var seen=trace.path[Math.max(0,t-lag)];
            var observed=box.clone().shift(seen.toVector().subtract(a.toVector()));
            var hit=observed.rayTrace(eye.toVector(),ray,3);
            if(hit!=null){
                trace.reward[t]-=.016;
                double dist=hit.getHitPosition().distanceSquared(eye.toVector());
                if(dist<firstHit){
                    victim=w;
                    legal=inReach;
                    firstHit=dist;
                }
            }
            if(a.getY()<FLOOR-2.5 && fallen.add(w.getUniqueId()))trace.reward[t]-=25;
        }
        // Count both wolf-ticks (same denominator as exposure) and
        // occupied ticks. A nearby ally is not proof of a successful bite.
        boolean atRisk=exposure>priorExposure, covered=close>priorClose;
        if(atRisk && covered){
            supported+=exposure-priorExposure;
            supportedTicks++;
        }
        if(atRisk && !covered){
            // Shared cost for moving inside sword range without any
            // potential bite. It cannot be dodged by swapping the leader.
            if(COVER) {
                double cost=.060*Math.min(2,exposure-priorExposure)+(openRun>=8?.055:0);
                for(var tr:traces)tr.reward[t]-=cost;
            }
            openTicks++;
            longestOpen=Math.max(longestOpen,++openRun);
        }else openRun=0;
        // An actual bite remains far more valuable than this short
        // positioning credit. Never reward idle distance or piling up.
        if(COVER && covered && atRisk)
            for(var tr:traces)tr.reward[t]+=.021;
        if(front && back){
            crossfire++;
            for(var tr:traces)tr.reward[t]+=.033;
        }
        if(!any)human.reward[t]-=.045;
        if(closest>4.8*4.8)human.reward[t]-=.048;
        if(victim!=null){
            aligned++;
            human.reward[t]+=.027;
            boolean ready=rival==null?t>=strikeAt:rival.ready(t);
            if(legal && ready && victim.hasLineOfSight(enemy.bukkit)){
                attacks++;
                new PlayerArmSwingEvent(enemy.bukkit,EquipmentSlot.HAND).callEvent();
                enemy.bukkit.attack(victim);
                if(rival!=null)rival.swung(t);
                strikeAt=t+cooldown;
            }
        }
    }

    @Override void play() throws Exception {
        if(t==0 && !built) {
            fill(-26,26,FLOOR,FLOOR+4,-26,26,Material.AIR);
            fill(-26,26,FLOOR-2,FLOOR-1,-26,26,Material.GRASS_BLOCK);
            built=true;
        }
        owner.place(-7,FLOOR,-13,true);
        for(var tr:traces)tr.path[t]=tr.wolf.getLocation();
        var observed=observeTarget();
        if(t<OPEN){
            if(rival==null)move(t);
            else {
                rival.walk(t,observed,x,z,cooldown);
                x+=rival.dx();
                z+=rival.dz();
            }
        }
        enemy.place(x,FLOOR,z,true);
        var eye=enemy.bukkit.getEyeLocation();
        var aim=observed.clone().add(0,.43,0);
        var target=eye.clone().setDirection(aim.toVector().subtract(eye.toVector()));
        if(t==0){yaw=target.getYaw();pitch=target.getPitch();}
        yaw+=Math.clamp(Math.IEEEremainder(target.getYaw()+noise*Math.sin(t*.307+phase)-yaw,360),-limit,limit);
        pitch+=Math.clamp(target.getPitch()+noise*Math.cos(t*.251+phase)-pitch,-limit,limit);
        eye.setYaw((float)yaw);eye.setPitch((float)pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(6)));
        if(t==2){
            engage();
            for(int i=0;i<COUNT;i++){
                Object c=pet(traces[i].wolf);
                var get=type("Pack").getDeclaredMethod("state",c.getClass());
                get.setAccessible(true);
                ((Random)field(get.invoke(null,c),"random")).setSeed(seed*30409L+17+239L*i);
            }
            strikeAt=7;
        }
        if(t>=2 && t<OPEN){
            measure(eye);
            if(Boolean.getBoolean("trace"))
                for(int i=0;i<COUNT;i++)track(traces[i],i);
        }
        if(t>=OPEN){
            if(adversary)outcomes(human,seed);
            else if(collect)for(int i=0;i<COUNT;i++)outcomes(traces[i],COUNT==1?seed:4*seed+i);
            String extra=COUNT>1?","+COUNT+","+sweep+","+crowd+","+crossfire:"";
            if(!collect)log("inputs "+scene+","+speedTicks+","+speedFlags);
            if(COUNT>1 && !collect)
                log("coverage "+String.join(",",scene,""+supported,""+(exposure-supported),
                        ""+supportedTicks,""+openTicks,""+longestOpen));
            log("result "+String.join(",",scene,""+seed,""+pattern,""+lag,""+delay,""+cooldown,
                ""+direct,""+bites,""+worst,""+firstBite,""+close,""+rear,""+locked,""+aligned,
                ""+attacks,""+exposure,""+Math.round(100*(high-low)),""+fallen.size(),""+ports)+extra);
            cleanUp();
        }
    }
    private boolean built;
}
