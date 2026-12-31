package lab;

import java.util.*;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.entity.*;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import org.bukkit.inventory.*;
import org.bukkit.util.Vector;

// An ordinary attacker: keys, reach and a sword. It sees late, looks
// about 50 degrees to either side, turns at the pace of a hand and is slow to
// notice a bite from behind. Those numbers come from recorded duels.
final class GuardLabRaider {
    enum Style {
        PUSH("주인만 노리고 밀고 들어옴",.2),
        CLEAR("늑대부터 떼어 냄",.9),
        DART("치고 빠짐",.45);
        final String label;
        final double anger;
        Style(String label,double anger){this.label=label;this.anger=anger;}
    }
    // Others are drawn three ticks behind on a screen.
    private static final int DRAWN=3,MEMORY=15,PAST=16;
    private static final double REACH=3;
    private static final class Sight {
        final Location[] past=new Location[PAST];
        int known=-100,notice=-1;
        Location ago(int now,int ticks){return past[Math.floorMod(now-ticks,PAST)];}
    }
    final GuardLabPuppet body;
    final Player player;
    final Style style;
    final boolean gems;
    private final Player owner;
    private final Random rng;
    private final Supplier<Location> anywhere;
    private final Map<LivingEntity,Sight> sights=new HashMap<>();
    private final int delay,settle;
    private final double limit,noise,phase;
    private double yaw,pitch,floor;
    private int now,swing=20,aimed,strafe=1,strafeUntil,walkUntil,backUntil,restUntil,runUntil,lastBite=-100,wall,bitten,stuck,shaken;
    private boolean rested,fleeing;
    private Wolf pest;
    private int pestUntil;
    private List<Location> route=List.of();
    private Location anchor;
    private int routed=-100,patience=8;
    int gone=-1;
    GuardLabRaider(String name,Location at,Player owner,Random rng,boolean gems,Supplier<Location> anywhere) throws ReflectiveOperationException {
        this(name,at,owner,rng,gems,anywhere,null);
    }
    /** Without a wanted style, one is drawn. */
    GuardLabRaider(String name,Location at,Player owner,Random rng,boolean gems,Supplier<Location> anywhere,Style wanted) throws ReflectiveOperationException {
        this.owner=owner;
        this.rng=rng;
        this.gems=gems;
        this.anywhere=anywhere;
        style=wanted!=null?wanted:Style.values()[rng.nextInt(3)];
        boolean quick=rng.nextBoolean();
        delay=DRAWN+(quick?3:5)+rng.nextInt(2);
        limit=quick?26:16;
        noise=quick?5:9;
        settle=quick?1:2;
        phase=rng.nextDouble()*Math.PI*2;
        body=new GuardLabPuppet(name,at);
        player=body.player;
        yaw=at.getYaw();
        floor=at.getY();
        anchor=at;
    }
    private ItemStack gear(String piece){return ItemStack.of(Material.valueOf((gems?"DIAMOND_":"IRON_")+piece));}
    private void equip(){
        var kit=player.getInventory();
        kit.clear();
        kit.setItem(0,gear("SWORD"));
        kit.setItem(1,gear("AXE"));
        kit.setArmorContents(new ItemStack[]{gear("BOOTS"),gear("LEGGINGS"),gear("CHESTPLATE"),gear("HELMET")});
        kit.setHeldItemSlot(0);
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setSaturation(5);
    }
    void tick(Collection<Wolf> pack) throws ReflectiveOperationException {
        now++;
        // The kit data pack hands out its own set on the first tick.
        if(now==3)equip();
        sights.keySet().removeIf(e->!e.isValid());
        look(owner);
        for(Wolf w:pack)if(w.isValid())look(w);
        if(now<PAST){body.tick((float)yaw,(float)pitch,0,0,false);return;}
        if(swing>0)swing--;
        if(bitten>0 && now%40==0)bitten--;
        choose(pack);
        var foe=foe();
        var way=move(foe,pack);
        aim(foe,way);
        press(way);
        if(!player.isDead())strike(pack);
    }
    private LivingEntity foe(){return pest!=null?pest:owner;}
    private void look(LivingEntity e){
        var s=sights.computeIfAbsent(e,k->new Sight());
        var at=e.getLocation();
        if(s.past[0]==null)Arrays.fill(s.past,at);
        s.past[now%PAST]=at;
        if(s.notice==now || facing(s.ago(now,DRAWN))>.64)s.known=now;
    }
    private double facing(Location at){
        double dx=at.getX()-player.getX(),dz=at.getZ()-player.getZ(),a=Math.toRadians(yaw);
        return (dz*Math.cos(a)-dx*Math.sin(a))/Math.max(.01,Math.hypot(dx,dz));
    }
    private double gap(Location at){return Math.hypot(at.getX()-player.getX(),at.getZ()-player.getZ());}
    private boolean knows(LivingEntity e){
        var s=sights.get(e);
        return s!=null && now-s.known<=MEMORY;
    }
    // Which one it is fighting. The owner, unless a wolf has its attention.
    private void choose(Collection<Wolf> pack){
        if(out()){pest=null;return;}
        if(pest!=null && (!pest.isValid() || now>pestUntil || gap(pest.getLocation())>5))pest=null;
        for(Wolf w:pack){
            var s=sights.get(w);
            if(s!=null && s.notice==now && rng.nextDouble()<style.anger){pest=w;pestUntil=now+20+rng.nextInt(25);}
        }
        if(pest!=null || style!=Style.CLEAR)return;
        for(Wolf w:pack)if(w.isValid() && !w.isSitting() && knows(w) && gap(w.getLocation())<4 &&
                (pest==null || gap(w.getLocation())<gap(pest.getLocation()))){pest=w;pestUntil=now+40;}
    }
    private boolean winded(){return now<restUntil && player.getHealth()<15;}
    // It has turned its back on the fight for now.
    private boolean out(){return winded() || now<runUntil;}
    // The nearest wolf it still believes to be behind it.
    private Wolf chaser(Collection<Wolf> pack){
        Wolf near=null;
        double least=9;
        for(Wolf w:pack){
            var s=sights.get(w);
            if(s==null || !w.isValid() || w.isSitting() || now-s.known>60 && now-lastBite>40)continue;
            double d=gap(s.ago(now,DRAWN));
            if(d<least){least=d;near=w;}
        }
        return near;
    }
    // Away from what is behind it, far from the owner, and not across the whole map.
    private Location refuge(Location at,Location danger){
        double ax=at.getX()-danger.getX(),az=at.getZ()-danger.getZ(),n=Math.max(.01,Math.hypot(ax,az)),most=Double.NEGATIVE_INFINITY;
        Location best=null;
        for(int i=0;i<30;i++){
            var spot=anywhere.get();
            if(spot==null)continue;
            double dx=spot.getX()-at.getX(),dz=spot.getZ()-at.getZ(),d=Math.hypot(dx,dz);
            if(d<8)continue;
            // Not uphill if it can be helped, and no sharp turns.
            double score=Math.min(20,spot.distance(owner.getLocation()))+7*(dx*ax+dz*az)/(d*n)+2*facing(spot)-.25*d-
                    1.5*Math.max(0,spot.getY()-at.getY());
            if(score>most){most=score;best=spot;}
        }
        return best;
    }
    // Where the legs should go, as a level direction. Null to stand.
    private Vector move(LivingEntity foe,Collection<Wolf> pack){
        var at=player.getLocation();
        // Plan from the ground below, also in the middle of a jump.
        if(player.isOnGround() || player.isInWater() || at.getY()<floor)floor=at.getY();
        at.setY(floor);
        fleeing=false;
        if(player.getHealth()<=7 && style!=Style.PUSH && !rested){
            // Out of breath: away from the fight once, then back in.
            rested=true;
            restUntil=now+200+rng.nextInt(100);
            route=List.of();
        }
        if(out()){
            var chaser=chaser(pack);
            // Nobody behind it any more.
            if(chaser==null && gap(owner.getLocation())>15){runUntil=0;return null;}
            fleeing=true;
            // The next stretch is chosen before this one ends.
            if(now-routed>60 || route.isEmpty() || now-routed>5 && gap(route.getLast())<4){
                var spot=refuge(at,(chaser==null?owner:chaser).getLocation());
                var next=spot==null?route:GuardLabRoute.find(at,spot);
                if(!next.isEmpty())route=next;
                routed=now;
            }
            var way=follow(at);
            return way!=null?way:at.toVector().subtract((chaser==null?owner:chaser).getLocation().toVector()).setY(0);
        }
        double d=gap(foe.getLocation());
        boolean level=Math.abs(foe.getY()-player.getY())<1.3;
        var to=foe.getLocation().toVector().subtract(at.toVector()).setY(0);
        if(to.lengthSquared()<1e-4)to=new Vector(1,0,0);
        to.normalize();
        var side=new Vector(to.getZ()*strafe,0,-to.getX()*strafe);
        if(now>=strafeUntil){strafe=-strafe;strafeUntil=now+12+rng.nextInt(35);}
        if(now<backUntil)return to.multiply(-1).add(side.multiply(.5));
        // On a slope one stands above the other and nothing is in between.
        double rise=Math.abs(foe.getY()-player.getY());
        boolean slope=d<4 && rise>.5 && rise<2.1 && player.hasLineOfSight(foe);
        if(!slope && (d>4.5 || !level || !GuardLabRoute.straight(at,foe.getLocation().set(foe.getX(),at.getY(),foe.getZ())))){
            boolean direct=GuardLabRoute.line(at,foe.getLocation());
            if(direct){route=List.of();return to;}
            if(now-routed>=patience){
                route=GuardLabRoute.find(at,foe.getLocation());
                routed=now;
                // No way in. Look again later instead of searching all the time.
                patience=route.isEmpty() || route.getLast().distance(foe.getLocation())>2.5?30:8;
            }
            return route.isEmpty()?d<6?side:null:follow(at);
        }
        route=List.of();
        // Around a raised shield rather than into it.
        if(foe==owner && owner.isBlocking() && player.getInventory().getHeldItemSlot()==0)return side.add(to.multiply(d>2.6?.6:-.3));
        double keep=foe==owner?2.5:2.2;
        return d>keep?to.add(side.multiply(d<3.5?.45:0)):d<keep-.8?to.multiply(-1).add(side.multiply(.5)):side;
    }
    private Vector follow(Location at){
        int next=-1;
        double least=Double.POSITIVE_INFINITY;
        for(int i=0;i<route.size();i++){
            double d=route.get(i).distance(at);
            if(d<least){least=d;next=i;}
        }
        if(next<0)return null;
        if(least<.6 && ++next>=route.size())return null;
        for(int i=Math.min(next+10,route.size()-1);i>next;i--)if(GuardLabRoute.line(at,route.get(i))){next=i;break;}
        var node=route.get(next);
        if(node.getY()>at.getY()+.6 && gap(node)<1.7 && !fleeing)wall=now;
        return node.toVector().subtract(at.toVector()).setY(0);
    }
    private void aim(LivingEntity foe,Vector way){
        var eye=player.getEyeLocation();
        double wantYaw,wantPitch;
        boolean travelling=way!=null && way.lengthSquared()>1e-4 && (fleeing || gap(foe.getLocation())>7);
        if(travelling){
            wantYaw=Math.toDegrees(Math.atan2(-way.getX(),way.getZ()));
            wantPitch=6;
        }else{
            var s=sights.get(foe);
            var seen=s.ago(now,delay).toVector();
            // It sees which way they run and leads them a little.
            seen.add(seen.clone().subtract(s.ago(now,delay+3).toVector()).setY(0).multiply(delay/6.));
            var to=seen.add(new Vector(0,foe==owner?1.2:.43,0)).subtract(eye.toVector());
            wantYaw=Math.toDegrees(Math.atan2(-to.getX(),to.getZ()));
            wantPitch=Math.toDegrees(-Math.atan2(to.getY(),Math.hypot(to.getX(),to.getZ())));
        }
        double shake=travelling?0:noise;
        yaw+=Math.clamp(Math.IEEEremainder(wantYaw+shake*Math.sin(now*.307+phase)-yaw,360)*.45,-limit,limit);
        pitch=Math.clamp(pitch+Math.clamp(wantPitch+shake*Math.cos(now*.251+phase)-pitch,-limit,limit),-90,90);
    }
    private void press(Vector way) throws ReflectiveOperationException {
        int forward=0,side=0;
        boolean jump=false,ground=player.isOnGround();
        if(way!=null && way.lengthSquared()>1e-4){
            double a=Math.toRadians(yaw),size=Math.hypot(way.getX(),way.getZ());
            double f=(way.getZ()*Math.cos(a)-way.getX()*Math.sin(a))/size,l=(way.getX()*Math.cos(a)+way.getZ()*Math.sin(a))/size;
            forward=f>.38?1:f<-.38?-1:0;
            side=l>.38?1:l<-.38?-1:0;
            // A ledge on the way, not the wall at its back in a fight.
            if(body.blocked() && forward>0 && (!route.isEmpty() || foe().getY()>player.getY()+.5 || gap(foe().getLocation())>4.5))wall=now;
            jump=ground && now-wall<=2;
            // Long runs are often made in leaps, and some blows from the air.
            double d=gap(owner.getLocation());
            // Nobody runs for their life without jumping.
            if(ground && fleeing && f>.8 && player.isSprinting() && !body.blocked() &&
                    GuardLabRoute.leap(player.getLocation(),way.getX(),way.getZ()))jump=true;
            if(ground && forward>0 && player.isSprinting() && d>9 && rng.nextInt(14)==0)jump=true;
            if(ground && forward>0 && d>2.2 && d<4 && swing<6 && pest==null && rng.nextInt(80)==0)jump=true;
            if(now%20==0){
                stuck=anchor.distance(player.getLocation())<.5?stuck+1:0;
                anchor=player.getLocation();
                if(stuck>=2 && d>4){shaken=now+12;routed=-100;stuck=0;}
            }
            if(now<shaken){side=strafe;jump=ground;}
        }
        if(player.isInWater())jump=true;
        boolean run=forward>0 && !body.blocked() && now>=walkUntil && player.getFoodLevel()>6 && !(player.isInWater() && ground);
        if(run!=player.isSprinting())player.setSprinting(run);
        body.tick((float)yaw,(float)pitch,forward,side,jump);
    }
    private void strike(Collection<Wolf> pack){
        boolean axe=player.getInventory().getHeldItemSlot()==1;
        if(!axe && owner.isBlocking() && pest==null && gap(owner.getLocation())<4 && rng.nextInt(20)==0){
            player.getInventory().setHeldItemSlot(1);
            swing=Math.max(swing,14);
            return;
        }
        if(axe && swing==0 && (!owner.isBlocking() || pest!=null)){
            player.getInventory().setHeldItemSlot(0);
            swing=10;
            return;
        }
        if(swing>0)return;
        var eye=player.getEyeLocation();
        var line=eye.getDirection();
        LivingEntity victim=null;
        double near=REACH;
        for(var entry:sights.entrySet()){
            var e=entry.getKey();
            if(!e.isValid() || e.isDead())continue;
            var drawn=entry.getValue().ago(now,DRAWN);
            var box=e.getBoundingBox().shift(drawn.toVector().subtract(e.getLocation().toVector()));
            var hit=box.contains(eye.toVector())?eye.toVector():null;
            if(hit==null){
                var ray=box.rayTrace(eye.toVector(),line,near);
                if(ray==null)continue;
                hit=ray.getHitPosition();
            }
            double d=hit.distance(eye.toVector());
            if(d>=near || d>.05 && eye.getWorld().rayTraceBlocks(eye,line,d,FluidCollisionMode.NEVER,true)!=null)continue;
            near=d;
            victim=e;
        }
        aimed=victim==null?0:aimed+1;
        boolean whiff=victim==null && gap(owner.getLocation())<4 && facing(owner.getLocation())>.95 && rng.nextInt(30)==0;
        if(victim==null && !whiff || victim!=null && aimed<=settle)return;
        aimed=0;
        swing=axe?gems?21:23:13;
        walkUntil=now+3+rng.nextInt(4);
        if(victim!=null)player.attack(victim);
        new PlayerArmSwingEvent(player,EquipmentSlot.HAND).callEvent();
        player.swingMainHand();
    }
    void landed(){
        if(style==Style.DART)backUntil=now+16+rng.nextInt(22);
    }
    void bitten(Wolf by){
        var s=sights.get(by);
        if(s==null)return;
        // A median of 34 ticks to face a bite from behind, 8 from beside.
        lastBite=now;
        s.notice=now+(facing(by.getLocation())<0?10+rng.nextInt(50):3+rng.nextInt(10));
        if(++bitten>=2 && style==Style.DART && !out() && gap(owner.getLocation())<5){
            runUntil=now+30+rng.nextInt(30);
            route=List.of();
            bitten=0;
        }
    }
    String state(){return winded()?"REST":now<runUntil?"RUN":now<backUntil?"BACK":pest!=null?"WOLF":"OWNER";}
}
