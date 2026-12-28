package probe;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Wolf;
import org.bukkit.plugin.java.JavaPlugin;

/** Smoke-test the optional observation columns against a real monster and living owner. */
public final class EntryProbe extends JavaPlugin {
    private Fake keeper;
    private World world;
    private int tick;

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        if (!world.getName().equals("practice") || !Bukkit.getIp().equals("127.0.0.1")
                || Bukkit.getMaxPlayers() != 1) throw new IllegalStateException("Disposable practice only");
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 20));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 40, 1);
    }

    private void command(String s) {
        if (!Bukkit.dispatchCommand(keeper.bukkit, s)) throw new AssertionError(s);
    }

    private void checkLog() throws Exception {
        var dir = Bukkit.getPluginManager().getPlugin("GuardLab").getDataFolder().toPath();
        try (var stream = Files.newDirectoryStream(dir, "round-*.csv")) {
            var file = stream.iterator().next();
            List<String> lines = Files.readAllLines(file);
            var header = List.of(lines.getFirst().split(",",-1));
            int movement = header.indexOf("entryMove"), sight = header.indexOf("targetSight");
            int hand = header.indexOf("biteAction"), target = header.indexOf("quarry");
            int decisions = 0, attempts = 0, received = 0;
            for (String line : lines.subList(1, lines.size())) {
                String[] cols = line.split(",",-1);
                if (cols.length != header.size()) throw new AssertionError("Short row " + cols[1]);
                if (cols[1].equals("mobBite") && cols[16].equals("HUSK") && Double.parseDouble(cols[15]) > 0) {
                    double gap = Double.parseDouble(cols[header.indexOf("targetGap")]);
                    double limit = Double.parseDouble(cols[header.indexOf("biteReach")]);
                    if (gap < 0 || gap > limit + .00001 || !cols[sight].equals("true")
                            || cols[header.indexOf("quarryPos")].isEmpty())
                        throw new AssertionError("Invalid impact "+gap+"/"+limit);
                    received++;
                }
                if (!cols[1].equals("sample") || !cols[target].equals("HUSK")) continue;
                if (!cols[movement].isEmpty() && cols[sight].equals("true")) decisions++;
                if (cols[hand].equals("ATTEMPT") || cols[hand].equals("TAKE")) attempts++;
            }
            if (decisions == 0 || attempts == 0 || received == 0) throw new AssertionError("Missing combat history");
            getLogger().info("PROBE ok decisions="+decisions+" attemptSamples="+attempts+" hits="+received);
        }
    }

    private void step() {
        try {
            if (tick == 0) {
                keeper = new Fake(new UUID(7,21), "Keeper", world, -5.5, 80, .5);
                command("guard arena flat");
            }
            keeper.tick();
            if (tick == 8) command("guard owner");
            if (tick == 14) {
                var pets = world.getEntitiesByClass(Wolf.class).stream()
                    .filter(w -> keeper.bukkit.getUniqueId().equals(w.getOwnerUniqueId())).toList();
                if (pets.size()!=2) throw new AssertionError("Expected two pets");
                for (Wolf w : pets) w.setSitting(false);
            }
            if (tick == 25 || tick == 173) {
                Husk mob = world.spawn(keeper.bukkit.getLocation().add(8,0,tick == 25 ? .5 : -3.5),
                    Husk.class, m -> { m.setAdult(); m.getEquipment().clear(); });
                if (mob.getVehicle() instanceof Chicken chicken) {
                    mob.leaveVehicle();
                    chicken.remove();
                }
                mob.setTarget(keeper.bukkit);
            }
            if (tick == 50) command("tf wolves detail");
            if (tick == 318) command("guard stop");
            if (tick++ > 320) {
                checkLog();
                getLogger().info("PROBE done");
                Bukkit.getScheduler().cancelTasks(this);
                Bukkit.shutdown();
            }
        } catch (Throwable ex) {
            getLogger().log(Level.SEVERE,"PROBE FAIL",ex);
            Bukkit.getScheduler().cancelTasks(this);
            Bukkit.shutdown();
        }
    }
}
