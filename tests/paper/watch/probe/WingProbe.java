package probe;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
/** The same owner with and without elytra. Did the wolf come, and when? w is the width of the tunnel or bridge.
 * FOLLOW: the wolf is walled in 38 blocks away. LAVA and VOID: it has fallen in. HOP: the owner glides, lands, and keeps sprint-jumping.
 * In a tunnel one block wide a wolf that only follows has nowhere to stand without shoving its owner, with or without elytra. */
public final class WingProbe extends JavaPlugin {
  static final int Y=101, START=40, END=460;
  static final class S { String kind; int w; boolean wings; double z; Fake o; Wolf wolf; int joined=-1, died=-1; double last; double far; }
  final List<S> all=new ArrayList<>(); World world; int t;
  @Override public void onEnable(){ Bukkit.getScheduler().runTaskTimer(this,this::step,60,1); }
  void fill(int x1,int x2,int y1,int y2,int z1,int z2,Material m){ for(int x=x1;x<=x2;x++)for(int y=y1;y<=y2;y++)for(int z=z1;z<=z2;z++)world.getBlockAt(x,y,z).setType(m,false); }
  void step(){ try{ t++;
    if(t==1){ world=Bukkit.getWorlds().getFirst(); world.setDifficulty(Difficulty.NORMAL); 
      for(int rep=0;rep<3;rep++) for(String k:List.of("FOLLOW","LAVA","VOID","HOP")) for(int w:k.equals("HOP")?new int[]{9}:new int[]{1,2,9}) for(boolean e:new boolean[]{false,true}) build(k,w,e); }
    for(S s:all){ s.o.tick();
      if(s.kind.equals("HOP")) hop(s);
      if(t==START) start(s);
      if(t>START && s.died<0 && s.joined<0){
        if(!s.wolf.isValid()||s.wolf.isDead()) s.died=t-START;
        else { double d=s.wolf.getLocation().distance(s.o.bukkit.getLocation()); s.last=d; s.far=Math.max(s.far,d);
          if(!s.kind.equals("HOP") && d<6) s.joined=t-START; } }
      else if(s.kind.equals("HOP") && s.wolf.isValid()) s.last=s.wolf.getLocation().distance(s.o.bukkit.getLocation()); }
    if(t==END){ for(S s:all){ boolean narrow=s.kind.equals("FOLLOW")&&s.w==1, hop=s.kind.equals("HOP");
        boolean ok=s.died<0 && (narrow || (hop ? s.last<32 : s.joined>=0));
        System.out.println("PROBE "+(ok?"ok ":"FAIL ")+s.kind+" w"+s.w+(s.wings?" elytra":" plain")+" joined="+s.joined+" died="+s.died+" last="+Math.round(s.last)); }
      System.out.println("PROBE done"); Bukkit.shutdown(); }
  }catch(Throwable e){ e.printStackTrace(); System.out.println("PROBE FAIL "+e); Bukkit.shutdown(); } }
  void build(String k,int w,boolean e) throws Exception { S s=new S(); s.kind=k; s.w=w; s.wings=e; int z=all.size()*48; s.z=z+.5;
    for(int x=-1;x<=8;x++)for(int c=(z-8)>>4;c<=(z+16)>>4;c++) world.getChunkAt(x,c).addPluginChunkTicket(this);
    int a=z, b=z+w-1;
    if(k.equals("HOP")) fill(-6,125,Y-2,Y-1,z-6,z+6,Material.STONE);
    else if(k.equals("VOID")) fill(-6,40,Y-1,Y-1,a,b,Material.STONE);
    else { fill(-8,60,Y-4,Y+6,z-6,z+16,Material.STONE); fill(-4,12,Y,Y+1,a,b,Material.AIR); fill(40,44,Y,Y+1,z-1,z+3,Material.AIR); if(k.equals("LAVA")) fill(47,49,Y-2,Y,z,z+2,Material.LAVA); if(k.equals("LAVA")) fill(47,49,Y+1,Y+2,z,z+2,Material.AIR); }
    s.o=new Fake(new UUID(9,z+1),"W"+all.size(),world,4.5,Y,s.z); if(e) s.o.bukkit.getInventory().setChestplate(new ItemStack(Material.ELYTRA));
    double wx=k.equals("HOP")?2.5:k.equals("VOID")?6.5:42.5;
    s.wolf=world.spawn(new Location(world,wx,Y,s.z),Wolf.class,q->{q.setAdult();q.setTamed(true);q.setOwner(s.o.bukkit);q.setPersistent(true);});
    all.add(s); }
  void start(S s){ if(s.kind.equals("LAVA")) s.wolf.teleport(new Location(world,48.5,Y-1,s.z+1)); if(s.kind.equals("VOID")) s.wolf.teleport(new Location(world,30.5,-66,s.z)); }
  /** Glide in for 20 ticks, land, then sprint-jump: one grounded tick in every twelve. */
  void hop(S s){ double x=4.5; int n=t-START;
    if(n<0){ s.o.place(x,Y,s.z,true); return; }
    if(n<20){ s.o.place(x,Y+4-n*.2,s.z,false); if(s.wings) s.o.bukkit.setGliding(true); return; }
    if(n==20) s.o.bukkit.setGliding(false);
    int m=(n-20)%12; double y=0,v=.42; for(int i=0;i<m;i++){y+=v;v=(v-.08)*.98;} if(m==0||y<0)y=0;
    x+=Math.min(115,(n-20)*.28); s.o.place(x,Y+y,s.z,m==0); }
}
