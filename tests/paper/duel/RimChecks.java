package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

public final class RimChecks extends DuelChecks {
    private int edgeTicks, jumps, over, high, rescued;
    private final java.util.Set<java.util.UUID> jumping=new java.util.HashSet<>();
    private final java.util.Set<java.util.UUID> crossed=new java.util.HashSet<>();
    private String test;
    private int count;
    private boolean axis,mirror;
    private Location point(double x,double y,double z) {
        if(mirror)x=1-x;
        return axis ? new Location(world,z,y,x) : new Location(world,x,y,z);
    }
    private void patch(int ax,int bx,int ay,int by,int az,int bz,Material m) {
        if(axis)fill(az,bz,ay,by,ax,bx,m);
        else fill(ax,bx,ay,by,az,bz,m);
    }
    @Override void prepare() {
        resetScene();
        edgeTicks=jumps=over=high=rescued=0;
        jumping.clear();crossed.clear();
        test=scene.substring(4);
        count=test.endsWith("4")?4:1;
        test=test.replace("4","");
        axis=test.equals("axis");
        mirror=test.equals("mirror");
        fill(-18,18,FLOOR-9,FLOOR+4,-18,18,Material.AIR);
        fill(-18,18,FLOOR-10,FLOOR-10,-18,18,Material.STONE);
        boolean flat=test.startsWith("flat");
        patch(-18,18,FLOOR-8,FLOOR-5,1,11,Material.GRASS_BLOCK);
        patch(-18,18,FLOOR-8,FLOOR-1,0,0,Material.GLASS);
        if(flat)fill(-18,18,FLOOR-2,FLOOR-1,-9,11,Material.GRASS_BLOCK);
        if(test.startsWith("wide"))fill(-18,18,FLOOR-2,FLOOR-1,-2,2,Material.GLASS);
        if (!test.equals("empty")) {
            var rod=(org.bukkit.block.data.Directional)(test.equals("end")?Material.END_ROD:Material.LIGHTNING_ROD).createBlockData();
            rod.setFacing(test.equals("post")?BlockFace.UP:axis?BlockFace.WEST:BlockFace.NORTH);
            world.getBlockAt(0,FLOOR,0).setBlockData(rod,false);
        }
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        for(int i=0;i<count;i++){
            boolean near=test.equals("near")||test.equals("shift")||test.equals("hop")||test.equals("hide");
            var loc=point((near?1.10:2.25)+.85*i,FLOOR,.48);
            pack.add(world.spawn(loc,Wolf.class,w->{
                if(scene.startsWith("rush") || scene.startsWith("aiwk"))w.addScoreboardTag("trailfang.rush");
                if(scene.startsWith("aiwk")){
                    w.addScoreboardTag("trailfang.learned");
                    if(count>1)w.addScoreboardTag("trailfang.squad");
                }
                w.setAdult();w.setTamed(true);w.setOwner(Bukkit.getOfflinePlayer(guardOwner));w.setSitting(true);
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);w.setHealth(400);
            }));
            Bukkit.getMobGoals().removeGoal(pack.getLast(),VanillaGoal.SIT_WHEN_ORDERED_TO);
        }
    }
    @Override void play() throws Exception {
        owner.place(10,FLOOR-4,6,true);
        boolean open=t>=OPEN;
        double x=-1.03;
        if(test.equals("pace"))x+=.74*Math.sin(t*.12);
        double z=.48;
        if(test.equals("shift")||test.equals("hop")){
            x=-1.04+.47*Math.sin(.102*t);
            z=.46+.18*Math.cos(.043*t);
        }
        if(test.equals("hide"))x=-.91;
        if(open) {
            x=-2.25;
            if(t==OPEN) world.getBlockAt(0,FLOOR,0).setType(Material.AIR,false);
        }
        double y=!open && test.equals("hop")?FLOOR+Math.max(0,Math.sin(t*.247))*1.248:FLOOR;
        var at=point(x,y,z);
        enemy.place(at.getX(),y,at.getZ(),true);
        enemy.look(point(x+(open?-3:3),y-.14,z));
        if(t==2)engage();
        for(var w:pack){
            var id=w.getUniqueId();
            if(!w.isValid()) continue;
            if(w.getY()<FLOOR-8){fallen.add(id);w.remove();continue;}
            if(w.getY()>FLOOR+.25 && jumping.add(id))jumps++;
            if(w.getY()<=FLOOR+.02)jumping.remove(id);
            double along=axis?w.getZ():mirror?1-w.getX():w.getX();
            double across=axis?w.getX():w.getZ();
            if(!open && along<.01)crossed.add(id);
            if(!open && (across<.12 || across>.88))edgeTicks++;
            if(!open && w.getY()<FLOOR-2.5)over++;
            if(!open && w.getY()>FLOOR+.25)high++;
            if(open && along<-.5 && w.getY()>FLOOR-.4)rescued++;
            if(Boolean.getBoolean("trace") && t%2==0)trace(w);
        }
        if(t>=310){
            log("result "+String.join(",",scene,""+count,""+fallen.size(),""+ports,""+bites,""+first,
                ""+crossed.size(),""+jumps,""+high,""+edgeTicks,""+over,""+rescued));
            cleanUp();
        }
    }
}
