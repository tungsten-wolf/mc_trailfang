package dev.trailfang;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Locale;
import org.bukkit.Location;

/** Blind six-tick forecasts using only previously observed, public player samples.
 * This checks the motion model alone, without combat, visibility or terrain selection. */
public final class LeadReplay {
    record Prediction(int due, Location here, Location linear, Location curve, boolean turning) {}

    private static final class Scores {
        int windows, count, wins, losses;
        double current, linear, curve, max, fallback;
        void add(Prediction p, Location actual) {
            windows++;
            if (p.linear == null) {
                // Both variants use the current location when observations are insufficient.
                fallback += error(p.here, actual);
                return;
            }
            count++;
            double x = error(p.linear, actual), y = error(p.curve, actual);
            current += error(p.here, actual);
            linear += x;
            curve += y;
            max = Math.max(max, error(p.here, p.curve));
            if (x > y + 1e-8) wins++;
            if (y > x + 1e-8) losses++;
        }

        void print(PrintWriter out, int round, int interval, String group) {
            out.printf(Locale.ROOT, "%d,%d,%s,%d,%d,%.9f,%.9f,%.9f,%d,%d,%.9f,%.9f\n",
                    round, interval, group, windows, count, current, linear, curve, wins, losses, max, fallback);
        }
    }

    private static double error(Location one, Location two) {
        return Math.hypot(one.getX() - two.getX(), one.getZ() - two.getZ());
    }

    private final int interval;
    private final ArrayDeque<Prediction> pending = new ArrayDeque<>();
    private final Scores all = new Scores(), turns = new Scores();
    private final OwnerLead[] lead = {new OwnerLead(), new OwnerLead()};

    private LeadReplay(int interval) { this.interval = interval; }

    private void read(int tick, Location loc, boolean dry, DataInputStream reference) throws IOException {
        while (!pending.isEmpty() && pending.getFirst().due <= tick) {
            Prediction p = pending.removeFirst();
            if (p.due != tick) continue;
            all.add(p, loc);
            if (p.turning) turns.add(p, loc);
        }
        OwnerLead l = lead[Math.floorMod(tick, interval)];
        boolean ready = dry && l.observe(loc, tick);
        Location line = ready ? l.forecast(loc, OwnerLead.Trajectory.LINEAR) : null;
        Location arc = ready ? l.forecast(loc, OwnerLead.Trajectory.CURVE) : null;
        if (reference != null) {
            if (reference.readBoolean() != ready ||
                    ready && (Double.compare(reference.readDouble(), line.getX()) != 0 ||
                              Double.compare(reference.readDouble(), line.getZ()) != 0))
                throw new AssertionError("3.75.0 differs at tick " + tick + ", interval " + interval);
        }
        if (ready && !(error(loc, arc) <= 1.5000001)) throw new AssertionError("lead out of bounds");
        pending.add(new Prediction(tick + 6, loc, line, arc, ready && l.turning()));
    }

    public static void main(String[] args) throws Exception {
        int round = -1;
        LeadReplay[] readers = {};
        try (var reference = args.length > 3
                    ? new DataInputStream(new BufferedInputStream(Files.newInputStream(Path.of(args[3])))) : null;
             var input = Files.newBufferedReader(Path.of(args[0]));
             var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.print("round,interval,group,windows,forecasts,currentSum,linearSum,curveSum,closer,worse,maxBlocks,fallbackSum\n");
            String s;
            while ((s = input.readLine()) != null) {
                String[] row = s.split(",");
                int id = Integer.parseInt(row[0]);
                if (args[2].equals("dev") && id > 244 || args[2].equals("test") && id <= 244) continue;
                if (id != round) {
                    for (var r : readers) r.print(out, round);
                    round = id;
                    readers = new LeadReplay[]{new LeadReplay(1), new LeadReplay(2)};
                }
                int tick = Integer.parseInt(row[1]);
                Location loc = new Location(null, Double.parseDouble(row[2]), Double.parseDouble(row[3]),
                        Double.parseDouble(row[4]));
                for (var r : readers) r.read(tick, loc, row[5].equals("1"), reference);
            }
            for (var r : readers) r.print(out, round);
            if (reference != null) {
                if (reference.read() != -1) throw new AssertionError("Unused reference samples");
                System.out.println("Matched all linear forecasts and abstentions");
            }
            if (out.checkError()) throw new java.io.IOException("Could not save scores");
        }
    }

    private void print(PrintWriter out, int round) {
        all.print(out, round, interval, "all");
        turns.print(out, round, interval, "turn");
    }
}
