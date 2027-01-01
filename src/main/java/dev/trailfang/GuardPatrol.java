package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * One temporary outing per squad. The post and the existing individual grudges
 * are authoritative. No extra grudge or player position is saved for the trip.
 */
final class GuardPatrol {
    static final int CONTACT = 28;
    private static final int SEPARATED = 24;
    private static final int MAX_TEAM = 4;
    private static final int RETALIATION = 8;
    private static final int REVIEW = 10;
    private static final int COOLDOWN = 600;
    private static final int STUCK = 200;
    private static final int LIMIT = 3600;
    private static final int SECTOR = 16;
    private final TrailFang app;
    private final List<Party> parties = new ArrayList<>();
    private final List<StandDown> rests = new ArrayList<>();

    private record StandDown(UUID owner, UUID foe, Location post, long until, double reenter) {
        boolean applies(Companion c, Player target, Location seat) {
            return owner.equals(c.ownerId) && foe.equals(target.getUniqueId()) && post.getWorld() == seat.getWorld()
                && post.distanceSquared(seat) <= SECTOR * SECTOR
                && (reenter == 0 || post.distanceSquared(target.getLocation()) > reenter * reenter);
        }
    }

    GuardPatrol(TrailFang app) {
        this.app = app;
    }

    static final class Leg {
        final Companion c;
        final Location post;
        final UUID foe;
        long nextPath, progress;
        int range;
        double best = Double.MAX_VALUE;
        boolean home, woke;
        Location waypoint;

        Leg(Companion c, Player target, long now, double radius) {
            this.c = c;
            this.post = Reputation.station(c).clone();
            this.foe = target.getUniqueId();
            this.progress = now;
            this.range = (int) Math.ceil(radius);
            this.woke = !c.wolf.isSitting();
        }

        boolean targets(Player p) {
            return !home && foe.equals(p.getUniqueId());
        }

        boolean attached() {
            var w = c.wolf;
            return c.patrol == this && c.app.pet(w) == c && w.isValid() && !w.isDead()
                && w.getWorld() == post.getWorld() && w.isTamed() && c.ownerId.equals(w.getOwnerUniqueId())
                && w.hasAI() && w.isAware() && !w.isLeashed() && !w.isInsideVehicle() && w.getPassengers().isEmpty()
                && c.errand == null && c.exile == null && !c.transferring && !c.paused
                && (woke ? !w.isSitting() && post.equals(c.sitHome) : w.isSitting() && c.sitHome == null);
        }

        void finish(long now) {
            if (c.patrol != this) return;
            c.patrol = null;
            c.patrolAfter = now + COOLDOWN;
            if (c.sitHome != null && c.wolf.isValid() && c.wolf.getTarget() == null)
                c.sitAlertUntil = Math.min(c.sitAlertUntil, now);
        }

        void recall(long now) {
            home = true;
            waypoint = null;
            nextPath = 0;
            progress = now;
            best = Double.MAX_VALUE;
            if (!woke || !attached()) return;
            if (c.wolf.getTarget() instanceof Player p && foe.equals(p.getUniqueId())) c.disengage();
            if (c.escape == null && c.wolf.getTarget() == null) c.wolf.getPathfinder().stopPathfinding();
        }

        // The combat goal takes over at contact. Farther away walk ordinary
        // short paths, so the game never needs a single cross-country attack path.
        boolean walking() {
            return woke && waypoint != null && c.sitHome != null && c.escape == null && c.kite == null
                && c.intercept == null && !c.diving.active && !c.motion.airborne() && !c.restricted
                && c.wolf.getTarget() == null && c.free() && c.app.time >= c.recallUntil && !Truce.active(c);
        }

        void walk(long now) {
            if (!walking()) return;
            Pack.state(c).motive.set(home ? Motive.Why.POST_RETURN : Motive.Why.PATROL, now);
            if (now < nextPath || !c.app.reservePath()) return;
            var nav = c.wolf.getPathfinder();
            Location here = c.wolf.getLocation();
            Location end = Pursuit.waypoint(here, waypoint);
            nextPath = now + 5;
            if (end == null || !Traversal.loaded(end)) return;
            var path = Routes.pick(nav, end, c);
            if (Routes.usable(c, path, end, false) && nav.moveTo(path, Pace.WALK)) nextPath = now + 14;
        }
    }

    static int range(Companion c, Player p) {
        return c.patrol != null && c.patrol.targets(p) ? c.patrol.range : 0;
    }

    static boolean marching(Companion c) {
        return c.patrol != null && c.patrol.walking();
    }

    static boolean remote(Companion c, Player p, Location here) {
        return c.patrol != null && c.patrol.targets(p) && here.distanceSquared(p.getLocation()) > CONTACT * CONTACT;
    }

    private static boolean fit(Companion c, Player p, boolean out) {
        var w = c.wolf;
        return c.grudge.foes.contains(p.getUniqueId()) && Reputation.activeIn(c.app, w.getWorld()) && Reputation.guard(c, p)
            && (c.sitHome != null || w.isSitting() && PlatformBridge.orderedToSit(w))
            && !c.paused && !c.restricted && !c.transferring && !c.retreating && !c.emergencyRescue
            && c.app.time >= c.recallUntil && !c.pressure.fleeing(c.app.time) && !Truce.active(c)
            && !w.isLeashed() && !w.isInsideVehicle() && w.getPassengers().isEmpty()
            && c.errand == null && c.exile == null && !c.diving.active && !c.rest.deepOwner
            && (w.getTarget() == null || w.getTarget() == p) && c.intercept == null
            && !w.isInLava() && w.getFireTicks() <= 0 && w.getHealth() >= c.maxHP() * (out ? .55 : .75) && !Rations.careful(c)
            && (out || c.escape == null && c.kite == null && !c.motion.airborne() && !w.isInWater()
                    && c.app.time >= c.patrolAfter && (c.sitHome == null || !PvpManeuvers.state(c).returning));
    }

    private static boolean within(Companion c, Location enemy, Location post, double radius) {
        return post != null && radius > 0 && post.getWorld() == enemy.getWorld()
            && post.distanceSquared(enemy) <= radius * radius
            && post.distanceSquared(c.wolf.getLocation()) <= radius * radius;
    }

    private static double radius(List<Companion> squad, List<Companion> team, Player p, double cost) {
        double health = 1, cover = 0;
        for (Companion c : team) health = Math.min(health, c.wolf.getHealth() / c.maxHP());
        for (Companion c : squad) {
            // Count only a guard who can actually hold the post during the trip.
            if (team.contains(c) || c.patrol != null || !c.wolf.isTicking()
                    || !c.grudge.foes.contains(p.getUniqueId()) || !Reputation.guard(c,p)
                    || !Reputation.ready(c) || c.paused) continue;
            Location seat = Reputation.station(c);
            if (seat != null && seat.distanceSquared(c.wolf.getLocation()) <= 8*8)
                cover = Math.max(cover, 2 * c.wolf.getHealth() / c.maxHP() - 1);
        }
        return GuardStrength.radius(team.getFirst().app.cfg.patrolRange, cost, health, cover);
    }

    private static boolean dangerAtPost(List<Companion> guards, UUID foe) {
        for (Companion c : guards) {
            Location post = Reputation.station(c);
            if (post == null) continue;
            for (UUID id : c.grudge.foes) {
                if (id.equals(foe)) continue;
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.getWorld() == post.getWorld() && post.distanceSquared(p.getLocation()) <= 40 * 40
                        && Reputation.guard(c, p)) return true;
            }
        }
        return false;
    }

    // A second team may be only a few blocks from the first. Do not
    // empty both posts or call out the rear team before the front team.
    private boolean covered(Companion c, List<Companion> squad, Player p, Location post, double distanceSq) {
        if (rests.stream().anyMatch(r -> r.applies(c, p, post))) return true;
        for (Companion m : app.pets.values()) {
            if (squad.contains(m) || !m.ownerId.equals(c.ownerId) || !m.grudge.foes.contains(p.getUniqueId())) continue;
            Location seat = Reputation.station(m);
            if (seat == null || seat.getWorld() != post.getWorld() || seat.distanceSquared(post) > SECTOR * SECTOR) continue;
            if (m.patrol != null && m.patrol.foe.equals(p.getUniqueId())) return true;
            if (seat.distanceSquared(p.getLocation()) < distanceSq && fit(m, p, false)) return true;
        }
        return false;
    }

    private void dispatch(List<Companion> squad, long now) {
        if (squad.stream().anyMatch(m -> m.patrol != null)) return;
        Set<UUID> seen = new HashSet<>();
        Player chosen = null;
        List<Companion> team = List.of();
        double nearest = Double.MAX_VALUE;
        double radius = 0;
        // Cheap exclusion before looking at equipment, even with an ideal team.
        double farthest = GuardStrength.radius(app.cfg.patrolRange, 0, 1, 1);
        for (Companion c : squad) {
            for (UUID id : c.grudge.foes) {
                if (!seen.add(id)) continue;
                Player p = Bukkit.getPlayer(id);
                if (p == null || p.getWorld() != c.wolf.getWorld() || p.isFlying() || p.isGliding()) continue;
                // Measure from the closest eligible post. A normal local
                // defence must not become a patrol for the back of a line.
                Location enemy = p.getLocation();
                Location post = squad.stream().filter(m -> m.grudge.foes.contains(id))
                    .map(Reputation::station).filter(s -> s != null && s.getWorld() == enemy.getWorld())
                    .min(Comparator.comparingDouble(s -> s.distanceSquared(enemy))).orElse(null);
                if (post == null) continue;
                double d2 = post.distanceSquared(enemy);
                boolean revenge = app.cfg.wild && app.wild.exile.raider(c.ownerId, id, now);
                // A raider who actually hurt this owner's pack takes precedence over
                // an older grudge at a comparable distance. Threats here still come first.
                double rank = revenge ? d2 * .36 : d2;
                if (d2 <= Companion.SENTRY_SIGHT_RADIUS * Companion.SENTRY_SIGHT_RADIUS || rank >= nearest
                        || d2 > farthest * farthest || !p.getWorld().getWorldBorder().isInside(enemy))
                    continue;
                if (dangerAtPost(squad, id) || covered(c, squad, p, post, d2)) continue;
                List<Companion> available = new ArrayList<>();
                for (Companion m : squad) {
                    if (fit(m, p, false) && within(m, enemy, Reputation.station(m), farthest)) available.add(m);
                }
                if (available.isEmpty()) continue;
                // A lone sentry may make a decisive trip. The last healthy
                // defender of a wounded team should stay with its pack.
                boolean wounded = squad.stream().anyMatch(
                        m -> m.grudge.foes.contains(id) && m.wolf.getHealth() < m.maxHP() * .55);
                if (available.size() == 1 && wounded) continue;
                // Prefer the guards already fighting. Leave the others at home
                // as soon as the actual dispatch can win on its own.
                available.sort(Comparator.comparing((Companion m) -> m.wolf.getTarget() != p)
                    .thenComparingDouble(m -> m.wolf.getLocation().distanceSquared(p.getLocation()))
                    .thenComparing(m -> m.wolf.getUniqueId()));
                var strength = GuardStrength.assess(available.getFirst(), p, post, 0);
                // A wild group can commit a larger team to a recently observed attacker.
                // Keep at least one able adult with badly injured packmates.
                int max = revenge ? Math.min(available.size() - (wounded ? 1 : 0), RETALIATION)
                                  : Math.min(available.size(), MAX_TEAM);
                int start = revenge ? 3 : 2;
                for (int size = Math.min(start, max); size <= max; size++) {
                    List<Companion> part = available.subList(0, size);
                    double cost = strength.cost(part);
                    if (!GuardStrength.decisive(cost, false)) continue;
                    // Never strip the post of another sentry just to extend the radius.
                    double budget = radius(squad, part, p, cost);
                    Location lead = part.getFirst().wolf.getLocation();
                    if (part.stream().anyMatch(m -> !within(m, enemy, Reputation.station(m), budget)
                            || lead.distanceSquared(m.wolf.getLocation()) > SEPARATED * SEPARATED)) break;
                    chosen = p;
                    nearest = rank;
                    radius = budget;
                    team = List.copyOf(part);
                    break;
                }
            }
        }
        if (chosen != null) parties.add(new Party(team, chosen, now, radius));
    }

    void tick(long now) {
        if (now % REVIEW == 0) rests.removeIf(r -> now >= r.until());
        if (app.cfg.patrolRange > 0 && now % REVIEW == 0) {
            Set<Squad> checked = new HashSet<>();
            for (Companion c : List.copyOf(app.pets.values())) {
                if (c.patrol != null || c.grudge.foes.isEmpty() || c.patrolAfter > now || Reputation.station(c) == null
                        || !Reputation.activeIn(app, c.wolf.getWorld()) || !c.wolf.isTicking()) continue;
                if (app.cfg.squads) {
                    var squad = Squad.of(c);
                    if (checked.add(squad)) dispatch(squad.members, now);
                } else dispatch(List.of(c), now);
            }
        }
        parties.removeIf(party -> party.step(now));
    }

    private final class Party {
        final List<Leg> legs = new ArrayList<>();
        final UUID foe;
        final long started;
        final int sent;
        long back;
        double weapon;
        long lastGain;
        double low = Double.MAX_VALUE;
        double closest = Double.MAX_VALUE;

        Location lastTarget;
        double reenter;
        long outsideSince = -1;

        Party(List<Companion> group, Player p, long now, double radius) {
            started = now;
            foe = p.getUniqueId();
            sent = group.size();
            weapon = Might.held(p).raw();
            lastTarget = p.getLocation();
            lastGain = now;
            for (Companion c : group) {
                c.patrol = new Leg(c, p, now, radius);
                legs.add(c.patrol);
            }
        }

        private boolean continueTrip(Player p, long now) {
            if (p == null || legs.size() != sent || now - started >= LIMIT || app.cfg.patrolRange == 0
                    || p.getWorld() != lastTarget.getWorld() || p.isFlying() || p.isGliding()) return false;
            Location at = p.getLocation();
            if (!p.getWorld().getWorldBorder().isInside(at)) return false;
            // A teleport away breaks the pursuit. A jump back towards our post
            // still needs a response there.
            Location origin = legs.getFirst().post;
            if (at.distanceSquared(lastTarget) > 32 * 32 && at.distanceSquared(origin) > lastTarget.distanceSquared(origin)) {
                reenter = Math.max(Companion.SENTRY_SIGHT_RADIUS, origin.distance(lastTarget));
                return false;
            }
            lastTarget = at;
            for (Leg leg : legs) {
                if (!fit(leg.c, p, true) || now - leg.progress > STUCK) return false;
            }
            // Dispatch has just evaluated this team. Keep the departure
            // radius until the next review, when the trip is under way.
            if (now == started || now % REVIEW != 0) return true;
            List<Companion> team = legs.stream().map(l -> l.c).toList();
            Companion first = team.getFirst();
            // A target healing as quickly as the team can bite is an
            // effective lure even when the initial equipment looked weak.
            // Time spent closing the last few blocks on a runner is not
            // time spent trading hits. A circle cannot renew the timer.
            double remaining = p.getHealth() + p.getAbsorptionAmount();
            double gap = team.stream().mapToDouble(c -> c.wolf.getLocation().distance(at)).min().orElseThrow();
            if (gap > 10 && closest == Double.MAX_VALUE) {
                lastGain = now;
            } else if (gap < closest - 1 && closest > 2.5) {
                lastGain = now;
                low = remaining;
                closest = gap;
            } else if (remaining < low - .5) {
                lastGain = now;
                low = remaining;
            } else if (now - lastGain >= 160 && first.sitHome != null
                    && first.sitHome.distanceSquared(p.getLocation()) > Lure.STAY * Lure.STAY) return false;
            List<Companion> squad = app.cfg.squads ? Squad.of(first).members : team;
            if (dangerAtPost(squad, foe)) return false;
            for (Companion c : team)
                if (c.wolf.getLocation().distanceSquared(first.wolf.getLocation()) > SEPARATED * SEPARATED) return false;
            weapon = Math.max(weapon, Might.held(p).raw());
            var strength = GuardStrength.assess(first, p, legs.getFirst().post, weapon);
            double cost = strength.cost(team);
            if (!GuardStrength.decisive(cost, true)) return false;
            double reach = GuardStrength.continuation(radius(squad, team, p, cost), gap);
            // A momentary gap in cover or a sidestep near the outer edge
            // need not reverse the whole team. Threat and health checks above
            // still take effect immediately.
            if (legs.stream().anyMatch(leg -> !within(leg.c, at, leg.post, reach))) {
                if (outsideSince < 0) outsideSince = now;
                return now - outsideSince < 2 * REVIEW;
            }
            outsideSince = -1;
            for (Leg leg : legs) leg.range = (int) Math.ceil(reach);
            return true;
        }

        private boolean step(long now) {
            legs.removeIf(leg -> {
                if (leg.attached()) return false;
                leg.finish(now);
                return true;
            });
            if (legs.isEmpty()) {
                app.wild.chunks.release(this);
                return true;
            }
            Player p = Bukkit.getPlayer(foe);
            if (back == 0 && !continueTrip(p, now)) {
                back = now;
                Leg first = legs.getFirst();
                // The other team at this post must not immediately repeat
                // the same uneconomic trip. Local defence stays available.
                rests.add(new StandDown(first.c.ownerId, foe, first.post, now + COOLDOWN * 2, 0));
                // After a teleport, wait for a real approach back to the
                // original distance. Forget it after one normal trip.
                if (reenter > 0)
                    rests.add(new StandDown(first.c.ownerId, foe, first.post, now + LIMIT, reenter));
                for (Leg leg : legs) leg.recall(now);
            }
            Set<Roster.Region> wanted = new LinkedHashSet<>();
            for (Leg leg : legs) {
                Companion c = leg.c;
                if (!leg.woke) {
                    if (leg.home || now - started > 10) {
                        leg.finish(now);
                        continue;
                    }
                    if ((now + c.wolf.getEntityId()) % 5 != 0) continue;
                    c.wakeFromSit(now);
                    leg.woke = !c.wolf.isSitting();
                    if (!leg.woke) continue;
                }
                Location here = c.wolf.getLocation();
                Location to = leg.home ? leg.post : p.getLocation();
                double gap = here.distance(to);
                if (leg.home && (gap <= .85 || now - back > LIMIT || now - leg.progress > STUCK)) {
                    leg.finish(now);
                    continue;
                }
                if (gap < leg.best - 1 || !leg.home && gap <= CONTACT) {
                    leg.best = gap;
                    leg.progress = now;
                }
                PlatformBridge.wake(c.wolf);
                wanted.add(WildChunks.region(here));
                if (leg.home || gap > CONTACT) {
                    leg.waypoint = to;
                    var v = to.toVector().subtract(here.toVector()).setY(0);
                    if (v.lengthSquared() > 1) {
                        v.normalize();
                        for (int stride : new int[]{6, 14, 22})
                            wanted.add(WildChunks.region(here.clone().add(v.getX() * stride, 0, v.getZ() * stride)));
                    }
                } else leg.waypoint = null;
            }
            app.wild.chunks.retain(this, wanted);
            for (var region : wanted) app.wild.chunks.hold(this, region);
            return false;
        }
    }
}
