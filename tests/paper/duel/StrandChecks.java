package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.ItemStack;

/** Terrain copied from recorded duels: a one-block arena wall above the
 * void, notches and barrels in it, webs, and a swordsman at the waterside. */
public final class StrandChecks extends DuelChecks {
    private static final int WALL=-10;
    private final List<Location> starts=new ArrayList<>(), anchors=new ArrayList<>();
    private int[] still, left;
    private int chain, worst, idle, fallDamage, wetHits, engaged, wetTicks;
    private double foeX, foeY, foeZ;

    private boolean shore() { return scene.startsWith("shore") || scene.startsWith("swim"); }
    /** Someone afloat in a pool who stays there and strikes whoever comes nearest. */
    private boolean tide() { return scene.startsWith("tide"); }
    private boolean over() { return scene.startsWith("over") || scene.startsWith("lift") || scene.startsWith("ridge"); }
    private static Material barrier(String scene) {
        String[] names={"Vat","Hopper","Rod","Anvil","Pot","Bell","Pane","Dirt","Drip","Bush","Door"};
        Material[] blocks={Material.COMPOSTER,Material.HOPPER,Material.END_ROD,Material.ANVIL,Material.DECORATED_POT,Material.BELL,
                Material.GLASS_PANE,Material.DIRT,Material.POINTED_DRIPSTONE,Material.SWEET_BERRY_BUSH,Material.OAK_DOOR};
        for(int i=0;i<names.length;i++)if(scene.contains(names[i]))return blocks[i];
        throw new IllegalArgumentException(scene);
    }
    private boolean roost() { return scene.startsWith("roost"); }

    // Coordinates relative to the foot cell of the trapped wolf, as logged.
    private void part(int fy,int x1,int x2,int y1,int y2,int z1,int z2,Material m) {
        fill(WALL+x1,WALL+x2,fy+y1,fy+y2,z1,z2,m);
    }
    private void add(double x,double y,double z) {
        var at=new Location(world,x,y,z);
        starts.add(at);anchors.add(at);
        pack.add(world.spawn(at,Wolf.class,w -> {
            w.setAdult();w.setTamed(true);w.setOwner(Bukkit.getOfflinePlayer(guardOwner));w.setSitting(true);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);w.setHealth(400);
        }));
        Bukkit.getMobGoals().removeGoal(pack.getLast(),VanillaGoal.SIT_WHEN_ORDERED_TO);
    }
    @Override void prepare() {
        resetScene();
        starts.clear();anchors.clear();
        chain=worst=idle=fallDamage=wetHits=engaged=wetTicks=0;
        fill(-15,15,FLOOR-8,FLOOR+9,-15,15,Material.AIR);
        fill(WALL,14,FLOOR-3,FLOOR-1,-14,14,Material.GRASS_BLOCK);
        int f=FLOOR+4;
        double w=WALL;
        var sword=Material.DIAMOND_SWORD;
        if(scene.startsWith("holes")) {
            // Single-cell holes around the swordsman, with solid ground between them.
            for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)
                if(Math.max(Math.abs(x),Math.abs(z))>=2 && Math.floorMod(x+z,2)==0)fill(x,x,FLOOR-1,FLOOR-1,z,z,Material.AIR);
            if(scene.startsWith("holesIn"))add(2.5,FLOOR-1,.5);
            else add(.4,FLOOR,-7.4);
            if(scene.endsWith("3")) {add(6.5,FLOOR,.5);add(-6.5,FLOOR,.5);}
            foeX=scene.startsWith("holesIn")?.9:.5;foeY=FLOOR;foeZ=.5;
        } else if(over() && !scene.startsWith("ridge")) {
            // One row across the whole field, so there is no way round. The swordsman waits beyond it.
            fill(WALL,14,FLOOR,FLOOR,-1,-1,barrier(scene));
            fill(WALL,WALL,FLOOR,FLOOR+4,-14,14,Material.GLASS);
            fill(14,14,FLOOR,FLOOR+4,-14,14,Material.GLASS);
            if(scene.startsWith("lift"))fill(WALL+1,13,FLOOR,FLOOR,0,14,Material.STONE);
            foeX=2.5;foeY=scene.startsWith("lift")?FLOOR+1:FLOOR;
            foeZ=scene.endsWith("Near")?1.6:3.5;
            add(2.5,FLOOR,scene.endsWith("Far")?-7.5:-3.5);
            if(scene.endsWith("Pack")) {add(4.5,FLOOR,-3.5);add(.5,FLOOR,-3.5);}
        } else if(scene.startsWith("pen")) {
            // A corner of the arena, with one kind of block around the last free cell.
            fill(WALL,WALL,FLOOR,FLOOR+3,-14,14,Material.GLASS);
            fill(WALL,14,FLOOR,FLOOR+3,14,14,Material.GLASS);
            fill(WALL+1,WALL+2,FLOOR,FLOOR,12,13,barrier(scene));
            fill(WALL+1,WALL+1,FLOOR,FLOOR,13,13,Material.AIR);
            add(WALL+1.5,FLOOR,13.4);
            if(scene.endsWith("2"))add(WALL+7.5,FLOOR,10.5);
            foeX=WALL+3.35;foeY=FLOOR;foeZ=11.7;
        } else if(tide()) {
            fill(WALL,14,FLOOR-3,FLOOR-1,0,14,Material.WATER);
            fill(WALL,14,FLOOR-4,FLOOR-4,0,14,Material.STONE);
            fill(WALL,14,FLOOR-3,FLOOR+3,15,15,Material.GLASS);
            fill(WALL-1,WALL-1,FLOOR-3,FLOOR+3,0,14,Material.GLASS);
            fill(15,15,FLOOR-3,FLOOR+3,0,14,Material.GLASS);
            foeX=2.5;foeY=FLOOR-1.2;foeZ=scene.startsWith("tideNear")?1.9:7.5;
            int n=Character.isDigit(scene.charAt(scene.length()-1))?scene.charAt(scene.length()-1)-'0':1;
            // Some fights are joined when the pack is in the water already.
            double[][] in={{2.5,4},{-.8,8.6},{5.8,8.6},{2.5,11.2}}, out={{2.5,-3.5},{.6,-4},{4.4,-4},{6.2,-3.5}};
            for(int i=0;i<n;i++) {
                var q=(scene.startsWith("tideIn") || hunter()?in:out)[i];
                add(q[0],scene.startsWith("tideIn") || hunter()?FLOOR-.5:FLOOR,q[1]);
            }
        } else if(shore()) {
            fill(WALL,14,FLOOR-1,FLOOR-1,0,14,Material.WATER);
            fill(WALL,14,FLOOR-2,FLOOR-2,3,14,Material.WATER);
            fill(WALL,14,FLOOR-3,FLOOR+3,14,14,Material.GLASS);
            fill(WALL,WALL,FLOOR-3,FLOOR+3,0,14,Material.GLASS);
            fill(14,14,FLOOR-3,FLOOR+3,0,14,Material.GLASS);
            if(scene.startsWith("swim")) {
                add(1.7,FLOOR-.6,13.4);
                foeX=3.4;foeZ=11.2;
            } else {
                add(-.4,FLOOR,-5.4);
                if(scene.endsWith("3")){add(1.2,FLOOR,-5.4);add(-2,FLOOR,-5.4);}
                foeX=.5;foeZ=scene.startsWith("shoreLand")?-2.2:1.6;
            }
            foeY=scene.startsWith("swim")?FLOOR-1.1:FLOOR-1;
        } else if(scene.startsWith("ridge")) {
            // On top of the arena wall, one block wide.
            fill(WALL,WALL,FLOOR,FLOOR+3,-14,14,Material.GLASS);
            fill(WALL,WALL,f,f,-1,-1,barrier(scene));
            add(WALL+.6,f,-3.5);
            foeX=WALL+.5;foeY=f;foeZ=4.3;
        } else if(roost()) {
            fill(WALL,WALL,FLOOR,FLOOR+3,-14,14,Material.GLASS);
            if(scene.equals("roostHigh")) fill(WALL,WALL,FLOOR,FLOOR+8,-14,14,Material.GLASS);
            if(scene.equals("roostLava")) fill(WALL+1,WALL+4,FLOOR-1,FLOOR-1,-14,14,Material.LAVA);
            double y=scene.equals("roostHigh")?FLOOR+9:f;
            add(w+.6,y,-6.1);
            if(scene.equals("roost2"))add(w+.4,y,5.1);
            foeX=-2;foeY=FLOOR;foeZ=0;
        } else {
            fill(WALL,WALL,FLOOR,FLOOR+3,-14,14,Material.GLASS);
            foeX=w+1.2;
            switch(scene) {
                case "notch","notch4","notchVoid" -> {
                    f=FLOOR+3;
                    part(f,0,0,0,0,0,0,Material.AIR);
                    part(f,0,0,1,1,-1,-1,Material.COBBLESTONE);
                    part(f,0,0,1,1,1,1,Material.COBBLESTONE);
                    if(scene.equals("notchVoid"))fill(WALL+1,14,FLOOR-8,FLOOR-1,-14,14,Material.AIR);
                    add(w+.3,f,.35);
                    if(scene.equals("notch4")) {add(w+.5,f,.6);add(w+.5,f+1,-6.75);add(w+.5,f+1,6.7);}
                    foeY=f+2;foeZ=1.03;sword=Material.IRON_SWORD;
                }
                case "web" -> {
                    f=FLOOR+3;
                    part(f,0,0,0,0,0,0,Material.AIR);
                    part(f,1,2,-1,-1,0,0,Material.STONE);
                    part(f,1,1,-3,-2,-1,1,Material.GRASS_BLOCK);
                    part(f,0,0,0,0,0,0,Material.COBWEB);
                    part(f,1,1,0,1,-1,-1,Material.COBWEB);
                    add(w+.6,f,.4);
                    foeY=f+1;foeX=w+.5;foeZ=2.3;
                }
                case "webTop" -> {
                    part(f,0,0,0,0,0,0,Material.COBWEB);
                    add(w+.7,f+.1,.4);
                    foeY=f;foeX=w+.55;foeZ=-2.5;
                }
                case "bins" -> {
                    part(f,1,1,-4,-2,-2,0,Material.GRASS_BLOCK);
                    part(f,1,1,-1,-1,-2,0,Material.COMPOSTER);
                    part(f,0,0,0,0,-1,-1,Material.COMPOSTER);
                    part(f,0,0,0,0,3,3,Material.COMPOSTER);
                    add(w+.1,f,.3);
                    foeX=w+.85;foeY=f+1;foeZ=2.8;
                }
                case "queue" -> {
                    // Packmates further along the same wall top. The way to the enemy leads through the cell.
                    part(f,0,0,0,0,3,3,Material.COMPOSTER);
                    part(f,0,0,-1,-1,0,1,Material.AIR);
                    add(w+.3,f-1,.5);add(w+.5,f,-5.5);add(w+.5,f,-8.5);
                    foeX=w+.7;foeY=f+1;foeZ=2.9;
                }
                case "binsSide" -> {
                    part(f,1,1,-4,-2,2,3,Material.GRASS_BLOCK);
                    part(f,1,1,-1,-1,2,3,Material.COMPOSTER);
                    part(f,0,0,0,0,-1,-1,Material.COMPOSTER);
                    part(f,0,0,0,0,3,3,Material.COMPOSTER);
                    add(w+.1,f,.3);
                    foeX=w+1.14;foeY=f;foeZ=2.3;
                }
                case "binCorner","perchHopper","perchAnvil","perchBell","perchPot","perchRod","perchDrip" -> {
                    var rim=scene.equals("binCorner")?Material.COMPOSTER:barrier(scene);
                    fill(WALL,14,FLOOR,FLOOR+3,0,0,Material.GLASS);
                    fill(WALL,14,FLOOR-8,FLOOR+9,-14,-1,Material.AIR);
                    part(f,1,1,0,0,0,1,rim);
                    part(f,0,0,0,0,1,1,rim);
                    add(w+.4,f,.35);
                    foeX=w+.6;foeY=f+.8;foeZ=2.4;
                }
                case "dug" -> {
                    f=FLOOR+3;
                    part(f,0,0,0,0,-1,0,Material.AIR);
                    part(f,1,1,-3,-2,-3,-2,Material.STONE);
                    part(f,1,1,-1,-1,-3,-2,Material.GRASS_BLOCK);
                    part(f,1,1,0,0,-3,-2,Material.COBWEB);
                    part(f,1,1,-1,-1,-1,0,Material.COBWEB);
                    add(w+.3,f,.3);
                    foeX=w+2.9;foeY=f-1;foeZ=-1.2;
                }
                default -> throw new IllegalArgumentException(scene);
            }
        }
        still=new int[pack.size()];
        left=new int[pack.size()];
        Arrays.fill(left,-1);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(sword));
    }
    @Override void engage() throws Exception {
        super.engage();
        // Blocks set directly raise no event, and the mesh keeps a tile for ten seconds.
        var meshes=field(fang,"meshes");
        var forget=meshes.getClass().getDeclaredMethod("forget",World.class);
        forget.setAccessible(true);
        forget.invoke(meshes,world);
        for(Wolf w:pack) {
            Object c=pet(w);
            var post=c.getClass().getDeclaredMethod("setSitHome",Location.class);
            post.setAccessible(true);
            post.invoke(c,new Location(world,2.5,FLOOR,-6.5));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hurt(EntityDamageEvent e) {
        if(scene==null || t>=OPEN || e.getFinalDamage()<=0)return;
        if(pack.contains(e.getEntity())) {
            if(e.getCause()==EntityDamageEvent.DamageCause.FALL || e.getCause()==EntityDamageEvent.DamageCause.CONTACT)fallDamage+=(int)Math.ceil(e.getFinalDamage());
            if(e instanceof EntityDamageByEntityEvent h && h.getDamager()==enemy.bukkit) {
                worst=Math.max(worst,++chain);
                if(((Wolf)e.getEntity()).isInWater())wetHits++;
            }
        } else if(e.getEntity()==enemy.bukkit)chain=0;
    }
    private void kite() {
        Wolf near=null;double best=99;
        for(Wolf w:pack) {
            double d=Math.hypot(w.getX()-foeX,w.getZ()-foeZ);
            if(d<best){best=d;near=w;}
        }
        if(near==null)return;
        double dx=(near.getX()-foeX)/Math.max(best,.01),dz=(near.getZ()-foeZ)/Math.max(best,.01);
        boolean wet=foeZ>=0;
        double speed=wet?.11:.2;
        double step=0;
        if(scene.startsWith("swimWall"))step=Math.clamp(best-2.4,-speed,speed);
        else if(scene.startsWith("swim"))step=Math.clamp(best-2.4,0,speed);
        else if(best<2.75)step=-speed;
        else if(best>3.1 && !scene.startsWith("shoreHold"))step=Math.min(speed,best-3.1);
        double min=scene.startsWith("shoreLand")?-8:.4;
        if(scene.startsWith("shoreDance")) {
            // Hit from the bank, step back into the water, return.
            min=-3;
            if(t%60<30)step=Math.min(step,0);
        }
        foeX=Math.clamp(foeX+dx*step,-8,13);
        foeZ=Math.clamp(foeZ+dz*step,scene.startsWith("swim")?5:min,12.6);
        foeY=foeZ<0?FLOOR:foeZ<3?FLOOR-1:FLOOR-1.1;
    }
    private boolean hunter() { return scene.startsWith("tideHunt") || scene.startsWith("tideKite"); }
    private void hunt() {
        Wolf near=null;double best=99;
        for(Wolf w:pack) {
            double d=Math.hypot(w.getX()-foeX,w.getZ()-foeZ);
            if(d<best){best=d;near=w;}
        }
        // A kiting swimmer backs away as fast as he comes on.
        double step=Math.clamp(best-(scene.startsWith("tideKite")?2.5:2.2),scene.startsWith("tideKite")?-.1:0,.1)/Math.max(best,.01);
        foeX=Math.clamp(foeX+(near.getX()-foeX)*step,WALL+.5,14.5);
        foeZ=Math.clamp(foeZ+(near.getZ()-foeZ)*step,.5,14.5);
    }
    @Override void play() throws Exception {
        owner.place(13,FLOOR,-13,true);
        if(shore() && t<OPEN)kite();
        else if(roost() && t<OPEN) {foeX=-2+2*Math.sin(t*.03);foeZ=5*Math.sin(t*.045);}
        double x=foeX,y=foeY,z=foeZ;
        if(tide()) {
            y=FLOOR-1.2+.12*Math.sin(t*.2);
            // Recorded swimmers keep after the nearest wolf, at two to three blocks.
            if(hunter() && t<OPEN) {hunt();x=foeX;z=foeZ;}
            if(scene.startsWith("tideGo") && t<OPEN)foeZ=x==2.5?Math.min(12.5,foeZ+.04):foeZ;
        }
        if(t>=OPEN && !over() && !tide()) {x=2.5;y=FLOOR;z=-6.5;}
        enemy.place(x,y,z,true);
        Wolf near=pack.getFirst();
        for(Wolf w:pack)if(w.getLocation().distanceSquared(enemy.bukkit.getLocation())<near.getLocation().distanceSquared(enemy.bukkit.getLocation()))near=w;
        boolean away=tide() && (t>=OPEN || scene.startsWith("tideTurn") && t%90>=60);
        if(away) {
            var q=near.getLocation();
            enemy.look(new Location(world,2*x-q.getX(),FLOOR+.4,2*z-q.getZ()));
        } else enemy.look(t>=OPEN && over()?new Location(world,foeX,foeY+1.6,13):t>=OPEN?new Location(world,12,FLOOR+1.6,-6.5):near.getLocation().add(0,.42,0));
        if(t==2){engage();strikeAt=10;}
        if(t>=10 && t<OPEN && !away) {
            int was=strikeAt;
            measure();
            // The recorded swimmer struck every 15 to 17 ticks.
            if(was!=strikeAt && (shore() || tide()))strikeAt=t+16;
        }
        for(int i=0;i<pack.size();i++) {
            var w=pack.get(i);var a=w.getLocation();
            if(a.getY()<FLOOR-3.5)fallen.add(w.getUniqueId());
            if(t>=2 && t<OPEN) {
                if(a.distanceSquared(anchors.get(i))>.25){anchors.set(i,a);still[i]=0;}
                idle=Math.max(idle,++still[i]);
                double dx=a.getX()-starts.get(i).getX(),dz=a.getZ()-starts.get(i).getZ();
                if(left[i]<0 && (roost() || !shore() && !tide()) && w.isOnGround() && a.getY()<starts.get(i).getY()-.5 && a.getY()>FLOOR-.5)left[i]=t;
                if(left[i]<0 && over()) {
                    if(w.isOnGround() && a.getZ()>.3)left[i]=t;
                } else if(left[i]<0 && !roost() && w.isOnGround() && dx*dx+dz*dz>2.25)left[i]=t;
                if(w.isInWater() || scene.equals("queue") && i>0 && w.isOnGround() && a.getY()>FLOOR+2 && a.getY()<FLOOR+3.5 || scene.startsWith("holes") && w.isOnGround() && a.getY()<FLOOR-.5)wetTicks++;
                if(a.distanceSquared(enemy.bukkit.getLocation())<16)engaged++;
            }
            if(Boolean.getBoolean("trace") && t%2==0) {
                trace(w);
                if(i==0)log(String.format(Locale.ROOT,"trace foe %d %.2f %.2f %.2f hits %d bites %d",t,foeX,foeY,foeZ,direct,bites));
            }
        }
        if(t>=OPEN+140) {
            int last=0;
            for(int v:left)last=v<0?999:Math.max(last,v);
            for(int v:left)if(v<0)last=999;
            log("result "+String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+fallen.size(),""+ports,""+first,
                    ""+worst,""+idle,""+last,""+fallDamage,""+wetHits,""+wetTicks,""+engaged));
            cleanUp();
        }
    }
}
