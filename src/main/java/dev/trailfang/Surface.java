package dev.trailfang;

import org.bukkit.util.Vector;
import java.util.*;

/** Emergency exit search used only when a submerged wolf is short of air. */
final class Surface {
    private Surface() {}
    enum Medium { WATER, AIR, CLOSED }
    record Cell(int x,int y,int z) {
        Cell step(int dx,int dy,int dz) { return new Cell(x+dx,y+dy,z+dz); }
        Cell up() { return step(0,1,0); }
    }
    @FunctionalInterface interface Grid { Medium at(Cell cell); }
    static final int LIMIT=640;
    private static final int[][] STEPS={{0,1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}};

    static List<Cell> route(Cell start,Grid map,Cell blocked) {
        ArrayDeque<Cell> queue=new ArrayDeque<>();
        Map<Cell,Cell> prev=new HashMap<>();
        queue.add(start);
        prev.put(start,start);
        Cell highest=start;
        while (!queue.isEmpty() && prev.size()<LIMIT) {
            Cell here=queue.removeFirst();
            for (int[] d:STEPS) {
                Cell next=here.step(d[0],d[1],d[2]);
                if (prev.containsKey(next) || next.equals(blocked) || next.y<start.y-2
                        || Math.abs(next.x-start.x)>10 || Math.abs(next.z-start.z)>10) continue;
                Medium type=map.at(next);
                if (type==Medium.AIR && d[1]!=1) continue;
                if (type==Medium.CLOSED) { prev.put(next,null); continue; }
                prev.put(next,here);
                if (type==Medium.AIR) return trace(start,next,prev);
                if (next.y>highest.y) highest=next;
                if (d[1]>0) queue.addFirst(next);
                else queue.addLast(next);
            }
        }
        // A large flooded chamber may have a roof beyond the local search budget.
        // Approach it first, then search horizontally from there.
        return trace(start,highest,prev);
    }
    private static List<Cell> trace(Cell start,Cell target,Map<Cell,Cell> prev) {
        List<Cell> path=new ArrayList<>();
        for (Cell p=target;!p.equals(start);p=prev.get(p)) path.add(p);
        Collections.reverse(path);
        return path;
    }
    static Vector steer(Vector current,Vector delta) {
        double flat=Math.hypot(delta.getX(),delta.getZ());
        double speed=Math.min(.24,flat*.66);
        double vertical=Math.clamp(delta.getY()*.7,-.16,.24);
        if (flat>.32 && delta.getY()>.4) vertical=Math.min(vertical,.1);
        double factor=flat>.00001 ? speed/flat : 0;
        Vector output=current.clone().multiply(.22);
        output.add(new Vector(delta.getX()*factor,vertical,delta.getZ()*factor).multiply(.78));
        if (delta.getY()>.45 && flat<.24) output.setY(Math.max(.20,output.getY()));
        return output;
    }
    static boolean reached(Vector delta) {
        return delta.getX()*delta.getX()+delta.getZ()*delta.getZ()<=.17*.17
                && Math.abs(delta.getY())<=.18;
    }
}
