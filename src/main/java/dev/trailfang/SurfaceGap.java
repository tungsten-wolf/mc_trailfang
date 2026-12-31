package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Player;

/** Escape the free part of an occupied water cell. Never plan an ordinary
 * swim through a post because the air above it happens to be empty. */
record SurfaceGap(Location turn,Location end) {
    static boolean occupied(Location at) {
        return Traversal.loaded(at) && at.getBlock().getBlockData() instanceof Waterlogged w && w.isWaterlogged();
    }

    private static boolean water(Companion c,Player p,Location at) {
        if(!Traversal.loaded(at) || !Stride.inside(c,p,at) || !Bypass.within(c,at) ||
                !Perch.guardRoom(c,at) || c.hazardAt(at) || Landing.touchesSculk(at) ||
                !at.getWorld().getWorldBorder().isInside(at))return false;
        var cell=at.getBlock();
        var type=cell.getType();
        if(Waterline.wet(type)) {
            if(type==Material.WATER && (!(cell.getBlockData() instanceof Levelled l) || l.getLevel()!=0))return false;
        } else if(!occupied(at) || Landing.danger(type) || Landing.sculkTrigger(type) ||
                Mechanisms.loose(cell))return false;
        var head=cell.getRelative(0,1,0);
        var below=cell.getRelative(0,-1,0);
        return !head.isLiquid() && head.isPassable() && !ShoreApproach.waterBlock(head) &&
                Landing.safeStep(at) && (Waterline.wet(below.getType()) ||
                !below.isPassable() && !below.isLiquid() && !Landing.danger(below.getType()));
    }

    private static boolean open(Companion c,Player p,Location at,Location pad) {
        if(!Traversal.loaded(pad) || !Traversal.loaded(at) || pad.getBlockY()!=at.getBlockY()+1 ||
                !c.motion.safeCombatPath(at,pad) || !Footing.clear(at,pad) ||
                !LowStep.clearance(c,at,at,at.getY(),pad.getY()+c.wolf.getHeight(),true) ||
                !LowStep.clearance(c,at,pad,pad.getY()-.35,pad.getY()+c.wolf.getHeight(),true))return false;
        double dx=pad.getX()-at.getX(),dz=pad.getZ()-at.getZ();
        int n=(int)Math.ceil(Math.hypot(dx,dz)/.16);
        if(n<1 || n>16)return false;
        for(int i=0;i<=n;i++) {
            var a=at.clone().add(dx*i/n,0,dz*i/n);
            if(!water(c,p,a))return false;
        }
        return true;
    }

    static SurfaceGap find(Companion c,Pack.State s,Player p,Location at,Location b) {
        if(!c.wolf.isInWater() || c.wolf.isUnderWater() || !occupied(at) || !Hunt.inReach(c,p,at,0))return null;
        // A short stroke across the push, followed by a verified lane in
        // ordinary open water. Allow a bend if the facing wall is close.
        int dx=at.getX()<b.getX()?1:-1,dz=at.getZ()<b.getZ()?1:-1;
        boolean alongX=Math.abs(at.getX()-b.getX())<Math.abs(at.getZ()-b.getZ());
        for(int i=0;i<4;i++) {
            int x=(i<2)==alongX?(i%2==0?-dx:dx):0;
            int z=x==0?(i%2==0?-dz:dz):0;
            Location pad=at.clone().add(x*1.54,0,z*1.54);pad.setY(at.getBlockY()+1);
            if(!Traversal.loaded(pad) || Waterline.surface(pad)!=pad.getY() ||
                    Math.abs(x*(b.getZ()-at.getZ())-z*(b.getX()-at.getX()))<1.1 ||
                    !open(c,p,at,pad))continue;
            double r=BiteWindow.reach(p)+1;
            var goal=WallExit.lane(c,s,p,pad,b,x,z,r);
            if(goal==null)goal=WallExit.lane(c,s,p,pad,b,-z,x,r);
            if(goal==null)goal=WallExit.lane(c,s,p,pad,b,z,-x,r);
            if(goal!=null)return new SurfaceGap(pad,goal);
        }
        return null;
    }

    boolean drive(Companion c,Pack.State s,Player p,Location at) {
        if(!c.wolf.isInWater() || c.wolf.isUnderWater() || !open(c,p,at,turn) ||
                !SwimChase.clear(c,p,turn,end))return false;
        if(at.getY()<turn.getY()-.35)c.wolf.setJumping(true);
        return Precision.steer(c.wolf,turn,Math.min(c.app.cfg.fleeSpeed,c.app.cfg.chaseSpeed)*c.app.cfg.swimSpeed);
    }
}
