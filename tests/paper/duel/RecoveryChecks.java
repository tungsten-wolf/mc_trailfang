package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Gate;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Pressure without a recent block placement. The guard starts at the
 * collision, so even the first decision has to consider an exit. */
public final class RecoveryChecks extends DuelChecks {
    private int chain, worst, still, idle, cleared, arrived, burn, wither, crush, hops, perched, boxed, cornerHits;
    private Location anchor, start;
    private boolean grounded;
    private boolean chase() { return scene.equals("coast") || scene.equals("push") || scene.equals("driven"); }
    private boolean pool() { return chase() || scene.equals("tide") || scene.equals("shallows"); }
    private boolean slope() { return scene.equals("thorn") || scene.equals("terrace"); }
    private boolean rose() { return slope() || scene.equals("sting") || scene.equals("petals"); }
    private boolean current() { return scene.equals("flow") || scene.equals("wash") || scene.equals("brook") || scene.equals("stream"); }
    private boolean high() { return scene.equals("soul") || scene.equals("postage") || scene.equals("hinge") || scene.equals("rail") || scene.equals("lip"); }
    private boolean cut() {
        return switch (scene) {
            case "pit","pocket","reversepit","low","scorch","void","sealed" -> true;
            default -> false;
        };
    }
    private int sign() { return scene.equals("reversepit") ? -1 : 1; }
    private int tile(int v) { return sign()<0 ? -1-v : v; }
    private void lay(int x1,int x2,int y1,int y2,int z1,int z2,Material mat) {
        fill(Math.min(tile(x1),tile(x2)),Math.max(tile(x1),tile(x2)),FLOOR+y1,FLOOR+y2,
             Math.min(tile(z1),tile(z2)),Math.max(tile(z1),tile(z2)),mat);
    }
    private void walls(int top,Material mat) {
        lay(-3,-1,-3,top,-3,11,mat);
        lay(0,11,-3,top,-3,-1,mat);
    }
    private void hinge(int x,int z) {
        var panel=(TrapDoor)Material.WAXED_COPPER_TRAPDOOR.createBlockData();
        panel.setFacing(BlockFace.NORTH);
        panel.setOpen(true);
        world.getBlockAt(x,FLOOR,z).setBlockData(panel,false);
    }
    @Override void prepare() {
        resetScene();
        chain=worst=still=idle=cleared=burn=wither=crush=hops=perched=boxed=cornerHits=0;
        arrived=-1;grounded=false;
        lay(-13,13,-4,6,-13,13,Material.AIR);
        lay(-13,13,-5,-1,-13,13,Material.GRASS_BLOCK);
        double x=.301,z=.301,y=0;
        if(scene.equals("soul") || scene.equals("postage")) {
            lay(-4,-4,0,3,-6,6,Material.GLASS);
            lay(-3,4,0,0,2,2,Material.SOUL_SAND);
            lay(-1,0,0,0,1,1,Material.SOUL_SAND);
            lay(-1,-1,0,0,0,0,Material.SOUL_SAND);
            lay(0,0,0,0,-3,-1,Material.SOUL_SAND);
            if(scene.equals("postage"))lay(1,1,0,0,0,0,Material.SOUL_SAND);
            x=.33;z=.31;
        } else if(scene.equals("nook") || scene.equals("slot")) {
            lay(-2,-1,0,3,-2,10,Material.GLASS);
            lay(0,10,0,3,-2,-2,Material.GLASS);
            lay(0,8,0,0,-1,6,Material.GRASS_BLOCK);
            lay(0,3,0,0,0,0,Material.AIR);
            lay(1,4,0,0,1,1,Material.AIR);
            lay(0,3,0,0,2,2,Material.AIR);
            lay(1,3,0,0,3,3,Material.AIR);
            lay(1,1,0,0,4,4,Material.AIR);
            if(scene.equals("nook"))lay(2,2,0,0,-1,-1,Material.AIR);
            else lay(0,0,2,2,-1,0,Material.GLASS);
        } else if(cut()) {
            walls(0,Material.GRASS_BLOCK);
            if(scene.equals("pocket")) lay(0,1,0,0,1,3,Material.GRASS_BLOCK);
            if(scene.equals("low")) lay(-2,1,2,2,-2,1,Material.GLASS);
            if(scene.equals("sealed")) walls(2,Material.GLASS);
            if(scene.equals("scorch")) {
                lay(-3,-1,0,0,-3,3,Material.MAGMA_BLOCK);
                lay(0,3,0,0,-3,-1,Material.MAGMA_BLOCK);
            }
            if(scene.equals("void")) {
                lay(-5,-2,-4,0,-5,4,Material.AIR);
                lay(-1,4,-4,0,-5,-2,Material.AIR);
            }
        } else if(pool()) {
            walls(3,Material.GLASS);
            lay(0,chase()?12:scene.equals("tide")?6:3,-2,-1,0,chase()?12:10,Material.WATER);
            if(scene.equals("push")) {x=3.54;z=8.24;}
            if(scene.equals("coast")) {x=.34;z=8.24;}
            if(scene.equals("driven")) {z=3.54;x=8.24;}
            y=-.55;
        } else if(scene.equals("hinge") || scene.equals("rail") || scene.equals("unsafe")) {
            if(scene.equals("unsafe")) lay(-6,6,-4,-1,-6,6,Material.AIR);
            hinge(0,0);
            if(scene.equals("rail")) for(int k=-2;k<=2;k++)hinge(k,0);
            x=.5;z=.98;y=1;
        } else if(scene.equals("gate") || scene.equals("pane")) {
            lay(-2,9,0,3,-1,-1,Material.GLASS);
            if(scene.equals("gate")) {
                var gate=(Gate)Material.BAMBOO_FENCE_GATE.createBlockData();
                gate.setFacing(BlockFace.EAST);
                world.getBlockAt(0,FLOOR,0).setBlockData(gate,false);
                x=.926;
            } else {
                var pane=(MultipleFacing)Material.GLASS_PANE.createBlockData();
                pane.setFace(BlockFace.NORTH,true);
                pane.setFace(BlockFace.SOUTH,true);
                world.getBlockAt(0,FLOOR,0).setBlockData(pane,false);
                x=.863;
            }
        } else if(slope()) {
            x=.34;z=.33;
            var plant=scene.equals("thorn")?Material.SWEET_BERRY_BUSH:Material.WITHER_ROSE;
            lay(-2,-2,0,1,-6,6,Material.GLASS);
            lay(-1,-1,0,0,0,2,Material.GRASS_BLOCK);
            lay(-1,6,-2,-1,-6,6,Material.AIR);
            lay(-1,0,-2,-1,0,2,Material.GRASS_BLOCK);
            lay(1,1,-2,-2,0,2,Material.GRASS_BLOCK);
            lay(0,0,0,0,1,2,plant);
            lay(1,1,-1,-1,0,2,plant);
        } else if(rose()) {
            x=.76;z=.42;
            if(scene.equals("petals")) {
                lay(-1,-1,0,0,-1,1,Material.WITHER_ROSE);
                lay(0,0,0,0,-1,-1,Material.WITHER_ROSE);
                for(int j=1;j<=3;j++)lay(j,6,0,j-1,-5,-1,Material.GRASS_BLOCK);
            }
        } else if(!scene.equals("open")) {
            walls(3,Material.GLASS);
            if(scene.equals("lip")) { lay(0,0,0,0,0,0,Material.ANVIL);x=.42;y=1; }
            if(scene.equals("weight")) {
                lay(0,1,0,0,1,1,Material.ANVIL);
                lay(2,2,0,0,0,0,Material.ANVIL);
                lay(1,3,0,0,3,3,Material.ANVIL);
                x=.57;z=.53;
            }
            if(current()) {
                // Six cells from the bucket the current is 2/9 of a block deep.
                boolean turn=scene.equals("wash") || scene.equals("stream");
                for(int i=0;i<=11;i++)for(int k=0;k<=9;k++){
                    int level=Math.abs(i-4)+Math.abs(k-2);
                    if(level>7)continue;
                    var water=(org.bukkit.block.data.Levelled)Material.WATER.createBlockData();
                    water.setLevel(level);
                    world.getBlockAt(turn?k:i,FLOOR,turn?i:k).setBlockData(water,false);
                }
            }
            if(scene.equals("scaffold") || scene.equals("slit") || scene.equals("spur")) {
                lay(1,1,0,1,0,0,Material.DIRT);
                lay(1,3,0,0,1,1,Material.SCAFFOLDING);
                lay(1,1,1,1,1,1,Material.SCAFFOLDING);
                lay(3,3,0,0,0,0,Material.SCAFFOLDING);
            }
            if(scene.equals("shadow")) {
                lay(0,0,1,1,0,0,Material.GLASS);
                lay(0,0,0,0,2,2,Material.GLASS);
            }
        }
        start=new Location(world,x*sign(),FLOOR+y,z*sign());
        anchor=start;
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(rose()?Material.WITHER_ROSE:
            high()||scene.equals("unsafe")?Material.WAXED_COPPER_TRAPDOOR:Material.DIAMOND_SWORD));
        if(scene.equals("weight"))enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.ANVIL));
        pack.add(world.spawn(start,Wolf.class,w -> {
            w.setAdult();w.setTamed(true);w.setOwner(Bukkit.getOfflinePlayer(guardOwner));w.setSitting(true);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);w.setHealth(400);
        }));
        Bukkit.getMobGoals().removeGoal(pack.getFirst(), VanillaGoal.SIT_WHEN_ORDERED_TO);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hurt(EntityDamageEvent e) {
        if(scene==null || t>=OPEN || e.getFinalDamage()<=0)return;
        if(pack.contains(e.getEntity())) {
            switch(e.getCause()) {
                case HOT_FLOOR, FIRE, FIRE_TICK, LAVA -> burn++;
                case WITHER -> wither++;
                case FALLING_BLOCK -> crush++;
                default -> {}
            }
            if(e instanceof EntityDamageByEntityEvent h && h.getDamager()==enemy.bukkit)
                {
                worst=Math.max(worst,++chain);
                var at=e.getEntity().getLocation();
                if(pool() && at.getX()<1.5 && at.getZ()<1.5)cornerHits++;
            }
        } else if(e.getEntity()==enemy.bukkit && e instanceof EntityDamageByEntityEvent h && pack.contains(h.getDamager())) chain=0;
    }
    @Override void play() throws Exception {
        int strike=high() || rose() || scene.equals("unsafe") || scene.equals("weight")?86:8;
        var w=pack.getFirst();
        owner.place(-10,FLOOR,-8,true);
        double x=2.22,z=2.26,y=FLOOR;
        if(scene.equals("postage")) {x=.36;z=-3.53;}
        if(scene.equals("soul")) {
            if(t<34) {x=-1.76;z=-2.47;}
            else {x=3.30;z=.30;}
        }
        if(scene.equals("scaffold") || scene.equals("spur")) {x=.99;z=2.84;}
        if(scene.equals("brook") || scene.equals("stream")) {
            // Closing the gap in a stream, then a stationary sword.
            double u=Math.max(0,1-t/65.);
            x=1.98+1.75*u;z=1.20-.65*u;
            if(scene.equals("stream")) {double tmp=x;x=z;z=tmp;}
        }
        if(scene.equals("slit")) {x=.70;z=2.84;}
        if(scene.equals("flow")) {x=1.98;z=1.20;}
        if(scene.equals("wash")) {x=1.20;z=1.98;}
        if(scene.equals("weight") && t<OPEN) {x=2.34;z=3.57;y+=1;}
        if(scene.equals("pocket")) {x=2.8;z=1.09;}
        if(scene.equals("nook") || scene.equals("slot")) {x=1.96;z=2.09;}
        if(pool()) {x=2.32;z=2.11;y-=2;}
        if(chase()) {
            double u=Math.max(0,1-t/105.);
            x=2.32+2.64*u;z=2.11+8.70*u;
            if(scene.equals("driven")){double tmp=x;x=z;z=tmp;}
            if(scene.equals("coast"))x=.55+.26*u;
        }
        if(scene.equals("pane") || scene.equals("gate")) {x=2.81;z=1.54;}
        if(scene.equals("shadow")) {x=2.46;z=1.47;}
        if(scene.equals("hinge") || scene.equals("rail") || scene.equals("unsafe")) {
            x=2.74;z=2.44;
            if(scene.equals("unsafe")) {x=7.6;z=2.5;}
        }
        if(rose()) {x=3.95;z=1.53;}
        if(slope()) {x=4.3;y-=2;z=1.2;}
        if(t==OPEN && !pool()) {
            lay(-8,8,0,5,-8,8,Material.AIR);
            if(!pool() && !slope())lay(-8,8,-4,-1,-8,8,Material.GRASS_BLOCK);
        }
        if(t>=OPEN) {
            x=chase()?13.55:pool()?7.55:4.5;z=4.5;y=slope()?FLOOR-2:FLOOR;
            if(!scene.equals("driven") && chase()){z=x;x=4.5;}
        }
        enemy.place(x*sign(),y,z*sign(),true);
        var foe=enemy.bukkit;
        enemy.look(t>=OPEN?foe.getLocation().add(6*sign(),1.62,6*sign()):w.getLocation().add(0,.42,0));
        if(t==2){engage();strikeAt=strike;}
        if(t==2 && rose())lay(0,0,0,0,0,0,scene.equals("thorn")?Material.SWEET_BERRY_BUSH:Material.WITHER_ROSE);
        if(t==20 && scene.equals("weight")) {
            var anvil=world.spawnFallingBlock(new Location(world,.5,FLOOR+3,.5),Material.ANVIL.createBlockData());
            anvil.setHurtEntities(true);anvil.setDamagePerBlock(2);anvil.setMaxDamage(40);anvil.setDropItem(false);
        }
        if(t==65 && scene.equals("soul") && !w.getBoundingBox().overlaps(
                new org.bukkit.util.BoundingBox(1,FLOOR,0,2,FLOOR+.875,1)))
            lay(1,1,0,0,0,0,Material.SOUL_SAND);
        if(t==95 && scene.equals("soul") && !w.getBoundingBox().overlaps(
                new org.bukkit.util.BoundingBox(0,FLOOR+1,0,1,FLOOR+2,1)))
            lay(0,0,1,1,0,0,Material.SOUL_SAND);
        if(t==strike)foe.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        if(t>=strike && t<OPEN) {
            int prev=strikeAt;
            measure();
            if(prev!=strikeAt)strikeAt=t+(scene.equals("brook") || scene.equals("stream") || scene.equals("spur")?13:11);
        }
        var a=w.getLocation();
        if(a.getY()<FLOOR-2.5)fallen.add(w.getUniqueId());
        if(t>=2 && t<OPEN) {
            double dx=a.getX()-anchor.getX(),dz=a.getZ()-anchor.getZ();
            if(dx*dx+dz*dz>.04) {anchor=a;still=0;}
            idle=Math.max(idle,++still);
            if(grounded && !w.isOnGround() && w.getVelocity().getY()>.15)hops++;
            grounded=w.isOnGround();
            if(grounded && a.getY()>FLOOR+.8)perched++;
            if(pool() && a.getX()<1.5 && a.getZ()<1.5)boxed++;
            dx=a.getX()-start.getX();dz=a.getZ()-start.getZ();
            if(dx*dx+dz*dz>2.25 && (grounded || pool() && w.isInWater())) {
                cleared=1;
                if(arrived<0)arrived=t;
            }
        }
        if(Boolean.getBoolean("trace") && (t%2==0 || t<46))trace(w);
        if(t>=(pool()?620:310)) {
            log("result "+String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+fallen.size(),""+ports,""+first,
                ""+worst,""+idle,""+cleared,""+arrived,""+burn,""+wither,""+crush,""+hops,""+perched,""+boxed,""+cornerHits));
            cleanUp();
        }
    }
}
