package probe;

import java.util.Set;
import static probe.FieldProbe.Y;
import static org.bukkit.Material.*;

/** One optional walking request, with a dry control and a fire that starts after path selection. */
final class StrollLane extends FieldProbe.Lane {
    static final Set<String> SCENES=Set.of("RESTDRY","RESTFIRE","RESTLAVA","RESTIGNITE","RESTEDGE");
    private final int sign, requested;
    private int accepted, near;
    private double closest=99;

    StrollLane(FieldProbe app,String kind,int index) {
        super(app,kind,index);
        sign=(run&1)==0 ? 1 : -1;
        requested=6+run%7;
    }

    @Override int length() { return 110; }
    @Override void build() {
        deck(-7,23,8);
        fill(-7,23,-2,-8,8,STONE);
        fill(5,12,-1,-3,3,RED_WOOL);
        block(8,-1,0,NETHERRACK);
        if (kind.equals("RESTEDGE")) block(11,-1,0,NETHERRACK);
    }

    @Override void spawn() throws Exception {
        owner=fake(0,14.5,0);
        wolf=pet(15.5,sign*.8);
        wolf.setAware(false);
    }

    @Override void play(int t) {
        if (t==1) {
            wolf.setAware(true);
            owner.place(14.5,Y,z+.5,true);
            if (kind.equals("RESTFIRE")) world.getBlockAt(8,Y,z).setType(FIRE,true);
            if (kind.equals("RESTLAVA")) world.getBlockAt(8,Y-1,z).setType(LAVA,true);
            if (kind.equals("RESTEDGE")) world.getBlockAt(11,Y,z).setType(FIRE,true);
        }
        if (t==requested) {
            var aim=kind.equals("RESTEDGE") ? at(13.5,0,sign) : at(9.5,0,sign*(1+run/2%2));
            if (wolf.getPathfinder().moveTo(aim,1.0)) accepted++;
        }
        if (kind.equals("RESTIGNITE") && t==requested+3)
            world.getBlockAt(8,Y,z).setType(FIRE,true);
    }

    @Override void sample(int t) {
        super.sample(t);
        if (t<requested || ports!=0 || !wolf.isValid()) return;
        double gap=Math.hypot(wolf.getX()-(kind.equals("RESTEDGE") ? 11.5 : 8.5),wolf.getZ()-z-.5);
        closest=Math.min(closest,gap);
        if (gap<2.55) {
            near++;
            if (reached<0) reached=t-requested+1;
        }
    }

    @Override String header() { return HEADER+",requested,accepted,near,minimum"; }
    @Override String row() { return super.row()+","+requested+","+accepted+","+near+","+f(closest); }
}
