package lab;

import java.io.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;

/** A read-only terrain journal for the current practice session. No container contents. */
final class GuardLabTerrain implements Listener {
    private final World arena;
    private World world;
    private int cx,cz,reach;
    // The flat arena, whose untouched blocks the viewer knows by itself.
    private boolean generated;
    private final Set<Block> changed = new LinkedHashSet<>();
    private final Map<Block,String> shapes=new HashMap<>();
    private final Map<Block,Integer> watch=new LinkedHashMap<>();
    private final Map<Block,Material> known = new HashMap<>();
    private final Map<LivingEntity,Block> positions = new HashMap<>();
    private Player duelist;
    private PrintWriter writer;
    private int tick;

    // Only currently live primed TNT in this arena. Keep local numeric
    // entity ids to distinguish overlapping fuses, never player identities.
    // Record sighted cube bodies, including those present before the
    // current session. Proximity is not proof of a damage source.
    private final Map<SulfurCube,String> cubes=new LinkedHashMap<>();
    private void bodies(){
        cubes.keySet().removeIf(c->!c.isValid() || c.getWorld()!=world);
        for(var entry:cubes.entrySet()){
            var c=entry.getKey();
            Location at=c.getLocation();
            if(!inside(at.getBlock()))continue;
            var item=c.getEquipped();
            writer.println(tick+",cube,"+near(at.getX())+","+near(at.getY())+","+near(at.getZ())+","+
                    c.getEntityId()+"|"+entry.getValue()+"|"+(item==null?"AIR":item.getType().name())+
                    "|"+c.getFuseTicks()+"|"+near(c.getWidth())+"|"+near(c.getHeight()));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void bodies(CreatureSpawnEvent e){
        if(duelist!=null && e.getEntity() instanceof SulfurCube c && c.getWorld()==world &&
                cubes.size()<64 && inside(c.getLocation().getBlock()))cubes.put(c,e.getSpawnReason().name());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void container(org.bukkit.event.inventory.InventoryOpenEvent e){
        if(duelist==null || e.getPlayer()!=duelist)return;
        var holder=e.getInventory().getHolder(false);
        if(!(holder instanceof org.bukkit.block.Container || holder instanceof org.bukkit.block.DoubleChest))return;
        var a=e.getInventory().getLocation();
        if(a!=null && a.getWorld()==world)action(a.getBlock(),"열기 "+a.getBlock().getType());
    }
    private final Set<TNTPrimed> fuses=new LinkedHashSet<>();
    private final Map<Block,Integer> levels=new HashMap<>();

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void primed(EntitySpawnEvent e){
        if(duelist!=null && e.getEntity() instanceof TNTPrimed t && t.getWorld()==world &&
                fuses.size()<256 && inside(t.getLocation().getBlock()))fuses.add(t);
    }
    private static double near(double x){return Math.round(x*1000)/1000.0;}
    private void fuses(){
        fuses.removeIf(e->!e.isValid() || e.getWorld()!=world);
        for(var e:fuses){
            var a=e.getLocation();
            if(Math.abs(a.getX()-cx)>reach || Math.abs(a.getZ()-cz)>reach)continue;
            writer.println(tick+",primed,"+near(a.getX())+","+near(a.getY())+","+near(a.getZ())+
                    ","+e.getEntityId()+"|"+e.getFuseTicks());
        }
    }


    GuardLabTerrain(World world) { this.arena=this.world=world; }

    void start(Player p,File file,World active,GuardLabNature nature) throws IOException {
        close();
        world=active;
        boolean cut=active==arena && nature!=null;
        generated=active==arena && nature==null;
        cx=cut?GuardLabNature.X:generated?0:28;cz=cut?GuardLabNature.Z:generated?0:10;reach=cut?45:generated?40:96;
        tick=0;
        writer=new PrintWriter(file,"UTF-8");
        duelist=p;
        for(var e:world.getNearbyEntities(new org.bukkit.util.BoundingBox(cx-reach,-64,cz-reach,cx+reach+1,161,cz+reach+1),
                e->e instanceof SulfurCube)){
            if(cubes.size()>=64)break;
            cubes.put((SulfurCube)e,"EXISTING");
        }
        if(cut){
            // Tell the viewer not to draw the flat floor. Below the surface
            // only changes matter, and those are recorded as they happen.
            writer.println("0,site,"+cx+","+GuardLabNature.BASE+","+cz+",NATURE@"+GuardLabNature.RIM);
            for(int x=-GuardLabNature.RIM;x<=GuardLabNature.RIM;x++)for(int z=-GuardLabNature.RIM;z<=GuardLabNature.RIM;z++){
                boolean rim=Math.max(Math.abs(x),Math.abs(z))==GuardLabNature.RIM;
                int top=Math.min(132,world.getHighestBlockYAt(cx+x,cz+z));
                for(int y=rim?GuardLabNature.GLASS-3:nature.ground(x,z)-3;y<=top;y++){
                    var b=world.getBlockAt(cx+x,y,cz+z);
                    if(!b.getType().isAir())record(b);
                }
            }
            return;
        }
        if(world!=arena){
            // The roof, walls and walkable surface are actual loaded blocks.
            // Never project an arena floor into the survival dimension.
            for(int x=cx-28;x<=cx+28;x++)for(int z=cz-28;z<=cz+28;z++){
                if(!world.isChunkLoaded(x>>4,z>>4))continue;
                int top=Math.min(88,world.getHighestBlockYAt(x,z));
                for(int y=61;y<=top;y++){
                    var b=world.getBlockAt(x,y,z);
                    if(!b.getType().isAir())record(b);
                }
            }
            return;
        }
        // The replay knows GuardLab's generated floor. Read previously built platforms
        // and overhangs without loading new chunks or changing the real terrain.
        for(int x=-36;x<=36;x++)for(int z=-36;z<=36;z++){
            if(!world.isChunkLoaded(x>>4,z>>4))continue;
            int lo=Math.max(Math.abs(x),Math.abs(z))<=22?85:76;
            int top=Math.min(132,world.getHighestBlockYAt(x,z));
            for(int y=lo;y<=top;y++){
                Block b=world.getBlockAt(x,y,z);
                if(!b.getType().isAir())record(b);
            }
        }
    }
    private boolean inside(Block b) {
        return b.getWorld()==world && Math.abs(b.getX()-cx)<=reach && Math.abs(b.getZ()-cz)<=reach &&
                b.getY()>=-64 && b.getY()<=160;
    }
    private void row(String op,Block b,String name) {
        writer.println(tick+","+op+","+b.getX()+","+b.getY()+","+b.getZ()+","+name);
    }
    // Voxel shapes are relative to the block. Quantize at 1/10000 block
    // to retain offset dripstone and thin, connected collision planes.
    private String shape(Block b,Material m){
        if(m==Material.AIR || m==Material.WATER || m==Material.LAVA ||
                m==Material.STONE || m==Material.GRASS_BLOCK || m==Material.GRAVEL || m==Material.GLASS || m==Material.BEDROCK)return null;
        var boxes=b.getCollisionShape().getBoundingBoxes();
        StringJoiner all=new StringJoiner("~");
        for(var box:boxes){
            if(boxes.size()==1 && box.getMinX()==0 && box.getMinY()==0 && box.getMinZ()==0 &&
                    box.getMaxX()==1 && box.getMaxY()==1 && box.getMaxZ()==1)return null;
            StringJoiner row=new StringJoiner("|");
            for(double v:new double[]{box.getMinX(),box.getMinZ(),box.getMinY(),box.getMaxX(),box.getMaxZ(),box.getMaxY()})
                row.add(Long.toString(Math.round(10000*v)));
            all.add(row.toString());
        }
        return all.toString();
    }
    private void record(Block b) {
        if(!world.isChunkLoaded(b.getX()>>4,b.getZ()>>4))return;
        Material m=b.getType();
        if(m.isAir())m=Material.AIR;
        Material previous=known.put(b,m);
        String boxes=shape(b,m);
        String old=boxes==null?shapes.remove(b):shapes.put(b,boxes);
        if(m==Material.WATER || m==Material.LAVA){
            int level=((org.bukkit.block.data.Levelled)b.getBlockData()).getLevel();
            Integer before=levels.put(b,level);
            if(previous!=m || !Objects.equals(before,level)){
                if(previous!=null || m!=original(b) || level!=0)row("fluid",b,m.name()+"@"+level);
            }
            return;
        }
        levels.remove(b);
        if(previous==m && Objects.equals(old,boxes))return;
        if(boxes!=null)row("shape",b,m.name()+"@"+boxes);
        else if(previous!=null || m!=original(b))row("block",b,m.name());
    }
    // Doors, fences, redstone and connected blocks can change without any
    // block type change. Sample after the server has resolved the event.
    private void around(Block b){
        if(duelist==null || b==null || !inside(b))return;
        mark(b);
        for(var face:List.of(org.bukkit.block.BlockFace.NORTH,org.bukkit.block.BlockFace.SOUTH,
                org.bukkit.block.BlockFace.EAST,org.bukkit.block.BlockFace.WEST,
                org.bukkit.block.BlockFace.UP,org.bukkit.block.BlockFace.DOWN)){
            int x=b.getX()+face.getModX(),z=b.getZ()+face.getModZ();
            if(world.isChunkLoaded(x>>4,z>>4))mark(b.getRelative(face));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void use(PlayerInteractEvent e){
        if(e.getPlayer()==duelist && e.getAction()==Action.RIGHT_CLICK_BLOCK)around(e.getClickedBlock());
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void power(BlockRedstoneEvent e){if(duelist!=null)around(e.getBlock());}
    // Mirror the generated arena, so a first observation of unmodified stone,
    // air or water doesn't get highlighted as a newly placed block.
    private Material original(Block b) {
        if(!generated)return Material.AIR;
        int x=b.getX(),y=b.getY(),z=b.getZ(),edge=Math.max(Math.abs(x),Math.abs(z));
        if(edge>22 || y<76 || y>84)return Material.AIR;
        return GuardLab.initialBlock(x,y,z);
    }
    void observe(LivingEntity e){
        if(duelist==null || e.getWorld()!=world)return;
        Block b=e.getLocation().getBlock();
        if(!inside(b) || b.equals(positions.put(e,b)) && tick%10!=0)return;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            int x=b.getX()+dx,z=b.getZ()+dz;
            if(!world.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=-2;dy<=1;dy++){
                int y=b.getY()+dy;
                if(y>=world.getMinHeight() && y<world.getMaxHeight())mark(world.getBlockAt(x,y,z));
            }
        }
    }
    // Read back a recent hinge even if there was no interaction event.
    // Keep the selected landing in view long enough to record its removal.
    private void follow(Block b,int duration){
        if(!inside(b))return;
        if(watch.size()>=64 && !watch.containsKey(b))watch.remove(watch.keySet().iterator().next());
        watch.merge(b,tick+duration,Math::max);
    }
    void destination(Location goal){
        if(duelist==null || goal.getWorld()!=world ||
                !world.isChunkLoaded(goal.getBlockX()>>4,goal.getBlockZ()>>4))return;
        for(int y=goal.getBlockY()-2;y<=goal.getBlockY()+1;y++){
            if(y>=world.getMinHeight() && y<world.getMaxHeight())
                follow(world.getBlockAt(goal.getBlockX(),y,goal.getBlockZ()),3);
        }
    }
    void sample() throws IOException {
        if(writer==null)return;
        watch.values().removeIf(expiry->expiry<tick);
        changed.addAll(watch.keySet());
        for(Block b:changed)record(b);
        changed.clear();
        fuses();bodies();
        if(++tick%10==0 && writer.checkError())throw new IOException("terrain journal write failed");
    }
    void close(){
        if(writer!=null)writer.close();
        writer=null;duelist=null;changed.clear();cubes.clear();fuses.clear();levels.clear();known.clear();shapes.clear();positions.clear();watch.clear();
    }
    private void mark(Block b){if(duelist!=null && inside(b))changed.add(b);}
    void action(Block b,String name){
        if(duelist==null || !inside(b))return;
        row("action",b,name);
        around(b);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void place(BlockPlaceEvent e){
        if(duelist==null || e.getPlayer()!=duelist || !e.canBuild())return;
        if(e.getBlockPlaced().getBlockData() instanceof org.bukkit.block.data.Openable)follow(e.getBlockPlaced(),26);
        action(e.getBlockPlaced(),"설치 "+e.getBlockPlaced().getType());
        if(e instanceof BlockMultiPlaceEvent multi)multi.getReplacedBlockStates().forEach(s->{
            var b=s.getBlock();
            mark(b);
            if(b.getBlockData() instanceof org.bukkit.block.data.Openable)follow(b,26);
        });
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(BlockDamageEvent e){
        if(duelist!=null && e.getPlayer()==duelist)action(e.getBlock(),"채굴 시작 "+e.getBlock().getType());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void abort(BlockDamageAbortEvent e){
        if(duelist!=null && e.getPlayer()==duelist)action(e.getBlock(),"채굴 중단");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void broken(BlockBreakEvent e){
        if(duelist!=null && e.getPlayer()==duelist)action(e.getBlock(),"파괴 "+e.getBlock().getType());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void empty(PlayerBucketEmptyEvent e){
        if(duelist!=null && e.getPlayer()==duelist)action(e.getBlock(),"붓기 "+e.getBucket());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void fill(PlayerBucketFillEvent e){
        if(duelist!=null && e.getPlayer()==duelist)action(e.getBlock(),"퍼내기 "+e.getBlock().getType());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void fishing(PlayerFishEvent e){
        if(duelist==null || e.getPlayer()!=duelist)return;
        String what=e.getCaught() instanceof Wolf w?" "+w.getCollarColor():"";
        action(e.getHook().getLocation().getBlock(),"낚시 "+e.getState()+what);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void flow(BlockFromToEvent e){if(duelist!=null){mark(e.getBlock());mark(e.getToBlock());}}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void fluid(FluidLevelChangeEvent e){mark(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void form(BlockFormEvent e){mark(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void burned(BlockBurnEvent e){mark(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void fire(BlockIgniteEvent e){mark(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void fade(BlockFadeEvent e){mark(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void falling(EntityChangeBlockEvent e){mark(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void blast(EntityExplodeEvent e){
        if(duelist==null || e.getLocation().getWorld()!=world)return;
        action(e.getLocation().getBlock(),"폭발 "+e.getEntityType());
        e.blockList().forEach(this::mark);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void blast(BlockExplodeEvent e){
        if(duelist==null || e.getBlock().getWorld()!=world)return;
        action(e.getBlock(),"블록 폭발");
        e.blockList().forEach(this::mark);
    }
}
