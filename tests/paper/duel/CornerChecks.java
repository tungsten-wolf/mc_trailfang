package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** One guard, two perpendicular walls. Keep the attack ray live until
 * the wall opens. Spawned only by the isolated trial launcher. */
public final class CornerChecks extends DuelChecks {
    private int attempts, placed, before, pinned, worst, streak, hot, escaped, side, entered, water, outside;
    private boolean flipped() {return scene.equals("mirror") || scene.equals("reverse");}
    private int sign() {return flipped() ? -1 : 1;}
    private int tile(int v) {return flipped() ? -1-v : v;}
    private int strike() {return scene.equals("quick")?7:46;}
    private boolean pool() { return scene.equals("water") || scene.equals("trench"); }
    private Material block() {
        return switch (scene) {
            case "compost","crate" -> Material.COMPOSTER;
            case "pot","perch","reverse","shut" -> Material.DECORATED_POT;
            case "hot" -> Material.MAGMA_BLOCK;
            case "stone","roof","embers","gap","remove" -> Material.STONE;
            case "glass" -> Material.GLASS;
            case "slab" -> Material.OAK_SLAB;
            case "shriek" -> Material.SCULK_SHRIEKER;
            case "poppy" -> Material.POPPY;
            default -> Material.AIR;
        };
    }
    private void lay(int x1,int x2,int y1,int y2,int z1,int z2,Material material) {
        int lowX=tile(x1), highX=tile(x2), lowZ=tile(z1), highZ=tile(z2);
        fill(Math.min(lowX,highX),Math.max(lowX,highX),y1,y2,Math.min(lowZ,highZ),Math.max(lowZ,highZ),material);
    }
    @Override void prepare() {
        resetScene();
        attempts=placed=before=pinned=worst=streak=hot=escaped=side=entered=water=outside=0;
        int f=FLOOR;
        lay(-13,13,f-5,f+5,-13,13,Material.AIR);
        lay(-13,13,f-5,f-1,-13,13,Material.GRASS_BLOCK);
        lay(-1,-1,f-3,f+3,-1,13,Material.GLASS);
        lay(0,13,f-3,f+3,-1,-1,Material.GLASS);
        if(pool()) lay(0,scene.equals("water") ? 10 : 3,f-2,f-1,0,10,Material.WATER);
        if(scene.equals("cliff")) {
            lay(0,13,f-4,f-1,2,13,Material.AIR);
            lay(2,13,f-4,f-1,0,1,Material.AIR);
        }
        if(scene.equals("hot")) {
            lay(3,3,f,f,0,1,block());
            lay(2,2,f,f,2,3,block());
            lay(0,1,f,f,4,4,block());
        } else if(!block().isAir()) {
            var wall=block();
            lay(0,4,f,f,3,3,wall);
            lay(3,3,f,f,0,1,wall);
            lay(2,2,f,f,1,1,wall);
            lay(1,1,f,f,2,2,wall);
            lay(2,2,f,f,0,0,wall);
            if(scene.equals("roof")) lay(0,0,f+2,f+2,2,3,wall);
            if(scene.equals("gap")) lay(0,2,f-4,f-1,4,6,Material.AIR);
            if(scene.equals("embers")) lay(0,4,f-1,f-1,4,4,Material.MAGMA_BLOCK);
            if(wall==Material.DECORATED_POT || wall==Material.COMPOSTER) lay(1,2,f+1,f+1,0,0,wall);
        }
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(block().isAir() ? Material.DIAMOND_SWORD : block()));
        pack.add(world.spawn(new Location(world,.5*sign(),f-(pool()?.55:0),.5*sign()), Wolf.class, w -> {
            w.setAdult(); w.setTamed(true); w.setOwner(Bukkit.getOfflinePlayer(guardOwner)); w.setSitting(true);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400); w.setHealth(400);
        }));
        Bukkit.getMobGoals().removeGoal(pack.getFirst(), VanillaGoal.SIT_WHEN_ORDERED_TO);
    }
    private Block against(Block b) {
        for(var face:new BlockFace[]{BlockFace.DOWN,BlockFace.NORTH,BlockFace.WEST,BlockFace.EAST,BlockFace.SOUTH}) {
            var adjacent=b.getRelative(face);
            if(adjacent.isEmpty())continue;
            for(double offset:new double[]{.5,.2,.8}) {
                var target=b.getLocation().add(offset,.5,offset);
                if(face==BlockFace.DOWN) target.setY(FLOOR);
                else {
                    if(face.getModX()!=0)target.setX(b.getX()+.5+face.getModX()*.52);
                    if(face.getModZ()!=0)target.setZ(b.getZ()+.5+face.getModZ()*.52);
                }
                enemy.look(target);
                var ray=enemy.bukkit.rayTraceBlocks(4.5,FluidCollisionMode.NEVER);
                if(ray!=null && ray.getHitBlockFace()==face.getOppositeFace() && adjacent.equals(ray.getHitBlock()))return adjacent;
            }
        }
        return null;
    }
    private void place(int x,int z) {
        x=tile(x);z=tile(z);
        var b=world.getBlockAt(x,FLOOR,z);
        var p=enemy.bukkit;
        var support=against(b);
        if(support==null)return;
        attempts++;
        if(Boolean.getBoolean("trace"))log("try "+scene+" "+t+" "+x+" "+z);
        var old=b.getState();
        b.setType(block(),false);
        var box=pack.getFirst().getBoundingBox();
        for(var part:b.getCollisionShape().getBoundingBoxes()) {
            var a=part.clone().shift(x,FLOOR,z);
            if(a.overlaps(box) || a.overlaps(p.getBoundingBox())) {
                old.update(true,false); return;
            }
        }
        var evt=new BlockPlaceEvent(b,old,support,ItemStack.of(block()),p,true,EquipmentSlot.HAND);
        if(evt.callEvent() && evt.canBuild()) placed++;
        else old.update(true,false);
    }
    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void wound(EntityDamageEvent e) {
        if(scene==null || !pack.contains(e.getEntity()) || e.getFinalDamage()<=0) return;
        if(e.getCause()==EntityDamageEvent.DamageCause.HOT_FLOOR) hot++;
        if(e instanceof EntityDamageByEntityEvent hit && hit.getDamager()==enemy.bukkit)
            worst=Math.max(worst, ++streak);
    }
    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void counter(EntityDamageByEntityEvent e) {
        if(scene!=null && e.getEntity()==enemy.bukkit && pack.contains(e.getDamager()) && e.getFinalDamage()>0) streak=0;
    }
    @Override void play() throws Exception {
        var w=pack.getFirst();
        owner.place(-10,FLOOR,-6,true);
        boolean open=t>=OPEN;
        var foe=enemy.bukkit;
        double x=t<strike() ? 2.57 : 1.96, z=x, y=FLOOR;
        if(!block().isAir()) {
            if(t<46) {x=2.63;z=3.31;if(!scene.equals("poppy"))y+=scene.equals("slab")||scene.equals("shriek")?.5:1;}
            else {x=1.69;z=1.68;}
        }
        if(scene.equals("offset")) {x=1.28;z=2.59;}
        if(t>=46 && (scene.equals("perch") || scene.equals("crate"))) {x=1.53;z=2.39;y=FLOOR+1;}
        if(scene.equals("cliff")) {x=1.68;z=1.68;}
        if(pool()) {y-=2; x=2.14; z=2.1;}
        if(open) {x=pool()?11.55:5.5; z=5.5;y=FLOOR;}
        if(t==OPEN && scene.equals("cliff"))lay(0,13,FLOOR-1,FLOOR-1,0,13,Material.GRASS_BLOCK);
        enemy.place(sign()*x,y,sign()*z,true);
        enemy.look(open ? foe.getLocation().add(6*sign(),1.62,6*sign()) : w.getLocation().add(0,.42,0));
        if(t==2) {engage();strikeAt=strike();}
        if(!block().isAir()) {
            if(t==18) {if(scene.equals("hot"))place(0,1);else place(1,0);}
            if(scene.equals("remove") && t==23)lay(0,2,FLOOR-4,FLOOR-1,4,6,Material.AIR);
            if(t==(scene.equals("shut")?19:32)) {if(scene.equals("hot"))place(1,0);else place(0,1);}
            if(t==OPEN) {lay(0,4,FLOOR,FLOOR+2,0,4,Material.AIR);lay(0,4,FLOOR-1,FLOOR-1,4,6,Material.GRASS_BLOCK);}
        }
        if(t==strike()) foe.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        if(t>=strike() && !open) measure();
        var at=w.getLocation();
        if(at.getY()<FLOOR-2.5) fallen.add(w.getUniqueId());
        if(t<OPEN && t>=Math.min(18,strike())) {
            double d=Math.max(sign()*at.getX(),sign()*at.getZ());
            if(d>4.20 && at.getY()>=FLOOR-.02 && w.isOnGround())outside=1;
            if(t<=(scene.equals("shut")?19:32) && d>1.3) before=1;
            if(d>2.1) escaped=1;
            if(d<1.05 && t>=strike()) pinned++;
            if(d>1.4 && t<46) side=1;
            if(at.getY()>FLOOR+.78 && w.isOnGround()) entered++;
            if(w.isInWater()) water++;
        }
        if(Boolean.getBoolean("trace") && (t%2==0||t<46)) trace(w);
        if(t>=310) {
            log("result "+String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+fallen.size(),""+ports,""+first,
               ""+attempts,""+placed,""+before,""+pinned,""+worst,""+hot,""+escaped,""+side,""+entered,""+water,""+outside));
            cleanUp();
        }
    }
}
