package probe;

import org.bukkit.Material;
import org.bukkit.util.BoundingBox;

/** Force ignition in the occupied block, including the last safe tile before a cliff.
 * Look for prolonged contact when the normal panic goal cannot choose a route back. */
final class PawFireLane extends FieldProbe.Lane {
    private int contact, lastTouch, backIn;
    private final boolean cliff, wall;
    private final int side;

    PawFireLane(FieldProbe app,String kind,int index) {
        super(app,kind,index);
        cliff=!kind.equals("PAWOPEN");
        wall=kind.equals("PAWNOTCH");
        side=(run&1)==0 ? 1 : -1;
    }

    @Override void build() {
        deck(-6,cliff ? 5 : 22,8);
        block(5,-1,0,Material.NETHERRACK);
        if (cliff) fill(9,22,0,-8,8,Material.STONE);
        if (wall) for (int y=0;y<2;y++) {
            fill(1,5,y,side,side,Material.STONE);
            fill(1,5,y,-side,-side,Material.STONE);
        }
    }

    @Override void spawn() throws Exception {
        owner=fake(0,3.5,0);
        wolf=pet(5.705+.035*((run/2)%8),side*(.015+.05*(run/16%4)));
        wolf.setAware(false);
    }

    @Override int length() { return 120; }

    @Override void play(int t) {
        if (t==1) {
            if (!wolf.getBoundingBox().overlaps(BoundingBox.of(at(5,0,0).getBlock())))
                throw new IllegalStateException("Missed feet");
            owner.place(15.5,FieldProbe.Y+(cliff ? 1 : 0),z+.5,true);
            block(5,0,0,Material.FIRE);
            shots++;
            wolf.setAware(true);
        }
    }

    @Override void sample(int t) {
        super.sample(t);
        if (!wolf.isValid()) return;
        if (wolf.getBoundingBox().overlaps(BoundingBox.of(at(5,0,0).getBlock()))) {
            if (reached>0 && lastTouch!=t-1) backIn++;
            contact++;
            lastTouch=t;
        } else if (ports==0 && reached<0 && ground) reached=t;
    }

    @Override String header() {
        return HEADER+",hotBox,lastTouch,backIn,thermalDamage";
    }

    @Override String row() {
        return super.row()+","+contact+","+lastTouch+","+backIn+","+f(thermal);
    }
}
