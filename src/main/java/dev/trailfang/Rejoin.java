package dev.trailfang;

/** Only credit actual displacement on a route, or a closing gap. */
final class Rejoin {
    private double x,y,z,best;
    private boolean tracking;
    void reset(){tracking=false;}
    static boolean priority(double sq,boolean ordered){return sq>=100 && (!ordered || sq>=576);}
    boolean progress(double gap,double px,double py,double pz,boolean routed){
        double dx=px-x,dy=py-y,dz=pz-z;
        if(!tracking){
            tracking=true;
            best=gap;x=px;y=py;z=pz;
            return false;
        }
        if(gap>=24)return false;
        if(gap>best-1 && !(routed && dx*dx+dy*dy+dz*dz>=4))return false;
        best=Math.min(best,gap);x=px;y=py;z=pz;
        return true;
    }
}
