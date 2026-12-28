package probe;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

/** Passive observer. Locations at a damage event may differ from the pre-entity-tick frames. */
final class EntryTrace implements AutoCloseable {
    private final BufferedWriter events, frames, starts, decisions;
    private static final String[] KEYS = "combatState,routeState,entryMove,entryAge,biteAction,biteAge,targetGap,targetSight,targetHp,targetImmune,targetAim,closingSpeed,ownerGap".split(",");
    private Field report;
    private Method sample;
    private boolean checked;
    private int origin;
    private final Object plugin;
    private final Map<?,?> pets;
    private final Field clock;
    private Field attack, goal, leap, started;

    EntryTrace() throws Exception {
        plugin = Bukkit.getPluginManager().getPlugin("TrailFang");
        pets = (Map<?,?>)field(plugin,"pets").get(plugin);
        clock = field(plugin,"time");
        decisions = Boolean.getBoolean("entry.decisions")
            ? file("decisions","scene,run,tick,actor,"+String.join(",",KEYS)) : null;
        starts = file("starts","scene,run,actor,type,mount,speed,knockResist,hp,x,y,z");
        events = file("hits","scene,run,tick,from,to,cause,damage,hp,x,y,z,tx,ty,tz,ox,oz,serverTick");
        frames = Boolean.getBoolean("entry.frames") ? file("frames",
            "scene,run,tick,actor,type,x,y,z,vx,vy,vz,hp,immune,ground,target,readyIn,leapAge") : null;
    }

    private static Field field(Object source, String key) throws ReflectiveOperationException {
        Field f = source.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }

    private static BufferedWriter file(String name, String header) throws IOException {
        var w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(
            Files.newOutputStream(Path.of(name+".csv.gz")),65536), StandardCharsets.UTF_8));
        w.write(header+"\n");
        return w;
    }

    @Override public void close() throws IOException {
        starts.close();
        events.close();
        if (frames != null) frames.close();
        if (decisions != null) decisions.close();
    }

    private static String name(FieldProbe.Lane l, Entity who) {
        if (who == null) return "-";
        if (who == l.owner.bukkit) return "P";
        if (who == l.wolf) return "W";
        int i = l.actors.indexOf(who);
        if (i < 0) return who.getType().name();
        return (who instanceof Wolf ? "W" : "M")+i;
    }

    private static double r(double v) {
        return Math.round(v*10000)/10000.0;
    }

    private static String xyz(FieldProbe.Lane l, Entity e) {
        return e == null ? ",," : r(e.getX())+","+r(e.getY()-FieldProbe.Y)+","+r(e.getZ()-l.z-.5);
    }

    void hit(FieldProbe.Lane l, int t, EntityDamageEvent e) {
        Entity by = e instanceof EntityDamageByEntityEvent b ? b.getDamager() : null, to = e.getEntity();
        double hp = to instanceof LivingEntity living ? living.getHealth() : -1;
        try {
            events.write(l.kind+","+l.run+","+t+","+name(l,by)+","+name(l,to)+","+e.getCause()+","
                +r(e.getFinalDamage())+","+r(hp)+","+xyz(l,by)+","+xyz(l,to)+","
                +r(l.owner.bukkit.getX())+","+r(l.owner.bukkit.getZ()-l.z-.5)+","+(Bukkit.getCurrentTick()-origin)+"\n");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /**
     * A natural chicken rider can be moved to an adjacent block by leaveVehicle().
     * For the paired control suppress randomized spawn equipment, attributes and mount,
     * then vary knockback resistance across runs in the observed unarmored range.
     * Do this before the entity is added, never reposition it during play.
     */
    static <T extends Mob> T spawn(World world, Location at, Class<T> type, int run, int slot, Consumer<T> prepare) {
        if (!"paired".equals(System.getProperty("mount"))) return world.spawn(at,type,prepare);
        return world.spawn(at,type,false,m -> {
            prepare.accept(m);
            double resist = (Math.floorMod(run*37+slot*17,100)+.5)*.0005;
            m.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(resist);
        });
    }

    /** The original randomized spawn can create a chicken before setAdult(). Keep the old default. */
    static void mount(Mob mob) {
        String mode = System.getProperty("mount","original");
        if (mode.equals("original")) return;
        if (mode.equals("paired")) {
            if (mob.isInsideVehicle()) throw new AssertionError("Paired spawn has a mount");
            return;
        }
        if (mob.getVehicle() instanceof Chicken c) {
            mob.leaveVehicle();
            c.remove();
        }
        if (mode.equals("jockey")) {
            Chicken mount = mob.getWorld().spawn(mob.getLocation(),Chicken.class,c -> {
                c.setAdult();
                c.setIsChickenJockey(true);
            });
            if (!mount.addPassenger(mob)) throw new AssertionError("Failed to mount "+mob.getType());
        } else if (mob.isInsideVehicle()) throw new AssertionError("Unexpected vehicle");
    }

    void sample(FieldProbe.Lane l, int t) throws Exception {
        if (t == 1) origin = Bukkit.getCurrentTick()-1;
        if (t == 1) for (Entity e : l.actors) if (e instanceof Mob a) {
            starts.write(l.kind+","+l.run+","+name(l,a)+","+a.getType()+","
                +(a.getVehicle()==null ? "-" : a.getVehicle().getType())+","
                +r(a.getAttribute(Attribute.MOVEMENT_SPEED).getValue())+","
                +r(a.getAttribute(Attribute.KNOCKBACK_RESISTANCE).getValue())+","
                +r(a.getHealth())+","+xyz(l,a)+"\n");
        }
        if (frames == null) return;
        frame(l,t,l.owner.bukkit);
        for (Entity e : l.actors) if (e instanceof LivingEntity a && a.isValid() && !a.isDead()) frame(l,t,a);
    }

    private void decision(FieldProbe.Lane l, int t, LivingEntity a, Object c) throws Exception {
        if (!checked) {
            checked = true;
            try {
                report = field(c,"observation");
                sample = report.getType().getDeclaredMethod("sample", c.getClass());
                sample.setAccessible(true);
            } catch (NoSuchFieldException oldPlugin) {
                // Preserve the same sampling schedule with blank columns for earlier versions.
            }
        }
        Map<?,?> values = sample == null ? Map.of() : (Map<?,?>)sample.invoke(report.get(c), c);
        decisions.write(l.kind+","+l.run+","+t+","+name(l,a));
        for (String key : KEYS) {
            Object value = values.get(key);
            decisions.write(","+(value == null ? "" : value));
        }
        decisions.write("\n");
    }

    private void frame(FieldProbe.Lane l, int t, LivingEntity a) throws Exception {
        long ready = -1, age = -1;
        Object c = a instanceof Wolf ? pets.get(a.getUniqueId()) : null;
        if (c != null) {
            if (attack == null) {
                attack = field(c,"nextAttack");
                goal = field(c,"goal");
                leap = field(goal.get(c),"leap");
                started = field(leap.get(goal.get(c)),"started");
            }
            long now = clock.getLong(plugin);
            if (decisions != null) decision(l,t,a,c);
            ready = Math.max(0,attack.getLong(c)-now);
            long dt = now-started.getLong(leap.get(goal.get(c)));
            if (dt >= 0 && dt <= 14) age = dt;
        }
        String target = a instanceof Mob m ? name(l,m.getTarget()) : "-";
        var v = a.getVelocity();
        frames.write(l.kind+","+l.run+","+t+","+name(l,a)+","+a.getType()+","+xyz(l,a)+","
            +r(v.getX())+","+r(v.getY())+","+r(v.getZ())+","+r(a.getHealth())+","+a.getNoDamageTicks()+","
            +(a.isOnGround()?1:0)+","+target+","+ready+","+age+"\n");
    }
}
