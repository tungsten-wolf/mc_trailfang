package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;

/**
 * Paper 26.4.1 exposes integer block corners via CraftLocation.toBukkit(Node).
 * Path.getEntityPosAtNode steers to the centre of the mob's footprint instead.
 * Keep the native PathResult untouched for moveTo and handle exact paths as-is.
 */
final class PathNodes {
    private PathNodes() {}

    private static boolean corners(PathResult path) {
        return path.getClass().getName().equals(
                "com.destroystokyo.paper.entity.PaperPathfinder$PaperPathResult");
    }

    static Location centre(Location point, double width) {
        if(point==null || point.getX()!=point.getBlockX() || point.getZ()!=point.getBlockZ())return point;
        double offset=.5*(int)((float)width+1.0f);
        return point.clone().add(offset,0,offset);
    }

    static Location next(Companion c,PathResult path) {
        Location node=path.getNextPoint();
        return corners(path)?centre(node,c.wolf.getWidth()):node;
    }

    static Location end(Companion c, PathResult path) {
        if(path==null)return null;
        Location end=path.getFinalPoint();
        return corners(path)?centre(end,c.wolf.getWidth()):end;
    }

    static List<Location> steps(Companion c, PathResult path) {
        List<Location> pathPoints=path.getPoints();
        if(!corners(path))return pathPoints;
        double width=c.wolf.getWidth();
        var result=new ArrayList<Location>(pathPoints.size());
        for(Location node:pathPoints)result.add(centre(node,width));
        return result;
    }
}
