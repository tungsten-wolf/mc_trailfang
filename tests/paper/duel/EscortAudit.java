package probe;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Locale;
import org.bukkit.util.BoundingBox;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

import static probe.DuelChecks.field;

/** A read-only sample after the owner's step and before the next wolf AI update.
 * A nearby wolf is not necessarily able to bite. Report geometry and actual events separately. */
final class EscortAudit {
    private final DuelChecks test;
    private final Method move, decisions;
    private final Windows windows = Boolean.getBoolean("escortWindows") ? new Windows() : null;
    private final Footwork footwork;
    private final RangeAudit rangeAudit;
    private final Map<?,?> states;
    private final Location[] goals;
    private int ticks, screen, advance, ward, together, sameGoal, angle, grace;
    private int near, open, out, late, graceFree, timeToBite, centered, closePack;
    private int hits, first, active, after, beforeContact, repeats, previous = -100;
    private int beforeBites, currentBites, afterBites;
    private final int start, end;

    EscortAudit(DuelChecks test, int start, int end, int lastTick) throws Exception {
        this.test = test;
        this.start = start;
        this.end = end;
        move = test.type("Campaign").getDeclaredMethod("move", Player.class, long.class);
        move.setAccessible(true);
        if (Boolean.getBoolean("packDecisions")) {
            decisions = test.type("Ward").getDeclaredMethod("decisions");
            decisions.setAccessible(true);
            decisions.invoke(null);
        } else decisions = null;
        states = (Map<?,?>) field(test.type("Pack"), "data");
        goals = new Location[test.pack.size()];
        rangeAudit = Boolean.getBoolean("packExposure") ? new RangeAudit(test, lastTick) : null;
        footwork = Boolean.getBoolean("packMotion") ? new Footwork(test.pack.size()) : null;
    }

    // This probe only reads the practice bot for offline scoring. The fighting
    // plugin never has access to these states, the starting number or the itinerary.
    private static final class Windows {
        final StringBuilder guard = new StringBuilder(), plan = new StringBuilder(), foe = new StringBuilder(),
                gap = new StringBuilder(), cover = new StringBuilder(), ward = new StringBuilder(),
                pause = new StringBuilder(), hurt = new StringBuilder(), damage = new StringBuilder(), bite = new StringBuilder();
        int lastHits, lastHurt, lastBites;
        Method state;
        String action(Object controller) throws Exception {
            if (controller == null) return "S";
            if (controller instanceof String phase) return phase;
            if (state == null) {
                state = controller.getClass().getDeclaredMethod("state");
                state.setAccessible(true);
            }
            return state.invoke(controller).toString();
        }
        void record(Player owner, String intent, Object controller, double distance, boolean centered, boolean reaches,
                    boolean ready, int steering, int holding, int ownerHits, int wolfHits, int bites) throws Exception {
            guard.append(owner.isBlocking() ? 'B' : owner.hasActiveItem() ? 'U' : 'N');
            plan.append(intent.charAt(0));
            String step = action(controller);
            foe.append(step.equals("REST") ? 'T' : step.charAt(0));
            gap.append(distance < 3.2 ? 'C' : distance < 5.5 ? 'N' : distance <= 9 ? 'M' : 'F');
            cover.append((centered ? 4 : 0) + (reaches ? 2 : 0) + (ready ? 1 : 0));
            ward.append(steering);
            pause.append(holding);
            hurt.append(ownerHits - lastHits);
            damage.append(wolfHits - lastHurt);
            bite.append(bites - lastBites);
            lastHits = ownerHits;
            lastHurt = wolfHits;
            lastBites = bites;
        }
        void report(DuelChecks test, int pattern) {
            test.log("windows " + test.scene + "," + pattern + "," + String.join(",",
                    guard, plan, foe, gap, cover, ward, pause, hurt, damage, bite));
        }
    }

    void observe(Player owner, Player enemy, int ownerHits, int bites, int wolfHits, Object controller) throws Exception {
        int t = test.t;
        long now = (long) field(test.fang, "time");
        Location home = owner.getLocation(), at = enemy.getLocation();
        double dx = home.getX()-at.getX(), dz = home.getZ()-at.getZ(), gap = Math.hypot(dx, dz);
        ticks++;
        String intent = move.invoke(null, owner, now).toString();
        switch (intent) {
            case "SCREEN" -> screen++;
            case "ADVANCE" -> advance++;
        }
        int steering = 0, support = 0, holding = 0;
        boolean overlap = false, covers = false, reaches = false, ready = false;
        for (Wolf w : test.pack) {
            if (w.isDead() || !w.isValid()) continue;
            Object c = test.pet(w);
            if (c == null) continue;
            Object s = states.get(c);
            if (s != null) {
                Object motive = field(s, "motive");
                long last = (long) field(motive, "at");
                if (now - last <= 2 && "WARD".equals(String.valueOf(field(motive, "why")))) {
                    Location goal = (Location) field(s, "goal");
                    if (goal != null) {
                        for (int i=0; i<steering; i++)
                            if (goals[i].distanceSquared(goal) < .6*.6) overlap = true;
                        goals[steering++] = goal;
                    }
                }
                if (now - (long) field(motive, "pausedAt") <= 1) {
                    switch (String.valueOf(field(motive, "pause"))) {
                        case "ANGLE" -> { angle++; holding++; }
                        case "GRACE" -> grace++;
                    }
                }
            }
            if (gap >= 3.2) continue;
            double wx = w.getX()-at.getX(), wz = w.getZ()-at.getZ(), distance = Math.hypot(wx, wz);
            if (distance <= 3) support++;
            if (w.getLocation().distanceSquared(at) > 1.900001 * 1.900001) continue;
            reaches = true;
            boolean can = (long) field(c, "nextAttack") <= now;
            ready |= can;
            if (wx*dx + wz*dz >= .6 * distance * gap) covers = true;
        }
        if (windows != null)
            windows.record(owner, intent, controller, gap, covers, reaches, ready, steering, holding, ownerHits, wolfHits, bites);
        if (windows != null && Boolean.getBoolean("trace") && !Boolean.getBoolean("recorded")) {
            StringBuilder line = new StringBuilder("frame ").append(test.scene).append(',').append(t);
            line.append(',').append(windows.guard.charAt(t)).append(',').append(intent).append(',').append(windows.foe.charAt(t));
            point(line, home);
            point(line, at);
            line.append(',').append(ownerHits).append(',').append(wolfHits).append(',').append(bites);
            for (Wolf w : test.pack) {
                point(line, w.getLocation());
                Object c = test.pet(w), s = c == null ? null : states.get(c);
                Object m = s == null ? null : field(s, "motive");
                String why = m == null ? "NONE" : String.valueOf(field(m, "why"));
                line.append(',').append(why).append(',').append(c == null ? -1 : Math.max(0L, (long) field(c, "nextAttack") - now));
            }
            test.log(line.toString());
        }
        if (rangeAudit != null) rangeAudit.observe(test, enemy, at, now, bites);
        if (footwork != null) footwork.observe(test, holding, gap, bites);
        ward += steering;
        if (steering > 1) together++;
        if (overlap) sameGoal++;
        if (gap < 3.2) {
            near++;
            if (!covers) open++;
            else centered++;
            if (support >= 2) closePack++;
            if (!reaches) out++;
            if (enemy.getNoDamageTicks() <= enemy.getMaximumNoDamageTicks() / 2) {
                graceFree++;
                if (!ready) late++;
                else timeToBite++;
            }
        }
        if (ownerHits > hits) {
            int n = ownerHits - hits;
            if (t < start) first += n;
            else if (t < end) active += n;
            else after += n;
            if (bites == 0) beforeContact += n;
            if (t - previous <= 16) repeats++;
            hits = ownerHits;
            previous = t;
        }
        if (t < start) beforeBites = bites;
        else if (t < end) currentBites = bites - beforeBites;
        else afterBites = bites - beforeBites - currentBites;
    }

    private static void point(StringBuilder line, Location at) {
        line.append(',').append(Math.round(at.getX()*1000)).append(',').append(Math.round(at.getZ()*1000));
    }

    void report(int pattern) throws Exception {
        int[] values = {ticks, screen, advance, ward, together, sameGoal, angle, grace, near, open, out,
            late, graceFree, timeToBite, centered, closePack, hits, first, active, after, beforeContact,
            repeats, beforeBites, currentBites, afterBites};
        StringBuilder s = new StringBuilder("escortaudit ").append(test.scene).append(',').append(pattern);
        for (int v : values) s.append(',').append(v);
        test.log(s.toString());
        if (windows != null) windows.report(test, pattern);
        if (rangeAudit != null) rangeAudit.report(test, pattern);
        if (footwork != null) footwork.report(test, pattern);
        if (decisions != null) {
            StringBuilder counts = new StringBuilder("wardevents ").append(test.scene).append(',').append(pattern);
            for (int n : (int[]) decisions.invoke(null)) counts.append(',').append(n);
            test.log(counts.toString());
        }
    }

    // Geometric weapon exposure is a separate, optional observation. It does not
    // invoke an AI goal or assume the player is looking or ready to swing.
    private static final class RangeAudit {
        private final Method reach, gap;
        private final int length;
        private int blade, beyond, cooling, noCover, first = -1, windows, replies, delay;
        private int previous, away, pending = -1;

        RangeAudit(DuelChecks test, int lastTick) throws Exception {
            length = lastTick;
            Class<?> window = test.type("BiteWindow");
            reach = window.getDeclaredMethod("reach", Player.class);
            gap = window.getDeclaredMethod("gap", test.type("Companion"), Location.class, Location.class);
            reach.setAccessible(true);
            gap.setAccessible(true);
        }

        void observe(DuelChecks test, Player p, Location at, long now, int bites) throws Exception {
            Location eye = p.getEyeLocation();
            double radius = (double) reach.invoke(null, p);
            int t = test.t, outside = 0;
            boolean contact = false, ready = false, landed = bites > previous;
            for (Wolf w : test.pack) {
                if (!w.isValid() || w.isDead()) continue;
                Object c = test.pet(w);
                if (c == null) continue;
                Location here = w.getLocation();
                boolean close = here.distanceSquared(at) <= 1.9 * 1.9;
                boolean recover = (long) field(c, "nextAttack") > now;
                contact |= close;
                ready |= close && !recover;
                if ((double) gap.invoke(null, c, eye, here) > radius) continue;
                blade++;
                if (!close) {
                    beyond++;
                    outside++;
                } else if (recover) cooling++;
            }
            if (!ready) noCover += outside;
            if (landed && first < 0) first = t;
            // After the first successful contact, require 13 consecutive samples
            // outside the whole pack's reach. Each return gets one full bite period.
            if (previous > 0 && away >= 13 && (contact || landed) && pending < 0 && t + 18 <= length) {
                windows++;
                pending = t;
            }
            if (pending >= 0 && landed) {
                replies++;
                delay += t - pending;
                pending = -1;
            }
            if (pending >= 0 && t - pending >= 18) pending = -1;
            away = contact || landed ? 0 : away + 1;
            previous = bites;
        }

        void report(DuelChecks test, int pattern) {
            test.log("escortreach " + test.scene + "," + pattern + "," + blade + "," + beyond + "," + cooling
                    + "," + noCover + "," + first + "," + windows + "," + replies + "," + delay + "," + test.strikes.fields());
        }
    }

    // Read measured steps, not speed attributes or waypoint changes. Includes enemy knockback.
    private static final class Footwork {
        private final Location[] previous;
        private final BoundingBox[] boxes;
        private final double[] vx, vz;
        private int samples, stopped, turns, reversals, pairs, overlaps, angles, both, exposed, longest;
        private int hitCount, waiting;
        private double walked;

        Footwork(int size) {
            previous = new Location[size];
            boxes = new BoundingBox[size];
            vx = new double[size];
            vz = new double[size];
        }

        void observe(DuelChecks test, int holding, double gap, int bites) {
            for (int i=0; i<test.pack.size(); i++) {
                Wolf w = test.pack.get(i);
                if (!w.isValid() || w.isDead()) {
                    boxes[i] = null;
                    previous[i] = null;
                    vx[i] = vz[i] = 0;
                    continue;
                }
                BoundingBox box = boxes[i] = w.getBoundingBox();
                for (int j=0; j<i; j++) if (boxes[j] != null) {
                    pairs++;
                    if (box.overlaps(boxes[j])) overlaps++;
                }
                Location last = previous[i], here = previous[i] = w.getLocation();
                if (last == null) continue;
                double dx = here.getX() - last.getX(), dz = here.getZ() - last.getZ();
                double step = Math.hypot(dx, dz), prior = Math.hypot(vx[i], vz[i]);
                samples++;
                walked += step;
                if (step < .03) stopped++;
                if (step >= .05 && prior >= .05) {
                    turns++;
                    if (dx * vx[i] + dz * vz[i] < -.5 * step * prior) reversals++;
                }
                vx[i] = dx;
                vz[i] = dz;
            }
            if (gap < 3.2) {
                if (holding > 0) angles++;
                if (holding >= 2) both++;
                waiting = bites > hitCount ? 0 : waiting + 1;
                if (waiting >= 13) exposed++;
                longest = Math.max(longest, waiting);
            } else waiting = 0;
            hitCount = bites;
        }

        void report(DuelChecks test, int pattern) {
            test.log(String.format(Locale.ROOT, "escortstep %s,%d,%d,%.5f,%d,%d,%d,%d,%d,%d,%d,%d,%d",
                    test.scene, pattern, samples, walked, stopped, turns, reversals, pairs, overlaps,
                    angles, both, exposed, longest));
        }
    }
}
