package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** At a dead end the stairs can run across the direction of retreat.
 * Check just the next step. A paw hanging over an edge does not make
 * the block below the centre a real floor or a new landing target. */
final class StairExit {
    private StairExit(){}

    private static boolean full(Block floor){
        var type=floor.getType();
        if(type.isAir() || floor.isLiquid() || type==Material.TNT || Landing.danger(type) ||
                !Traversal.footing(floor))return false;
        var boxes=floor.getCollisionShape().getBoundingBoxes();
        if(boxes.size()!=1)return false;
        var box=boxes.iterator().next();
        return box.getMinX()==0 && box.getMinZ()==0 && box.getMaxX()==1 &&
                box.getMaxZ()==1 && box.getMaxY()==1 && box.getMinY()==0;
    }

    // Is the bridge mouth also the top of a flight of stairs? Spotting a
    // watched ascent grants no movement; choose() still sweeps every exit.
    static boolean below(Location bank, boolean alongX, int away){
        return depth(bank,alongX,away,2)==2;
    }

    static int depth(Location bank,boolean alongX,int away){
        return depth(bank,alongX,away,4);
    }

    private static int depth(Location bank,boolean alongX,int away,int limit){
        if(!Traversal.loaded(bank) || bank.getY()<bank.getWorld().getMinHeight()+3 ||
                !full(bank.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN)))return 0;
        var step=bank.clone();
        for(int i=0;i<limit;i++){
            step.add(alongX?away:0,-1,alongX?0:away);
            if(!Traversal.loaded(step) || step.getBlockY()<=step.getWorld().getMinHeight()
                    || !step.getBlock().getType().isAir() ||
                    !full(step.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN)))return i;
        }
        return limit;
    }

    // The centre can be over the edge while a paw still rests on the upper tread.
    static boolean onLip(Companion c,Location a) {
        if (!c.wolf.isOnGround() || a.getY()!=a.getBlockY()) return false;
        double half=c.wolf.getWidth()*.5-.00001;
        for(int x=Location.locToBlock(a.getX()-half);x<=Location.locToBlock(a.getX()+half);x++)
            for(int z=Location.locToBlock(a.getZ()-half);z<=Location.locToBlock(a.getZ()+half);z++)
                if(a.getWorld().isChunkLoaded(x>>4,z>>4) && full(a.getWorld().getBlockAt(x,a.getBlockY()-1,z)))return true;
        return false;
    }

    private static boolean under(Location a,double half,int x,int z){
        return Math.abs(a.getX()-x-.5)<.5+half && Math.abs(a.getZ()-z-.5)<.5+half;
    }

    // The normal walk rejects any web. For a wolf already in one, only
    // permit the original strands and require the final body to be clear.
    private static boolean web(Companion c,Location a,Location q,Block lip,double half){
        double dx=q.getX()-a.getX(),dz=q.getZ()-a.getZ();
        double u=a.getX(),v=a.getZ();
        int y=a.getBlockY();
        // A new strand or a solid corner may lie between two samples.
        for(int x=Location.locToBlock(Math.min(u,u+dx)-half);x<=Location.locToBlock(Math.max(u,u+dx)+half);x++)
            for(int z=Location.locToBlock(Math.min(v,v+dz)-half);z<=Location.locToBlock(Math.max(v,v+dz)+half);z++){
                if(!Traversal.crosses(u,v,dx,dz,x-half,z-half,x+1+half,z+1+half))continue;
                if(!a.getWorld().isChunkLoaded(x>>4,z>>4))return false;
                for(int j=y;j<=y+1;j++){
                    var cell=a.getWorld().getBlockAt(x,j,z);
                    if(cell.getType()==Material.COBWEB){
                        if(j!=y || !under(a,half,x,z) || under(q,half,x,z))return false;
                    }else if(cell.isLiquid() || Landing.danger(cell.getType()) || !cell.isPassable())return false;
                }
            }
        int n=(int)Math.ceil(Math.hypot(dx,dz)/.10);
        Location previous=a;
        boolean off=false;
        for(int i=0;i<=n;i++){
            var at=a.clone().add(dx*i/n,0,dz*i/n);
            if(!Traversal.loaded(at) || !at.getWorld().getWorldBorder().isInside(at))return false;
            boolean over=under(at,half,lip.getX(),lip.getZ());
            if(over && off || !over && !under(at,half,q.getBlockX(),q.getBlockZ()))return false;
            if(!over)off=true;
            for(int x=Location.locToBlock(at.getX()-half);x<=Location.locToBlock(at.getX()+half);x++)
                for(int z=Location.locToBlock(at.getZ()-half);z<=Location.locToBlock(at.getZ()+half);z++){
                    if(!a.getWorld().isChunkLoaded(x>>4,z>>4))return false;
                    var below=a.getWorld().getBlockAt(x,y-1,z);
                    if(below.isLiquid() || below.getType()==Material.TNT ||
                            Landing.danger(below.getType()) && !(below.getType()==Material.COBWEB &&
                                    under(a,half,x,z) && over))return false;
                }
            if(c.wolf.collidesAt(at))return false;
            if(off && q.getY()<a.getY()){
                at.setY(q.getY());
                if(Traversal.surface(c,at,.002,.002)==null || GuardDuty.webbed(at,half))return false;
            }
            if(i>0 && !c.motion.safePath(previous,at))return false;
            previous=at;
        }
        return off;
    }

    private static boolean landing(Companion c,Pack.State s,Player p,Location a,Location q){
        return landing(c,s,p,a,q,true);
    }

    private static boolean landing(Companion c,Pack.State s,Player p,Location a,Location q,boolean checkPack){
        if(!Traversal.loaded(q) || !full(q.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN)) ||
                !Stride.inside(c,p,q) || !Perch.guardRoom(c,q) || !Bypass.within(c,q) ||
                Landing.touchesSculk(q) || c.hazardAt(q) || GuardDuty.webbed(q,c.wolf.getWidth()*.5) ||
                s.survey.rejected(a,q) || s.survey.trap(a,q) ||
                s.enemy(p.getUniqueId()).tactics.trapCost(q,c.app.time)>0 ||
                !c.motion.safeCombatPath(a,q) || Traversal.surface(c,q,.002,.002)==null)return false;
        if(!checkPack)return true;
        for(var m:Pack.role(p,c.ownerId).positions){
            if(m.id().equals(c.wolf.getUniqueId()) || m.at().getWorld()!=q.getWorld())continue;
            if(Math.abs(m.at().getY()-q.getY())<.85 && Math.abs(m.at().getX()-q.getX())<.61 &&
                    Math.abs(m.at().getZ()-q.getZ())<.61)return false;
        }
        return true;
    }

    static Location side(Companion c,Pack.State s,Player p,Location a,Location mouth,boolean alongX,int direction,long now){
        var eye=Evasion.visible(c,p) ? p.getEyeLocation() : mouth.clone().add(0,1.6,0);
        double reach=BiteWindow.reach(p)+.14;
        for(int turn:new int[]{direction,-direction}){
            int dx=alongX?0:turn, dz=alongX?turn:0;
            var q=a.toBlockLocation().add(.5+dx*.74,0,.5+dz*.74);
            if(q.distanceSquared(a)<.16 || !landing(c,s,p,a,q) ||
                    !Footing.clear(a,q) || Traversal.walk(c,a,q,true)==null)continue;
            var brake=q.clone().add(dx*.56,0,dz*.56);
            if(landing(c,s,p,q,brake) && Traversal.walk(c,q,brake,true)!=null &&
                    Evasion.crowd(c,q,now)<.50 && BiteWindow.gap(c,eye,q)>reach &&
                    BiteWindow.gap(c,eye,brake)>reach)return q;
        }
        return null;
    }

    static Location choose(Companion c,Pack.State s,Player p,Location a,Location b,boolean web){
        return choose(c,s,p,a,b,web,false);
    }
    static Location choose(Companion c,Pack.State s,Player p,Location a,Location b,boolean web,boolean moveOver){
        var w=c.wolf;
        if(a.getWorld()!=b.getWorld() || !Traversal.loaded(a) || a.getY()!=a.getBlockY() ||
                !(web ? AfterRetreat.ready(c,s,p,a,c.app.time) : AfterRetreat.laneReady(c,s,p,a,c.app.time)) || !Stride.inside(c,p,b) ||
                !Perch.guardRoom(c,a) || !moveOver && !w.hasLineOfSight(p) || w.getWidth()>.72 ||
                w.getWidth()<.2 || w.getHeight()>1 || w.getVelocity().getY()>.12 ||
                !web && (c.hazardAt(a) || GuardDuty.webbed(a,w.getWidth()*.5) ||
                        PursuitPolicy.ranged(p,c) || PvpTactics.aimedHazardBlock(p)!=null))return null;
        var eye=moveOver?b.clone().add(0,1.6,0):p.getEyeLocation();
        double gap=BiteWindow.gap(c,eye,a),radius=BiteWindow.reach(p);
        if(!web && (gap>radius+1.42 && !Pack.role(p,c.ownerId).lane.atSteps(a,c.app.time)
                || s.survey.trap(a,a) || Landing.touchesSculk(a)))return null;
        Location best=null;
        boolean stagger=!web && Pack.role(p,c.ownerId).lane.atSteps(a,c.app.time);
        double half=w.getWidth()*.5-.00001,value=Double.NEGATIVE_INFINITY;
        for(int x=Location.locToBlock(a.getX()-half);x<=Location.locToBlock(a.getX()+half);x++)
            for(int z=Location.locToBlock(a.getZ()-half);z<=Location.locToBlock(a.getZ()+half);z++){
                if(!a.getWorld().isChunkLoaded(x>>4,z>>4))return null;
                var lip=a.getWorld().getBlockAt(x,a.getBlockY()-1,z);
                if(!full(lip))continue;
                // A packmate can occupy the straight landing. Check a
                // neighbouring tread only when the direct descent failed.
                for(int i=0;i<(stagger?12:4);i++){
                    if(i==4 && best!=null)break;
                    int way=i%4;
                    int dx=way==0?1:way==1?-1:0,dz=way==2?1:way==3?-1:0;
                    double offset=i<4?0:i<8?.9:-.9;
                    double tx=x+.5+dx*.93,tz=z+.5+dz*.93;
                    if(dx==0)tx=Math.clamp(a.getX(),x+.40,x+.60)+offset;
                    if(dz==0)tz=Math.clamp(a.getZ(),z+.40,z+.60)+offset;
                    if(!BiteWindow.outward(a.getX()-b.getX(),a.getZ()-b.getZ(),tx-a.getX(),
                            tz-a.getZ(),radius+.5))continue;
                    var q=new Location(a.getWorld(),tx,a.getY(),tz);
                    if(!Traversal.loaded(q) || q.distanceSquared(a)>2.5)continue;
                    if(offset!=0 && (tx-a.getX())*dx+(tz-a.getZ())*dz<.48)continue;
                    boolean drop=!full(q.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN));
                    if(drop)q.subtract(0,1,0);
                    if(!drop && !web || !landing(c,s,p,a,q))continue;
                    double gain=BiteWindow.gap(c,eye,q)-gap;
                    if(gain<(web?-.01:.10))continue;
                    var brake=q.clone().add(dx*.21,0,dz*.21);
                    if(!landing(c,s,p,q,brake))continue;
                    if(offset!=0){
                        var coast=q.clone().add(dx==0?.82*offset:0,0,dz==0?.82*offset:0);
                        if(!landing(c,s,p,q,coast) || Traversal.walk(c,q,coast,true)==null)continue;
                    }
                    if(web){
                        if(!web(c,a,q,lip,half))continue;
                    }else{
                        // A sprinting wolf can coast .84 past the command.
                        // Reserve another full pad or the next dry stair.
                        var beyond=q.clone().add(dx,0,dz);
                        if(!Traversal.loaded(beyond))continue;
                        if(!full(beyond.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN)))
                            beyond.subtract(0,1,0);
                        // Reserve the landing and its braking room. A mate on a different,
                        // lower tread cannot block that space. Still check the ground beyond.
                        if(!landing(c,s,p,q,beyond,beyond.getY()==q.getY()))continue;
                        Location end=Traversal.dismount(c,a,q.clone().add(0,1,0),lip.getBoundingBox());
                        if(end==null || end.distanceSquared(q)>.001)continue;
                    }
                    double score=gain-.23*a.distance(q)-.34*Evasion.crowd(c,q,c.app.time);
                    if(score>value){best=q;value=score;}
                }
            }
        return best;
    }
}
