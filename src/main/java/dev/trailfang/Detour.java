package dev.trailfang;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** A small search around a blind corner. Expand on the loaded ground only.
 * Nodes snap to walking lanes. Every proposed edge is swept again on use. */
final class Detour {
    private Detour() {}
    private record Node(Location at,Node prev,int depth,double cost,double rank) {}
    private static final int[][] DIR={{0,1},{1,0},{0,-1},{-1,0}};

    static List<Location> find(Companion c,Location from,Location end,Vector ray) {
        if(!Trail.budget(c))return null;
        var open=new PriorityQueue<Node>(Comparator.comparingDouble(Node::rank));
        double[] best=new double[11*11];
        Arrays.fill(best,Double.POSITIVE_INFINITY);
        best[60]=0;
        open.add(new Node(from,null,0,0,0));
        double gap=from.distance(end);
        Vitals v=Vitals.of(c);
        int probes=0,shift=Math.floorMod(c.wolf.getEntityId(),4);
        while(!open.isEmpty() && probes<56) {
            Node head=open.remove();
            Location pos=head.at;
            double gain=(pos.getX()-from.getX())*ray.getX()+(pos.getZ()-from.getZ())*ray.getZ();
            if(head.depth>=2 && gain>=Math.min(2.15,gap-.33) && pos.distance(end)<gap-.28) {
                // Require an open continuation, not a dead pocket facing the next post.
                Vector toward=end.toVector().subtract(pos.toVector()).setY(0);
                if(toward.lengthSquared()<.16 ||
                        Bypass.walk(c,pos,pos.clone().add(toward.multiply(Math.min(1,1.18/toward.length()))))!=null)
                    return steps(c,head);
            }
            if(head.depth>=9)continue;
            for(int i=0;i<4 && probes<56;i++) {
                int[] d=DIR[(i+shift)%4];
                int x=pos.getBlockX()+d[0],z=pos.getBlockZ()+d[1];
                int u=x-from.getBlockX(),w=z-from.getBlockZ();
                if(Math.abs(u*ray.getZ()-w*ray.getX())>3.4 || Math.abs(u)>5 || Math.abs(w)>5 || u*ray.getX()+w*ray.getZ()<-2.05)continue;
                int idx=(u+5)*11+w+5;
                if(best[idx]<=head.cost+.99)continue;
                probes++;
                Location wish=new Location(pos.getWorld(),x+.5,pos.getY(),z+.5);
                if(!Traversal.loaded(wish))continue;
                Location pad=Bypass.walk(c,pos,wish);
                if(pad==null)continue;
                double risk=Routes.terrain(v,pad,pad.getY()-pos.getY(),Routes.eta(v,head.depth+1));
                double cost=head.cost+1+risk+Trail.penalty(c,pad);
                if(cost>=best[idx])continue;
                best[idx]=cost;
                open.add(new Node(pad,head,head.depth+1,cost,cost+1.32*pad.distance(end)));
            }
        }
        return null;
    }

    // Join consecutive edges only after checking the actual diagonal. Never
    // smooth across an intervening hazard, a thin post, or a known bad spot.
    private static List<Location> steps(Companion c,Node last) {
        List<Location> raw=new ArrayList<>(),route=new ArrayList<>();
        for(Node n=last;n!=null;n=n.prev)raw.add(n.at);
        Collections.reverse(raw);
        for(int i=0;i<raw.size()-1;) {
            int j=i+1;
            while(j+1<raw.size() && j-i<3) {
                Location a=raw.get(i),b=raw.get(j),d=raw.get(j+1);
                if(Math.abs((b.getX()-a.getX())*(d.getZ()-b.getZ())-
                    (b.getZ()-a.getZ())*(d.getX()-b.getX()))>.01 || Bypass.walk(c,a,d)==null)break;
                j++;
            }
            route.add(raw.get(j));i=j;
        }
        return route;
    }
}
