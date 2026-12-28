package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Zombie;
import org.bukkit.util.Vector;

/** Competing orders at the boundary between the scheduler and Paper's movement goal. */
final class EntryPriorityTest {
    private int checks;
    private final WolfBehaviorTest.Stage stage;
    private final Companion c;
    private final Player owner;
    private final Mob mob;
    private final long now;

    private EntryPriorityTest() throws Exception {
        stage = new WolfBehaviorTest.Stage(2.0);
        c = stage.pet();
        owner = (Player)stage.owner.entity;
        mob = (Mob)stage.hunter(Zombie.class, 3.1, .5, stage.owner).entity;
        now = stage.game.app.time;
        c.wolf.setTarget(mob);
        c.focus = mob.getUniqueId();
        c.focusUntil = now + 12;
        c.urgent = true;
    }

    private static void set(Object subject, String field, Object value) throws Exception {
        var f = subject.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(subject, value);
    }

    private void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks++;
    }

    static void dodge(Companion pet, long at) throws Exception {
        set(pet.sidestep, "at", at);
    }

    private void denied(String why) {
        c.goal.newOrder(now);
        long before = c.nextAttack;
        int length = stage.game.trace.length();
        c.goal.checkContact(owner, now);
        check(c.nextAttack == before && stage.game.trace.length() == length, why);
    }

    private void crossing() throws Exception {
        var room = new WolfBehaviorTest.Stage(-4.0, 4.0);
        var a = room.pet();
        var b = room.pack.get(1);
        var self = (Mob)room.hunter(Zombie.class, -1.8, .5, room.wolves.get(0)).entity;
        var other = (Mob)room.hunter(Zombie.class, 1.8, .5, room.wolves.get(1)).entity;
        var hunt = new Urgency.Hunt(self, java.util.List.of(self));
        long at = a.app.time += 100;
        a.wolf.setTarget(other);
        b.wolf.setTarget(self);
        a.memory.track(self.getUniqueId(), at);
        check(!MeleeEntry.counter(a, hunt, self, 4.84, at), "let the pack cross at first");
        at = a.app.time += 24;
        check(MeleeEntry.counter(a, hunt, self, 4.84, at), "counter after a reciprocal chase stalls");
        b.wolf.setTarget(other);
        check(!MeleeEntry.counter(a, hunt, self, 4.84, at), "not a reciprocal chase");
        b.wolf.setTarget(self);
        a.nextAttack = at + 10;
        check(!MeleeEntry.counter(a, hunt, self, 4.84, at), "no early return during cooldown");
        a.nextAttack = 0;
        check(!MeleeEntry.counter(a, hunt, self, 36.01, at), "do not turn to a distant hunter");
        a.escape = room.owner.at;
        check(!MeleeEntry.counter(a, hunt, self, 4.84, at), "escape before the nearer counter");
        a.escape = null;
        a.wolf.setTarget(self);
        a.counter = true;
        check(MeleeEntry.counter(a, hunt, self, 4.84, at), "finish the turn before reconsidering the cross");
        self.setTarget((Player)room.owner.entity);
        check(!MeleeEntry.counter(a, hunt, self, 4.84, at), "a new owner threat cancels the counter");
        self.setTarget(a.wolf);
        a.memory.landed(self.getUniqueId(), at);
        check(!MeleeEntry.counter(a, hunt, self, 4.84, at), "a landed bite ends the preference");
        check(!MeleeEntry.counter(a, null, self, 4.84, at+40), "a stale hunt never qualifies");
    }

    private void priorities() throws Exception {
        c.restricted = true;
        denied("survival restriction");
        c.restricted = false;
        c.kite = c.wolf.getLocation();
        denied("make room for another wolf");
        c.kite = null;
        c.retreating = true;
        denied("retreat");
        c.retreating = false;
        c.returningToOwner = true;
        denied("regroup");
        c.returningToOwner = false;
        c.recallUntil = now + 2;
        denied("recall");
        c.recallUntil = 0;
        c.escape = c.wolf.getLocation();
        denied("danger");
        c.escape = null;
        c.transferring = true;
        denied("transfer");
        c.transferring = false;
        c.paused = true;
        denied("paused");
        c.paused = false;
        c.diving.active = true;
        denied("diving");
        c.diving.active = false;
        c.runUntil = now + 1;
        denied("owner withdrawing");
        c.runUntil = 0;
        c.sitHome = c.wolf.getLocation();
        denied("guard post");
        c.sitHome = null;
        c.focus = new UUID(17, 4);
        denied("changed focus");
        c.focus = mob.getUniqueId();
        c.focusUntil = now;
        denied("expired focus");
        c.focusUntil = now + 12;
        c.nextAttack = now + 1;
        denied("cooldown");
        c.nextAttack = now;
        c.wolf.setTarget(owner);
        denied("player");
        c.wolf.setTarget(mob);
        set(c.sidestep, "at", now);
        denied("dodging a missile");
        set(c.sidestep, "at", -1L);
        set(c.reflex, "ledAt", now);
        denied("archer evasion");
        set(c.reflex, "ledAt", -1L);
        set(c.goal.route, "destination", mob.getLocation());
        denied("active route still owns the next stride");
        check("SEARCH".equals(c.observation.sample(c).get("routeState")), "report active search");
        c.goal.route.reset();
        stage.wolf().at.setX(.8);
        denied("future contact is never enough");
        stage.wolf().at.setX(2.0);
        c.goal.reset();
        c.goal.checkContact(owner, now);
        check(c.nextAttack == now, "an invalidated goal never takes a late bite");
        c.goal.newOrder(now);
        c.goal.checkContact(owner, now);
        check(c.nextAttack == now + 18, "an eligible contact takes the regular cooldown");
        int events = stage.game.trace.length();
        c.goal.checkContact(owner, now);
        check(stage.game.trace.length() == events, "one issued order cannot bite twice");
        check(!MeleeEntry.melee((Mob)stage.hunter(Creeper.class, 7, .5, stage.owner).entity), "fuse logic");
        check(!MeleeEntry.melee((Mob)stage.hunter(Skeleton.class, 7, .5, stage.owner).entity), "skeleton logic");
    }

    private void stepping() throws Exception {
        stage.wolf().at.setX(6.2);
        check(MeleeEntry.pressing(mob, owner), "owner is directly threatened");
        check(c.needsFollow(owner, 5.7 * 5.7), "ordinary idle check at follow distance");
        c.goal.steeredAt(mob, now);
        check(!c.needsFollow(owner, 5.7 * 5.7), "purposeful spacing is not a stalled follow");
        check(c.goal.steering(now + 2) && !c.goal.steering(now + 3), "direct control expires");
        c.wolf.setTarget((Mob)stage.hunter(Zombie.class, 4.2, .5, stage.owner).entity);
        check(!c.goal.steering(now), "direct control is tied to one opponent");
        c.wolf.setTarget(mob);
        c.goal.reset();
        check(!c.goal.steering(now), "reset clears direct control");
        mob.setTarget(c.wolf);
        check(!MeleeEntry.pressing(mob, owner), "a counter is not an emergency order");
        mob.setTarget(owner);
        check(!MeleeEntry.pressing((Mob)stage.hunter(Zombie.class, 9.51, .5, stage.owner).entity, owner),
                "no distant preemption");
        check(MeleeEntry.ground(c, mob), "ordinary dry step");
        c.escape = owner.getLocation();
        check(!MeleeEntry.ground(c, mob), "an escape overrides a pending path");
        c.escape = null;
        c.recallUntil = now + 6;
        check(!MeleeEntry.ground(c, mob), "recall overrides a pending path");
        c.recallUntil = now;
        set(c.reflex, "ledAt", now);
        check(!MeleeEntry.ground(c, mob), "evasion wins over a pending path");
        c.goal.run();
        check(!c.goal.busy(), "a switching goal cannot steal the evasion stride");
        set(c.reflex, "ledAt", -1L);
        c.shoved.push(new Vector(.2, .3, 0), now);
        check(!MeleeEntry.ground(c, mob), "let knockback finish");
    }

    private void view() {
        Location pos = c.wolf.getLocation();
        Vector velocity = c.wolf.getVelocity();
        int length = stage.game.trace.length();
        c.observation.move(CombatObservation.Move.ANGLE, mob, now);
        c.observation.bite(CombatObservation.Bite.PASS, mob, now);
        c.observation.bite(CombatObservation.Bite.IMMUNE, mob, now);
        var values = c.observation.sample(c);
        check(values.get("targetAim").equals("OWNER") && values.get("targetGap").equals("1.1"),
                "actual target and distance");
        check(values.get("biteAction").equals("PASS") && values.get("entryMove").equals("ANGLE"),
                "keep handoff distinct from movement and a later wait");
        for (int i = 0; i < 5; i++) {
            check(!c.observation.detail(c).isEmpty() && c.observation.sample(c).equals(values), "stable read");
        }
        check(stage.game.trace.length() == length && c.wolf.getLocation().equals(pos)
                && c.wolf.getVelocity().equals(velocity) && c.focus.equals(mob.getUniqueId()), "read only");
        c.wolf.setTarget(owner);
        check(!c.observation.sample(c).containsKey("entryMove"), "discard observation for old target");
        c.wolf.setTarget(mob);
        c.app.time = now + 1;
        c.kite = pos;
        String prior = c.observation.detail(c);
        check(prior.contains(LocaleText.msg("거리 벌리기", "kite"))
                && prior.contains(LocaleText.msg("옆으로 접근 (1틱 전)", "ANGLE (1t ago)"))
                && prior.contains(LocaleText.msg("공격권 양보 (1틱 전)", "PASS (1t ago)")),
                "distinguish an earlier movement and handoff from the current evasive state");
        c.app.time = now + 2;
        check(c.observation.detail(c).contains(LocaleText.msg("(2틱 전)", "(2t ago)")),
                "still mark the oldest visible observation");
        c.kite = null;
        c.app.time = now + 3;
        check(!c.observation.sample(c).containsKey("biteAction") && !c.observation.sample(c).containsKey("entryMove"),
                "expire stale observations");
    }

    private void wall() {
        stage.wolf().at.setX(1.4);
        stage.block(Material.STONE, 2, 2, 64);
        stage.block(Material.STONE, 2, 2, 65);
        check(Tactics.touches(c.wolf, mob) && !c.wolf.hasLineOfSight(mob), "within range behind a wall");
        denied("cover still blocks a bite in the scheduler");
    }

    static void run() throws Exception {
        var a = new EntryPriorityTest();
        a.priorities();
        var b = new EntryPriorityTest();
        b.view();
        var wall = new EntryPriorityTest();
        wall.wall();
        var step = new EntryPriorityTest();
        step.stepping();
        step.crossing();
        System.out.println("[PASS] " + (a.checks+b.checks+wall.checks+step.checks) + " contact priority and observation checks");
    }
}
