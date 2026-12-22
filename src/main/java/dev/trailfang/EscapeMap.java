package dev.trailfang;

import java.util.*;

/**
 * Walking space in one local band of dry ground. Coordinate lines are cut
 * at actual swept collision faces. Each open rectangle has a known step
 * height. A narrow strip can remain connected even between two grid nodes.
 * No server objects, movement or combat calls here.
 */
final class EscapeMap {
    static final double EPS=.00001;
    static final long POST=1L<<60;
    private record Rect(double x0,double z0,double x1,double z1,double top,long gate){}
    private final List<Rect> boxes=new ArrayList<>();
    final double left,north,right,south;
    private double[] xs,zs;
    private int width,size;
    private double[] rise;
    private long[] solid,shut;
    private boolean[] open,risk,seed,connected;
    private int[] queue;
    private int[] around;
    private long leaves;
    boolean hasRisk;

    EscapeMap(double left,double north,double right,double south){
        this.left=left;this.north=north;this.right=right;this.south=south;
    }

    // Already expanded by half the animal's width. Positive gate bits
    // mark the present leaf, negative ones its alternative collision.
    void add(double x0,double z0,double x1,double z1,double top,long gate){
        if(x1<=left || x0>=right || z1<=north || z0>=south || x1<=x0 || z1<=z0)return;
        boxes.add(new Rect(Math.max(left,x0),Math.max(north,z0),Math.min(right,x1),Math.min(south,z1),top,gate));
        if(gate<0)leaves|=-gate;
    }
    private double[] axis(boolean east,double lo,double hi){
        double[] cuts=new double[2*boxes.size()+2];
        int i=0;
        cuts[i++]=lo;cuts[i++]=hi;
        for(Rect r:boxes){
            cuts[i++]=east?r.x0:r.z0;cuts[i++]=east?r.x1:r.z1;
        }
        Arrays.sort(cuts);
        double[] values=new double[cuts.length+(int)Math.ceil((hi-lo)/.32)+1];
        values[0]=lo;
        int n=1;
        for(double next:cuts){
            double a=values[n-1];
            if(next-a<EPS*3)continue;
            int steps=(int)Math.ceil((next-a)/.32);
            for(int j=1;j<steps;j++)values[n++]=a+(next-a)*j/steps;
            values[n++]=next;
        }
        return Arrays.copyOf(values,n);
    }

    private static int find(double[] axis,double v){
        int i=Arrays.binarySearch(axis,v);
        return i<0?-2-i:i;
    }
    int locate(double x,double z){
        if(x<left || x>=right || z<north || z>=south)return -1;
        return Math.min(width-1,find(xs,x))+width*Math.min(zs.length-2,find(zs,z));
    }
    double x(int i){int a=i%width;return (xs[a]+xs[a+1])*.5;}
    double z(int i){int a=i/width;return (zs[a]+zs[a+1])*.5;}
    // Even when the centre is out of range, part of this free
    // interval can be a perfectly good approach. Stay just inside it.
    private static double nearest(double[] axis,int i,double wish){
        double a=axis[i],b=axis[i+1],margin=Math.min(.004,(b-a)*.25);
        return Math.clamp(wish,a+margin,b-margin);
    }
    double xNear(int i,double wish){return nearest(xs,i%width,wish);}
    double zNear(int i,double wish){return nearest(zs,i/width,wish);}
    double height(int i){return rise[i];}
    int count(){return size;}
    boolean blocked(int i){return i<0 || solid[i]!=0;}
    boolean unsafe(int i){return i>=0 && risk[i];}
    boolean roomy(int i){return i>=0 && seed[i];}

    private static int near(double[] axis,double v){
        return Math.clamp(find(axis,v+EPS*2),0,axis.length-1);
    }
    private void paint(Rect r){
        int a=near(xs,r.x0),b=near(xs,r.x1),c=near(zs,r.z0),d=near(zs,r.z1);
        boolean floor=r.top>=0;
        if(!floor){
            // Room for a turn and some distance from the walls. Never
            // count a door on the far side as a second exit by itself.
            int x0=near(xs,r.x0-.87),x1=near(xs,r.x1+.87);
            for(int k=near(zs,r.z0-.87);k<=Math.min(zs.length-2,near(zs,r.z1+.87));k++)
                Arrays.fill(seed,k*width+x0,k*width+Math.min(width,x1+1),false);
        }
        for(int k=c;k<d;k++)for(int i=k*width+a;i<k*width+b;i++){
            if(floor)rise[i]=Math.max(rise[i],r.top);
            else if(r.gate<0)shut[i]|=-r.gate;
            else solid[i]|=r.gate==0?1:r.gate;
        }
    }
    // Closing either leaf in a double doorway may still leave a clear
    // shoulder beside it. Test the pair only for adjacent, aligned panels.
    // Two separate escape routes must remain independent.
    private static boolean neighbours(Rect r,Rect s){
        if(r.gate>=0 || s.gate>=0 || r.gate==s.gate || r.top>=0 || s.top>=0)return false;
        double dx=Math.abs(r.x0-s.x0),dz=Math.abs(r.z0-s.z0);
        if(Math.abs(r.x1-r.x0-s.x1+s.x0)>EPS || Math.abs(r.z1-r.z0-s.z1+s.z0)>EPS)return false;
        return r.x1-r.x0<r.z1-r.z0?
                dx<EPS && Math.abs(dz-1)<EPS:
                dz<EPS && Math.abs(dx-1)<EPS;
    }
    private void closing(boolean[] alt,long mask){
        flood(alt,mask,-1,-1,1);
        boolean cuts=false;
        for(int i=0;i<size;i++)if(open[i] && !alt[i] && (shut[i]&mask)==0){
            risk[i]=true;cuts=true;
        }
        if(cuts)for(int i=0;i<size;i++)if(open[i] && (shut[i]&mask)!=0)risk[i]=true;
    }
    boolean build(){
        if(boxes.size()>512)return false;
        xs=axis(true,left,right);zs=axis(false,north,south);
        width=xs.length-1;size=width*(zs.length-1);
        if(size<=0 || size>9600)return false;
        solid=new long[size];shut=new long[size];rise=new double[size];
        seed=new boolean[size];risk=new boolean[size];open=new boolean[size];
        Arrays.fill(seed,true);
        for(Rect r:boxes)paint(r);
        around=new int[]{-1,1,-width,width};
        // Reaching the boundary means the local observation is incomplete.
        // Do not infer a cul-de-sac beyond the area actually inspected.
        for(int i=0;i<size;i++)if(edge(i))seed[i]=true;
        queue=new int[size];
        flood(open,0,-1,-1,1);
        boolean[] alt=new boolean[size];
        for(long remaining=leaves;remaining!=0;remaining&=remaining-1)
            closing(alt,Long.lowestOneBit(remaining));
        if(Long.bitCount(leaves)>1){
            Set<Long> pairs=new HashSet<>();
            for(Rect r:boxes)if(r.gate<0)for(Rect s:boxes)
                if(r.gate<s.gate && neighbours(r,s) && pairs.add(-r.gate|-s.gate))
                    closing(alt,-r.gate|-s.gate);
        }
        // A throat that is only one block wide may also be plugged by a
        // new block. Test where the side walls begin, not every corridor
        // tile. A through passage still has an outlet on the opposite side.
        throats(alt);
        for(boolean b:risk)if(b){hasRisk=true;break;}
        return true;
    }

    // A tiny open patch within a pen is not an independent exit. While
    // a wall is going up, flood from connected turning space on the
    // safe side of the existing throats. Only expand the unsafe area.
    boolean roomyAround(double x,double z){
        for(int i=-1;i<=1;i++)for(int k=-1;k<=1;k++){
            int at=locate(x+i*.56,z+k*.56);
            if(!roomy(at) || unsafe(at) || blocked(at))return false;
        }
        return true;
    }
    boolean outside(int i){return i>=0 && connected!=null && connected[i];}
    void closingRoom(){
        if(!hasRisk)return;
        int count=0;
        boolean[] safe=new boolean[size];
        for(int i=0;i<size;i++)if(seed[i] && open[i] && !risk[i] && roomyAround(x(i),z(i))){
            safe[i]=true;queue[count++]=i;
        }
        if(count==0)return;
        for(int k=0;k<count;k++){
            int at=queue[k];
            for(int step:around){
                int j=at+step;
                if(inside(at,j) && !safe[j] && !risk[j] && !blocked(j)){
                    safe[j]=true;queue[count++]=j;
                }
            }
        }
        connected=safe;
        for(int i=0;i<size;i++)if(open[i] && !safe[i])risk[i]=true;
    }

    private boolean edge(int i){return i<width || i>=size-width || i%width==0 || i%width==width-1;}
    private boolean inside(int i,int j){
        return j>=0 && j<size && (Math.abs(j-i)==width || i/width==j/width);
    }
    private boolean solid(int i,long gate){
        return (solid[i]&~gate)!=0 || (shut[i]&gate)!=0;
    }
    private void flood(boolean[] seen,long gate,int a,int b,int stride){
        int count=0;
        Arrays.fill(seen,false);
        if(a>=0)for(int i=a;i<=b;i+=stride)seen[i]=true;
        for(int i=0;i<size;i++)if(seed[i] && !seen[i] && !solid(i,gate)){
            queue[count++]=i;seen[i]=true;
        }
        for(int k=0;k<count;k++){
            int i=queue[k];
            for(int step:around){
                int j=i+step;
                if(inside(i,j) && !seen[j] && !solid(j,gate)){
                    seen[j]=true;queue[count++]=j;
                }
            }
        }
    }
    // A thin post recessed in a narrow hallway is not its entrance.
    // Treat a pinch as an entrance only from a wider, connected side.
    private boolean wide(int i,int along){
        int low=i,high=i;
        while(!edge(low) && open[low-along])low-=along;
        while(!edge(high) && open[high+along])high+=along;
        return (along==1?xs[high%width+1]-xs[low%width]:zs[high/width+1]-zs[low/width])>1.01;
    }
    private void throats(boolean[] alt){
        int tries=0;
        for(int along:new int[]{1,width}){
            int across=along==1?width:1;
            for(int a=0;a<size;a++){
                if(!open[a] || edge(a) || !blocked(a-along))continue;
                int b=a;
                while(!edge(b) && !blocked(b+along))b+=along;
                // A stalk can split a passage into two slim lanes. It does
                // not make either one a doorway that seals the corridor.
                if(edge(b) || solid[a-along]==POST || solid[b+along]==POST)continue;
                double span=along==1?xs[b%width+1]-xs[a%width]:zs[b/width+1]-zs[a/width];
                if(span>1.01)continue;
                for(int forward:new int[]{across,-across}){
                    // The previous section must be wider, the far side
                    // must continue and not already be a known pocket.
                    boolean grows=false,continues=false;
                    for(int j=a;j<=b;j+=along){
                        if(open[j-forward] && (j==a && open[j-forward-along] ||
                                j==b && open[j-forward+along]) && wide(j-forward,along))grows=true;
                        if(open[j+forward] && !risk[j+forward])continues=true;
                    }
                    if(!grows || !continues)continue;
                    flood(alt,0,a,b,along);
                    boolean split=false;
                    for(int j=a;j<=b;j+=along)
                        if(open[j+forward] && !alt[j+forward])split=true;
                    if(split){
                        for(int j=0;j<size;j++)if(open[j] && !alt[j])risk[j]=true;
                        for(int j=a;j<=b;j+=along)risk[j]=true;
                    }
                    if(++tries>=16)return;
                }
            }
        }
    }

    // Find a route out before considering distance to a goal. A wolf
    // already inside can leave by the hazardous tiles, but cannot return
    // to them after stepping into the open.
    private record Visit(int at,double cost) implements Comparable<Visit>{
        public int compareTo(Visit o){return Double.compare(cost,o.cost);}
    }
    private double[] dist;
    private int[] prev;
    double cost(int i){return dist[i];}
    int before(int i){return prev[i];}
    int start(double x,double z){
        int home=locate(x,z);
        if(home>=0 && blocked(home)){
            double best=.04*.04;
            int found=-1;
            for(int i=0;i<size;i++)if(!blocked(i)){
                double a=x(i)-x,b=z(i)-z;
                if(a*a+b*b<best){found=i;best=a*a+b*b;}
            }
            home=found;
        }
        return home;
    }
    void paths(int home){
        if(dist==null){dist=new double[size];prev=new int[size];}
        Arrays.fill(dist,Double.POSITIVE_INFINITY);
        Arrays.fill(prev,-1);
        if(blocked(home))return;
        var work=new PriorityQueue<Visit>();
        dist[home]=0;prev[home]=home;
        work.add(new Visit(home,0));
        while(!work.isEmpty()){
            Visit at=work.remove();
            int i=at.at;
            if(at.cost>dist[i]+EPS)continue;
            for(int step:around){
                int j=i+step;
                if(!inside(i,j) || blocked(j) || risk[j] && !risk[i])continue;
                double d=Math.abs(x(i)-x(j))+Math.abs(z(i)-z(j));
                double cost=dist[i]+d*(risk[j]?1.6:1)+.15*Math.abs(rise[i]-rise[j]);
                if(cost>=dist[j]-EPS)continue;
                dist[j]=cost;prev[j]=i;work.add(new Visit(j,cost));
            }
        }
    }
    // Trace the exact sequence of intervals for a steering shortcut.
    // Do not cut diagonally through a rejected entrance between samples.
    boolean clear(double ax,double az,double bx,double bz){
        int i=locate(ax,az),end=locate(bx,bz);
        if(blocked(i) || blocked(end))return false;
        double dx=bx-ax,dz=bz-az;
        int sx=dx>=0?1:-1,sz=dz>=0?width:-width;
        for(int n=0;n<xs.length+zs.length;n++){
            if(i==end)return true;
            double tx=i%width==end%width?Double.POSITIVE_INFINITY:
                    (xs[i%width+(sx>0?1:0)]-ax)/dx;
            double tz=i/width==end/width?Double.POSITIVE_INFINITY:
                    (zs[i/width+(sz>0?1:0)]-az)/dz;
            int j=i+(tx<=tz?sx:sz);
            if(!inside(i,j) || blocked(j) || risk[j] && !risk[i])return false;
            i=j;
        }
        return false;
    }
}
