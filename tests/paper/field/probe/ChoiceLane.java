package probe;

import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import static probe.FieldProbe.Y;

/** NATURALGAP uses natural selection. ASKAROUND and FARAROUND give the
 * local planner one request on the live terrain, as after a partial path. */
final class ChoiceLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("NATURALGAP","ASKAROUND","FARAROUND","NEEDGAP","STOPGAP","RESTGAP");
    private final int sign;
    private int requested, chosen, resting, restJumps, stopped;
    private double sideways;

    ChoiceLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = run % 2 == 0 ? 1 : -1;
    }

    @Override int length() { return 145; }

    @Override void build() {
        deck(-6, 21, 8);
        int width = switch (kind) {
            case "NEEDGAP","STOPGAP","RESTGAP" -> 9;
            case "FARAROUND" -> 6;
            default -> 3;
        };
        for (int k = -8; k < width; k++) fill(6, 7, -1, k*sign, k*sign, Material.AIR);
    }

    @Override void spawn() throws Exception {
        owner = fake(0, 1.5, 0);
        wolf = pet(kind.equals("RESTGAP") ? 5.1 : .5, sign*(run/2%3)*.08);
        wolf.setAware(false);
    }

    static Object read(Object source, String key) throws ReflectiveOperationException {
        var f = source.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(source);
    }

    static Object pet(org.bukkit.entity.Wolf wolf) throws ReflectiveOperationException {
        var plugin = org.bukkit.Bukkit.getPluginManager().getPlugin("TrailFang");
        return ((java.util.Map<?,?>)read(plugin, "pets")).get(wolf.getUniqueId());
    }

    private void request() throws ReflectiveOperationException {
        var c = pet(wolf);
        if (c == null) return;
        var route = read(read(c,"goal"),"route");
        var begin = route.getClass().getDeclaredMethod("begin", c.getClass(), Location.class,
            Location.class, double.class, boolean.class, boolean.class);
        begin.setAccessible(true);
        boolean accepted = (boolean)begin.invoke(route,c,wolf.getLocation(),owner.bukkit.getLocation(),1.2,false,false);
        requested = accepted ? 1 : -1;
    }

    @Override void play(int t) {
        if (t == 1) {
            wolf.setAware(true);
            owner.place(kind.equals("RESTGAP") ? 4.5 : 16.5, Y, z+.5, true);
            if (kind.equals("RESTGAP")) stopped = 1;
        }
        if (kind.equals("STOPGAP") && stopped == 0 && wolf.getX() >= 3.15) {
            owner.place(3.5,Y,z+.5,true);
            stopped = t;
        }
        if (t == 3 + index%4 && (kind.equals("ASKAROUND") || kind.equals("FARAROUND"))) {
            try { request(); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
    }

    @Override void sample(int t) {
        int old = jumps;
        super.sample(t);
        if (!wolf.isValid() || ports != 0) return;
        if (stopped > 0) {
            resting++;
            restJumps += jumps - old;
        }
        if (wolf.getX() >= 5.7 && wolf.getX() <= 8.3) {
            double lateral = (wolf.getZ()-z-.5)*sign;
            sideways = Math.max(sideways,lateral);
            if (wolf.getX() >= 6.3 && wolf.getX() <= 7.7 && lateral < 2.5) chosen = 1;
        }
        if (reached < 0 && wolf.getX() >= 12.5 && falls == 0) reached = t;
    }

    @Override String header() { return HEADER+",askedRoute,directGap,aroundZ,restTicks,restJumps,restSince"; }
    @Override String row() {
        return super.row()+","+requested+","+chosen+","+f(sideways)+","+resting+","+restJumps+","+stopped;
    }
}
