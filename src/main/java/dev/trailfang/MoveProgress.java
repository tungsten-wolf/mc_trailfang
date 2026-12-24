package dev.trailfang;

import org.bukkit.Location;

/** One body, one observation per tick. Changing a navigation target, turning,
 * bobbing and landing in the same spot do not amount to leaving a trap. */
final class MoveProgress {
    private Location anchor;
    private long since, last;
    private double floor = Double.NaN;

    void sample(Location at,long tick,boolean grounded) {
        boolean fresh=anchor==null || last>tick || tick-last>2 || anchor.getWorld()!=at.getWorld();
        if(fresh)floor=Double.NaN;
        // A jump may spend ten ticks almost directly above its takeoff.
        // Give the wolf time to walk off a newly reached top. Compare
        // actual supports, never the apex or a bob in the water.
        boolean landed=grounded && (Double.isNaN(floor) || Math.abs(at.getY()-floor)>=.125);
        if(landed)floor=at.getY();
        if(fresh || landed || moved(at.getX()-anchor.getX(),at.getZ()-anchor.getZ())) {
            anchor=at.clone();
            since=tick;
        }
        last=tick;
    }

    static boolean moved(double dx,double dz) {
        return dx*dx+dz*dz>=.36;
    }

    boolean stuck(long tick,int ticks) {
        return anchor!=null && tick>=last && tick-last<=1 && tick-since>=ticks;
    }

    void reset() { anchor=null; }
}
