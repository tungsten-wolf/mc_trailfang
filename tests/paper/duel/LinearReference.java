package dev.trailfang;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.Location;

/** Compile and run against the original 3.75.0 JAR in its own JVM, before scoring 3.76.0. */
public final class LinearReference {
    public static void main(String[] args) throws Exception {
        OwnerLead[] lead = {};
        int round = -1, checks = 0;
        try (var input = Files.newBufferedReader(Path.of(args[0]));
             var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(args[1]))))) {
            String line;
            while ((line = input.readLine()) != null) {
                String[] row = line.split(",");
                int id = Integer.parseInt(row[0]);
                if (args[2].equals("dev") && id > 244 || args[2].equals("test") && id <= 244) continue;
                if (id != round) {
                    lead = new OwnerLead[]{new OwnerLead(), new OwnerLead(), new OwnerLead()};
                    round = id;
                }
                int tick = Integer.parseInt(row[1]);
                Location loc = new Location(null, Double.parseDouble(row[2]), Double.parseDouble(row[3]),
                        Double.parseDouble(row[4]));
                // Stream one decision at each interval. The even and odd 2-tick series keep separate histories.
                for (int interval = 1; interval <= 2; interval++) {
                    OwnerLead model = lead[interval == 1 ? 0 : 1 + Math.floorMod(tick, 2)];
                    boolean ready = row[5].equals("1") && model.observe(loc, tick);
                    out.writeBoolean(ready);
                    if (ready) {
                        Location forecast = model.forecast(loc);
                        out.writeDouble(forecast.getX());
                        out.writeDouble(forecast.getZ());
                    }
                    checks++;
                }
            }
        }
        System.out.println("Reference observations: " + checks);
    }
}
