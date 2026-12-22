package dev.trailfang;

/** One plan per owner. Project threats onto a horizontal ring, independent of player yaw. */
final class Coverage {
    static final int SIDES=12;
    private static final double STEP=2*Math.PI/SIDES;
    private final int available;
    private final int[] threats=new int[SIDES];
    private final int[] load=new int[SIDES];
    private int assigned;

    Coverage(int available) { this.available=available; }
    // Use the same overlapping arc for both pressure and assignments.
    void observe(int side) {
        for (int i=-2;i<=2;i++) threats[Math.floorMod(side+i,SIDES)]++;
    }
    static int capacity(int n,int count,boolean critical) {
        if (critical || n<=1) return n;
        if (count==0) return (n+1)/2;
        int desired=count==1?Math.min(2,(n+1)/2):count;
        return Math.min(n-1,desired);
    }
    boolean full(int side,boolean emergency) {
        return load[side]>=capacity(available,threats[side],emergency);
    }

    static int side(double x,double z) {
        // A mathematical half-step must round the same way on both sides of the angle seam.
        return Math.floorMod((int)Math.round(Math.atan2(z,x)/STEP+1e-12),SIDES);
    }
    static double x(int side) { return Math.cos(side*STEP); }
    static double z(int side) { return Math.sin(side*STEP); }
    boolean active() { return assigned>0; }
    boolean full(int side) { return full(side,false); }
    int penalty(int side) { return load[side]*24; }

    void send(int side) {
        assigned++;
        // Overlap the adjacent bearings so a group straddling a boundary is still one front.
        for (int i=-2;i<=2;i++) load[Math.floorMod(side+i,SIDES)]++;
    }
}
