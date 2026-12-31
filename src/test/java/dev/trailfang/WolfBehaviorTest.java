package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import com.destroystokyo.paper.entity.ai.GoalType;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.util.Vector;

/**
 * Checks the behavior changed since 3.37.0 one rule at a time: following distance and
 * speed, swimming, the leap, standing against several mobs, arrows, chases in water, narrow ways,
 * and the way round a wall.
 *
 * Uses the simulated world of CombatScenarioTest. Entities there always stand on
 * the ground, so jump arcs and real water movement need a server to verify. The arrow and
 * chase tests move the wolf by vanilla's formulas instead.
 */
public final class WolfBehaviorTest {
    private static final Pattern MOVE = Pattern.compile("^(\\d+) wolf\\d+ moveTo \\(.*\\) ([0-9.]+)$", Pattern.MULTILINE);
    private static int checks;

    /** One owner and a pack on a flat stone floor. */
    static final class Stage {
        final CombatScenarioTest game = new CombatScenarioTest(1, new TreeMap<>());
        final List<CombatScenarioTest.Actor> wolves = new ArrayList<>();
        final List<Companion> pack = new ArrayList<>();
        final CombatScenarioTest.Actor owner;

        Stage(FileConfiguration config, double... wolfX) throws Exception {
            this(config, false, wolfX);
        }

        Stage(FileConfiguration config, boolean physics, double... wolfX) throws Exception {
            this.game.physics = physics;
            CombatScenarioTest.installServer(this.game);
            TrailFang app = this.game.boot(config);
            this.owner = this.game.new Actor(Player.class, "owner", 0.5, 0.5, 20);
            this.game.app = app;
            for (double x : wolfX) {
                CombatScenarioTest.Actor wolf = this.game.new Actor(Wolf.class, "wolf", x, 0.5, 40);
                wolf.owner = this.owner.uuid;
                this.wolves.add(wolf);
                this.pack.add(this.game.recruit(app, wolf));
            }
        }

        Stage(double... wolfX) throws Exception {
            this(CombatScenarioTest.emptyConfig(), wolfX);
        }

        Companion pet() {
            return this.pack.getFirst();
        }

        CombatScenarioTest.Actor wolf() {
            return this.wolves.getFirst();
        }

        void block(Material type, int fromX, int toX, int y) {
            for (int x = fromX; x <= toX; x++) {
                for (int z = -4; z <= 4; z++) this.game.blocks.put(CombatScenarioTest.cell(x, y, z), type);
            }
        }

        CombatScenarioTest.Actor hunter(Class<? extends Mob> type, double x, double z, CombatScenarioTest.Actor prey) {
            CombatScenarioTest.Actor mob = this.game.new Actor(type, "mob", x, z, 20);
            if (type == Skeleton.class) mob.held = Material.BOW;
            mob.target = prey.entity;
            this.game.app.combat.urgency.track((Mob) mob.entity, prey.entity);
            return mob;
        }

        /** Runs the world and returns the speeds of all moves the first wolf ordered. */
        List<Double> run(int ticks, double pace) {
            int start = this.game.trace.length();
            for (int i = 0; i < ticks; i++) {
                this.game.tick(this.owner, this.pack, this.wolves, () -> { });
                for (CombatScenarioTest.Actor wolf : this.wolves) wolf.walk(pace);
            }
            List<Double> speeds = new ArrayList<>();
            Matcher moves = MOVE.matcher(this.game.trace.substring(start));
            while (moves.find()) speeds.add(Double.parseDouble(moves.group(2)));
            return speeds;
        }

        double gap() {
            return this.wolf().at.distance(this.owner.at);
        }
    }

    /** A player hits a wolf. The simulated world itself only tells CombatEvents about it. */
    static void hurt(Stage stage, CombatScenarioTest.Actor from, CombatScenarioTest.Actor wolf, DamageCause cause) {
        stage.game.damage(from, wolf, 1);
        new Pack().landed(new EntityDamageByEntityEvent(from.entity, wolf.entity, cause,
            CombatScenarioTest.proxy(DamageSource.class, (name, args) -> CombatScenarioTest.UNSET), 1));
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + message);
    }

    private static boolean all(List<Double> speeds, double wanted) {
        return !speeds.isEmpty() && speeds.stream().allMatch(s -> Math.abs(s - wanted) < 1e-6);
    }

    private static void testCalmFollow() throws Exception {
        Stage near = new Stage(7.5);
        check(near.run(60, 0.2).isEmpty(), "a calm wolf stays put 7 blocks away");

        Stage far = new Stage(9.0);
        check(all(far.run(60, 0.2), 1.0), "a calm wolf follows from 8.5 blocks at vanilla speed");
        check(far.gap() < 3.0, "and walks all the way up to its owner, now " + far.gap());

        Stage behind = new Stage(12.5);
        List<Double> speeds = behind.run(80, 0.2);
        check(speeds.getFirst() > 1.25 && speeds.contains(1.22) && speeds.getLast() == 1.0, "a wolf 12 blocks behind runs first, then walks: " + speeds);
        check(speeds.stream().sorted(java.util.Comparator.reverseOrder()).toList().equals(speeds), "and only ever slows down on the way: " + speeds);

        Stage sprint = new Stage(9.0);
        sprint.owner.sprinting = true;
        check(sprint.run(20, 0.2).stream().allMatch(s -> s >= 1.22 && s < 1.35), "a wolf runs when its owner sprints");

        Stage hidden = new Stage(6.0);
        hidden.block(Material.STONE, 3, 3, 64);
        hidden.block(Material.STONE, 3, 3, 65);
        check(!hidden.run(20, 0.2).isEmpty(), "a wolf follows from 5.5 blocks when its owner is out of sight");
        Stage hiddenNear = new Stage(4.8);
        hiddenNear.block(Material.STONE, 3, 3, 64);
        hiddenNear.block(Material.STONE, 3, 3, 65);
        check(hiddenNear.run(20, 0.2).isEmpty(), "but not from 4.3 blocks");
    }

    private static void testPressedFollow() throws Exception {
        Stage hunted = new Stage(6.0);
        hunted.hunter(Zombie.class, 0.5, 30.5, hunted.owner);
        check(all(hunted.run(10, 0.2), 1.22), "a wolf closes up from 5.5 blocks while a mob hunts its owner");

        Stage weak = new Stage(6.0);
        weak.owner.health = 5;
        check(all(weak.run(10, 0.2), 1.22), "and when its owner is badly hurt");

        Stage old = new Stage(config("settings-version", 41, "movement.follow-distance", 5.0, "movement.follow-speed", 1.22), 7.5);
        check(old.run(60, 0.2).isEmpty(), "an old config with the old defaults gets the new distance");
        Stage custom = new Stage(config("settings-version", 41, "movement.follow-distance", 6.0, "movement.follow-speed", 1.1), 7.5);
        check(all(custom.run(20, 0.2), 1.1), "an old config with its own values keeps them");
    }

    private static void testSwimming() throws Exception {
        Stage stage = new Stage(6.0);
        check(stage.pet().goal.getTypes().equals(EnumSet.of(GoalType.MOVE, GoalType.LOOK)), "following leaves JUMP to vanilla's float goal");
        stage.block(Material.WATER, -4, 12, 64);
        List<Double> speeds = stage.run(20, 0.1);
        check(all(speeds, 1.22 * 1.2), "a wolf swims after its swimming owner from 5.5 blocks at catch-up speed: " + speeds);

        // Bukkit's setRotation suppresses the vanilla turn toward the next path point.
        Stage turning = new Stage(9.0);
        turning.block(Material.WATER, -4, 12, 64);
        turning.run(3, 0.1);
        check(turning.wolf().entity instanceof Wolf wolf && wolf.isInWater() && wolf.getPathfinder().hasPath(), "a wolf swims along a path");
        int from = turning.game.trace.length();
        turning.wolf().velocity = new Vector(0.3, 0.0, 0.0);
        turning.pet().motion.safety(true);
        check(!turning.game.trace.substring(from).contains("setRotation"), "a swimming wolf on a path is never turned back to its momentum");
    }

    private static void waterControl() throws Exception {
        Vector struck = new Vector(.2,.21,-.33), stream = new Vector(3,0,4);
        Vector carried = Motion.counterCurrent(struck, stream);
        check(struck.equals(new Vector(.2,.21,-.33)) && stream.equals(new Vector(3,0,4)),
                "counter-current leaves velocity and direction inputs intact");
        check(carried.distance(new Vector(.2-.014*.98*.6,.21,-.33-.014*.98*.8))<1e-9,
                "only the water impulse is cancelled after a hit");
        check(Motion.counterCurrent(struck,new Vector()).equals(struck), "no change in still water");
        check(Motion.counterCurrent(struck,new Vector(.002,0,0)).equals(struck), "ignore a cancelling pair of flows");
        check(Motion.counterCurrent(struck,new Vector(0,-1,0)).distance(
                new Vector(.2,.21+.014*.98,-.33))<1e-9, "falling current leaves horizontal momentum alone");
        for (boolean deep : new boolean[]{false,true}) {
            Stage stage = new Stage(CombatScenarioTest.emptyConfig(),deep,6.5);
            var actor = stage.wolf();
            var motion = stage.pet().motion;
            var efficiency = actor.attribute("water_movement_efficiency");
            var land = actor.attribute("movement_speed");
            var resistance = actor.attribute("knockback_resistance");
            var external = new org.bukkit.attribute.AttributeModifier(new org.bukkit.NamespacedKey("probe","extra"),
                .03,org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER);
            efficiency.addTransientModifier(external);
            stage.block(Material.WATER,5,7,64);
            for(int i=0;i<12;i++)motion.water();
            check(efficiency.getModifiers().size()==2 && efficiency.getModifiers().contains(external),
                    "a transient stroke does not stack or replace an unrelated effect");
            double water=efficiency.getModifiers().stream().filter(v->!external.equals(v))
                    .mapToDouble(org.bukkit.attribute.AttributeModifier::getAmount).sum();
            double grip=deep?water*.5:water;
            double perSecond=20*(.02+.28*grip)*.3/(.2+.254*grip);
            // The unrelated .03 already fills part of the grip.
            double alone=water/(1-.03);
            check(Math.abs(alone-Pace.efficiency(!deep,0))<1e-9, "other grip is topped up, not added to");
            grip=deep?alone*.5:alone;
            perSecond=20*(.02+.28*grip)*.3/(.2+.254*grip);
            check(Math.abs(perSecond-2)<.01, "both wading and floating target two blocks per second");
            check(land.getModifiers().isEmpty() && resistance.getModifiers().isEmpty(),
                    "no movement speed or knockback attribute boost");
            efficiency.removeModifier(Motion.STROKE);
            stage.game.app.time = 20;
            motion.water();
            check(efficiency.getModifiers().size()==2, "cleanup reconciles at the next swimming check");
            actor.at.setX(10.5);
            motion.water();
            check(efficiency.getModifiers().size()==1 && efficiency.getModifiers().contains(external),
                    "only our modifier is removed on shore");
            actor.at.setX(6.5);
            motion.water();
            motion.reset();
            check(efficiency.getModifiers().size()==1 && efficiency.getModifiers().contains(external),
                    "detach clears a stroke even underwater");
        }
    }

    /** Each level of Depth Strider must stay faster than the one below it. */
    private static void fins() {
        double before = 0;
        for (int level = 0; level <= 3; level++) {
            double worn = level / 3.0, total = worn + Pace.efficiency(false, worn);
            check(total <= 1 + 1e-9 && total > before + .1, "Depth Strider " + level + " is faster than the level below");
            before = total;
        }
    }

    /** The ground bonus belongs to guards and fights only, and leaves with them. */
    private static void combatStride() throws Exception {
        Stage stage = new Stage(CombatScenarioTest.emptyConfig(), true, 10.5);
        CombatScenarioTest.Actor actor = stage.wolf();
        var speed = actor.attribute("movement_speed");
        var motion = stage.pet().motion;
        actor.target = null;
        stage.pet().sitHome = null;
        motion.stride();
        check(speed.getModifiers().isEmpty(), "an idle wolf keeps vanilla speed");
        stage.pet().sitHome = actor.at.clone();
        motion.stride();
        check(speed.getModifiers().size() == 1 && Math.abs(speed.getModifiers().iterator().next().getAmount() - Pace.BONUS) < 1e-9,
                "a guard on its feet gets the bonus");
        motion.stride();
        check(speed.getModifiers().size() == 1, "the bonus does not stack");
        stage.block(Material.WATER, 5, 7, 64);
        actor.at.setX(6.5);
        motion.stride();
        check(speed.getModifiers().isEmpty(), "no ground bonus in the water");
        actor.at.setX(10.5);
        motion.stride();
        check(speed.getModifiers().size() == 1, "back on shore");
        motion.reset();
        check(speed.getModifiers().isEmpty(), "detach removes the bonus");
    }

    private static boolean leaps(Stage stage, CombatScenarioTest.Actor target) {
        Leap leap = new Leap();
        for (int i = 0; i < 120; i++) {
            if (leap.start(stage.pet(), target.entity, stage.game.app.time + i)) return true;
        }
        return false;
    }

    private static void testLeap() throws Exception {
        Vector v = Leap.velocity(new Vector(0.1, 0.0, 0.0), 3.0, 0.0);
        check(Math.abs(v.getX() - 0.42) < 1e-9 && v.getY() == 0.4 && v.getZ() == 0.0, "vanilla leap velocity: " + v);

        int rolls = 0;
        for (int i = 0; i < 3000; i++) if (Leap.roll(i * 2L, 7)) rolls++;
        check(rolls > 850 && rolls < 1150, "about one roll in three succeeds: " + rolls);

        Stage stage = new Stage(3.5);
        CombatScenarioTest.Actor zombie = stage.hunter(Zombie.class, 6.5, 0.5, stage.owner);
        check(leaps(stage, zombie), "a wolf leaps at a zombie 3 blocks away");
        check(stage.wolf().velocity.getY() == 0.4 && stage.wolf().velocity.getX() > 0.35, "and takes off towards it");

        zombie.at.setX(5.0);
        check(!leaps(stage, zombie), "no leap from 1.5 blocks");
        zombie.at.setX(8.0);
        check(!leaps(stage, zombie), "no leap from 4.5 blocks");
        zombie.at.setX(6.5);
        stage.pet().nextAttack = stage.game.app.time + 1000;
        check(!leaps(stage, zombie), "no leap before the bite is ready");
        stage.pet().nextAttack = 0;
        stage.pet().retreating = true;
        check(!leaps(stage, zombie), "no leap while retreating");
        stage.pet().retreating = false;

        for (Material bad : List.of(Material.LAVA, Material.WATER, Material.CACTUS)) {
            Stage risky = new Stage(3.5);
            CombatScenarioTest.Actor prey = risky.hunter(Zombie.class, 6.5, 0.5, risky.owner);
            risky.block(bad, 5, 5, bad == Material.CACTUS ? 64 : 63);
            check(!leaps(risky, prey), "no leap across " + bad);
        }
        Stage pit = new Stage(3.5);
        CombatScenarioTest.Actor beyond = pit.hunter(Zombie.class, 6.5, 0.5, pit.owner);
        for (int y = 63; y > 55; y--) pit.block(Material.AIR, 5, 5, y);
        check(!leaps(pit, beyond), "no leap across a pit");
    }

    private static void modestLeap() throws Exception {
        Stage s = new Stage(3.5);
        var mob = s.hunter(Zombie.class, 6.5, .5, s.owner);
        s.wolf().health = 30;
        check(!leaps(s,mob), "no flourish while wounded");
        s.wolf().health = 40;
        mob.held = Material.IRON_SPEAR;
        check(!leaps(s,mob), "no flourish into a spear");
        mob.held = Material.AIR;
        mob.target = s.wolf().entity;
        check(!leaps(s,mob), "no flourish towards a hunter");
        mob.target = s.owner.entity;
        var other = s.hunter(Zombie.class, 7, 2.5, s.owner);
        check(!leaps(s,mob), "keep a dodge available against a pair");
        other.dead = true;
        for (int y=63; y>=57; y--) s.game.blocks.put(CombatScenarioTest.cell(5,y,1), Material.AIR);
        check(!leaps(s,mob), "keep a dry shoulder beside the leap");
        s.game.blocks.put(CombatScenarioTest.cell(5,63,1), Material.STONE);
        check(leaps(s,mob), "an isolated healthy wolf still has the vanilla leap");
    }

    private static void quietFollow() throws Exception {
        Stage s = new Stage(1.5);
        var c = s.pet();
        check(Decision.resting(c), "a free wolf beside its owner is at rest");
        c.rest.spot = s.wolf().at.clone().add(3,0,0);
        check(Decision.resting(c) && !RoutePilot.eligible(c,false), "a stroll cannot start a gap route");
        check(!c.motion.launch(s.wolf().at, new Crossing.Plan(c.rest.spot,12),false),
            "an old launch order cannot overrule a new rest spot");
        c.escape = s.owner.at;
        check(!Decision.resting(c), "leave a threatened rest spot immediately");
        c.escape = c.rest.spot = null;
        s.owner.at.setX(17.5);
        check(FollowPace.leapDetour(c,false) == FollowPace.LEAP_DETOUR, "ordinary follow detour");
        check(FollowPace.leapDetour(c,true) == 0, "no extra delay in pursuit");
        c.calledUntil = c.app.time+10;
        check(FollowPace.leapDetour(c,false) == 0, "no cost on a direct call");
        c.calledUntil = 0;
        s.hunter(Zombie.class, 17.2, 1, s.owner);
        check(FollowPace.leapDetour(c,false) == 0, "no cost while the owner is being hunted");
    }

    private static void quietCreeper() throws Exception {
        Stage s = new Stage(2.5,4.5);
        var c = s.pet();
        var owner = (Player)s.owner.entity;
        var mob = s.game.new Actor(Creeper.class, "bomb", 7.5,.5,20);
        var bomb = (Creeper)mob.entity;
        mob.target = s.wolves.getLast().entity;
        c.app.combat.assign(owner,s.pack,true);
        check(c.guardDuty && !s.pack.getLast().guardDuty, "send the unmarked wolf");
        check(c.app.combat.rescue.sweep(c) && c.intercept == bomb, "approach an unlit creeper hunting a packmate");
        c.app.time++;
        c.app.combat.assign(owner,s.pack,true);
        check(c.app.combat.rescue.sweep(c), "renew the same task after leaving the free list");
        mob.target = c.wolf;
        check(!c.app.combat.rescue.sweep(c), "yield immediately on a target switch");
        mob.target = null;
        mob.fuse = 1;
        check(!c.app.combat.rescue.sweep(c), "leave an active fuse to rescue or evasion");
        mob.fuse = 0;
        check(CreeperRescue.inPatrol(bomb,49,10,20) && !CreeperRescue.inPatrol(bomb,49,4,20),
            "respect the configured range on a quiet patrol");
        check(CreeperRescue.leaveRoom(true,false,81,4,9,20), "let a distant charged fuse go out");
        check(!CreeperRescue.leaveRoom(true,false,81,4,9,9), "aid an owner at lethal risk");
        check(!CreeperRescue.leaveRoom(true,true,81,4,9,20), "a forced ignition cannot cool down");
        check(!CreeperRescue.leaveRoom(true,false,64,4,9,20), "do not relax in the inner blast zone");
        check(!CreeperRescue.leaveRoom(true,false,81,1,9,20), "keep an immediate shove available");
        Location seat = owner.getLocation();
        Location enemy = seat.clone().add(8,0,0);
        for (int side : new int[] {-1,1}) {
            Location bait = seat.clone().add(-1,0,side);
            Vector flank = CreeperFlight.flank(bait, enemy, seat);
            check(flank != null && flank.getZ()*side > 0 && flank.getY()==0, "stay on the same flank");
            Vector turn = CreeperFlight.tangent(flank, 9, -side, 3.85);
            check(turn.getZ()*side > 0 && CreeperFlight.clear(bait, bait.clone().add(turn), enemy,3.85),
                "safe segment to the side");
            Vector close = CreeperFlight.tangent(new Vector(3,0,side), 4, 0, 3.85);
            check(close.getZ()*side > 0 && close.getX() <= .01, "slide sideways at the edge");
            check(CreeperFlight.tangent(new Vector(2,0,side), 3, 0, 3.85) == null, "flee a close pursuer");
            check(!CreeperFlight.clear(bait, enemy.clone().add(5,0,-side),enemy,4.25), "the middle of a step can cross the hazard");
        }
        check(CreeperFlight.flank(seat,enemy.clone().add(0,4,0),seat)==null, "no blind turn on another floor");
        check(CreeperFlight.flank(seat,seat,seat)==null, "no arbitrary flank with the owner inside the bomb");
        check(CreeperFlight.cooling(1,16,15,30), "charged fuse losing time, enough space to reassess");
        check(!CreeperFlight.cooling(1,17,16,30) && !CreeperFlight.cooling(2,16,15,30)
            && !CreeperFlight.cooling(1,15,15,30) && !CreeperFlight.cooling(1,14,15,30)
            && !CreeperFlight.cooling(1,1,0,30), "no braking on a live, unknown or expired countdown");
        mob.target=owner;
        check(!CreeperFlight.inBlast(bomb,owner,54), "allow reassessment outside the normal blast");
        mob.target=c.wolf;
        check(CreeperFlight.inBlast(bomb,owner,54), "keep fleeing when still targeted");
        check(PostRecall.far(seat,seat.clone().add(96,0,0),96), "include the post return boundary");
        check(!PostRecall.far(seat,seat.clone().add(95.9,0,0),96), "do not fetch a near guard");
        check(!PostRecall.far(seat,seat.clone().add(500,0,0),0), "post recall can be disabled");
        check(GuardStrength.returns(null,enemy,seat,false)==1, "no extra lives assumed away from home");
        Location remote = seat.clone().add(150,0,0);
        check(GuardStrength.returns(remote,remote,seat,false)==2, "respawn beside the remote fight");
        check(GuardStrength.returns(seat,remote,seat,false)==2, "respawn beside the post");
        check(GuardStrength.returns(remote.clone().add(64,0,0),remote,seat,false)==1.5, "another fight within 64 blocks");
        check(GuardStrength.returns(remote.clone().add(80,0,0),remote,seat,false)==1, "no near respawn");
        check(GuardStrength.returns(null,remote,seat,true)==3, "account for a demonstrated quick return");
    }

    private static void testNoLeapInPvp() throws Exception {
        Stage stage = new Stage(3.5, 9.5);
        CombatScenarioTest.Actor zombie = stage.hunter(Zombie.class, 6.5, 0.5, stage.owner);
        CombatScenarioTest.Actor foe = stage.game.new Actor(Player.class, "foe", 6.5, 3.5, 20);
        check(!leaps(stage, foe), "a wolf never leaps at a player");
        check(leaps(stage, zombie), "a player who is no enemy does not matter");
        stage.pack.get(1).makeHostile(foe.uuid);
        check(!leaps(stage, zombie), "no leap at a mob while a packmate has an enemy player nearby");
        stage.pet().makeHostile(foe.uuid);
        check(!leaps(stage, zombie), "nor while the wolf itself has one");
        foe.at.setX(200);
        check(leaps(stage, zombie), "leaps are back once that player is far away");
    }

    private static boolean leaves(Stage stage) {
        Urgency.Hunt hunt = stage.game.app.combat.urgency.hunt((Wolf) stage.wolf().entity);
        return new Odds().leave(stage.pet(), hunt);
    }

    private static void testOdds() throws Exception {
        List<Odds.Foe> pair = List.of(new Odds.Foe(3.0, 5.0), new Odds.Foe(3.0, 5.0));
        check(Math.abs(Odds.incoming(pair) - 2 * Odds.LANDED * 3.0) < 1e-9, "two hunters hit twice as often as one");
        List<Odds.Foe> crowd = new ArrayList<>();
        for (int i = 0; i < 20; i++) crowd.add(new Odds.Foe(3.0, 5.0));
        check(Math.abs(Odds.incoming(crowd) - Odds.WINDOW * 3.0) < 1e-9, "damage immunity caps a crowd");
        check(Math.abs(Odds.loss(pair, 2.0) * 2 - Odds.loss(pair, 1.0)) < 1e-9, "a second wolf halves the damage taken");
        check(Odds.leave(false, 11, 10) && !Odds.leave(false, 9, 10) && Odds.leave(true, 9, 10) && !Odds.leave(true, 7, 10), "a wolf that left returns only when clearly better off");

        Stage alone = new Stage(3.5);
        alone.hunter(Zombie.class, 6.5, 0.5, alone.wolf());
        check(!leaves(alone), "a lone ordinary hunter still uses the health threshold");
        alone.hunter(Zombie.class, 6.5, 1.5, alone.wolf());
        check(!leaves(alone), "a healthy wolf stands against two zombies");
        alone.wolf().health = 20;
        check(leaves(alone), "a wolf at half health does not");
        alone.wolf().health = 40;
        alone.hunter(Zombie.class, 6.5, 2.5, alone.wolf());
        check(leaves(alone), "a lone wolf without armor leaves three zombies");

        Stage pack = new Stage(3.5, 4.5, 2.5);
        for (int i = 0; i < 3; i++) pack.hunter(Zombie.class, 6.5, 0.5 + i, pack.wolf());
        check(!leaves(pack), "three wolves stand against three zombies");
        pack.wolves.get(1).at.setX(80);
        pack.wolves.get(2).at.setX(80);
        check(leaves(pack), "packmates far away do not count");

        Stage weak = new Stage(3.5);
        for (int i = 0; i < 4; i++) weak.hunter(Zombie.class, 6.5, 0.5 + i, weak.wolf()).health = 3;
        check(!leaves(weak), "four almost dead zombies are no reason to leave");
    }

    /** One arrow in flight, moved like vanilla's. */
    private static final class Shot {
        final Vector at;
        final Vector v;
        final AbstractArrow entity;
        int age;
        boolean gone;

        Shot(Stage stage, CombatScenarioTest.Actor shooter, Location from, Location to) {
            this.at = from.toVector();
            double ticks = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ()) / 3.0;
            this.v = to.toVector().subtract(this.at).multiply(1.0 / ticks);
            this.v.setY(this.v.getY() + 0.025 * ticks);
            UUID id = UUID.randomUUID();
            this.entity = CombatScenarioTest.proxy(AbstractArrow.class, (name, args) -> switch (name) {
                case "getUniqueId" -> id;
                case "getShooter" -> shooter.entity;
                case "getTicksLived" -> this.age;
                case "isValid" -> !this.gone;
                case "getLocation" -> this.at.toLocation(stage.game.world);
                case "getVelocity" -> this.v.clone();
                default -> CombatScenarioTest.UNSET;
            });
            stage.game.loose.put(this.entity, this.at.toLocation(stage.game.world));
        }

        /** Flies one tick and returns whether it hit the wolf. */
        boolean fly(Stage stage, Location wolf) {
            double margin = 0.3 + Math.clamp((this.age - 2) / 20.0, 0.0, 0.3);
            boolean hit = false;
            for (int i = 0; i <= 12; i++) {
                Vector p = this.at.clone().add(this.v.clone().multiply(i / 12.0)).subtract(wolf.toVector());
                hit |= Math.abs(p.getX()) < margin && Math.abs(p.getZ()) < margin && p.getY() > 0.3 - margin && p.getY() < 0.55 + margin;
            }
            this.at.add(this.v);
            this.v.multiply(0.99).setY(this.v.getY() - 0.05);
            this.age++;
            this.gone = hit || this.at.getY() < 64;
            if (this.gone) stage.game.loose.remove(this.entity);
            else stage.game.loose.put(this.entity, this.at.toLocation(stage.game.world));
            return hit;
        }
    }

    /** A wolf with vanilla movement against one archer who can only shoot. */
    private static final class Duel {
        final Stage stage;
        final CombatScenarioTest.Actor archer;
        final List<Shot> shots = new ArrayList<>();
        boolean shooting = true;
        /** Whether arrows hurt and push the wolf. */
        boolean hurts;
        double lead;
        int fired;
        int hits;

        Duel(FileConfiguration config, double distance) throws Exception {
            this.stage = new Stage(config, true, 2.5);
            this.archer = this.stage.game.new Actor(Player.class, "archer", 2.5 + distance, 0.5, 20);
            this.archer.held = Material.BOW;
            this.archer.at.setYaw(90);
            this.stage.pet().makeHostile(this.archer.uuid);
            this.stage.wolf().target = this.archer.entity;
        }

        Duel(double distance) throws Exception {
            this(CombatScenarioTest.emptyConfig(), distance);
        }

        Location eye() {
            return this.archer.at.clone().add(0, 1.53, 0);
        }

        /** Shoots at the wolf, or with a lead of 1 at the place where it will be if it keeps running. */
        void shoot(double lead) {
            CombatScenarioTest.Actor wolf = this.stage.wolf();
            Location to = wolf.at.clone().add(0, 0.42, 0);
            this.shots.add(new Shot(this.stage, this.archer, this.eye(), to.add(wolf.velocity.clone().multiply(lead * this.gap() / 3.0 / 0.546))));
            this.fired++;
        }

        /** One tick: the plugin, the wolf, the arrows, then the archer. */
        void tick() {
            CombatScenarioTest.Actor wolf = this.stage.wolf();
            wolf.target = this.archer.entity;
            this.stage.game.tick(this.stage.owner, this.stage.pack, this.stage.wolves, () -> { });
            wolf.glide(0);
            for (Shot shot : this.shots) if (shot.fly(this.stage, wolf.at)) {
                this.hits++;
                if (this.hurts) {
                    hurt(this.stage, this.archer, wolf, DamageCause.PROJECTILE);
                    wolf.velocity = shot.v.clone().setY(0).normalize().multiply(0.4);
                }
            }
            this.shots.removeIf(shot -> shot.gone);
            this.archer.at.setYaw((float) Math.toDegrees(Math.atan2(this.archer.at.getX() - wolf.at.getX(), wolf.at.getZ() - this.archer.at.getZ())));
            if (this.shooting && ++this.archer.draw == 21) {
                this.shoot(this.lead);
                this.archer.draw = -4;
            }
        }

        double gap() {
            return this.stage.wolf().at.distance(this.archer.at);
        }

        boolean leads() {
            return this.stage.pet().reflex.leads(this.stage.game.app.time);
        }
    }

    /** Ticks an arrow has flown when the wolf starts to dodge it, or -1. The archer never draws in sight. */
    private static int reaction(Duel duel) {
        duel.shooting = false;
        for (int i = 0; i < 4; i++) duel.tick();
        duel.shoot(1);
        Shot shot = duel.shots.getFirst();
        for (int i = 0; i < 12 && !shot.gone; i++) {
            int age = shot.age;
            duel.tick();
            if (duel.leads()) return age;
        }
        return -1;
    }

    private static void testArrowReaction() throws Exception {
        check(reaction(new Duel(20)) == Reflex.DELAY && Reflex.DELAY == 1, "a wolf dodges one tick after the shot");

        Duel behind = new Duel(20);
        behind.stage.wolf().at.setYaw(90);
        check(reaction(behind) == Reflex.DELAY, "also when it looks away");
        Duel unseen = new Duel(20);
        unseen.archer.invisible = true;
        check(reaction(unseen) == Reflex.DELAY, "also when the shooter is invisible");
        Duel wall = new Duel(20);
        wall.stage.block(Material.STONE, 20, 20, 64);
        check(!((Wolf) wall.stage.wolf().entity).hasLineOfSight(wall.archer.entity), "the wall hides the shooter");
        check(reaction(wall) == Reflex.DELAY, "also when a wall hides the shooter");

        check(Reflex.perceived(Long.MAX_VALUE) == Long.MAX_VALUE && Reflex.perceived(0) == Long.MAX_VALUE && Reflex.perceived(1) == 0, "other maneuvers use the same delay");
        for (String mode : List.of("off", "vanilla")) {
            check(reaction(new Duel(config("settings-version", 42, "combat.arrow-dodge-mode", mode), 20)) == -1, "the aware dodge is off in mode " + mode);
        }

        Vector wolf = new Vector(0, 64, 0), still = new Vector(), level = new Vector(-3, 0.1, 0);
        check(Reflex.clearance(new Vector(9, 64.5, 0), level, wolf, 0.85, still, still, 0.16) < 0.2, "an arrow at a standing wolf hits");
        check(Reflex.clearance(new Vector(9, 64.5, 2), level, wolf, 0.85, still, still, 0.16) > 1.9, "an arrow two blocks aside misses");
        check(Reflex.clearance(new Vector(9, 69, 0), level, wolf, 0.85, still, still, 0.16) > 9, "an arrow overhead misses");

        for (int version : new int[] {41, 45, 46}) {
            Settings old = new Settings(config("settings-version", version, "combat.arrow-dodge-mode", "instant"));
            check(old.arrowDodgeMode == Settings.ArrowDodgeMode.AWARE, "the removed dash becomes aware, version " + version);
            check(old.problems.size() == 1, "and the file is told that it is gone");
        }
        check(new Settings(config("settings-version", 47, "combat.attack-interval-ticks", 20)).attackTicks == 18, "the old default bites a little more often");
        check(new Settings(config("settings-version", 48, "combat.attack-interval-ticks", 20)).attackTicks == 20, "somebody may still choose the vanilla interval");
        check(new Settings(config("settings-version", 45, "combat.attack-interval-ticks", 30)).attackTicks == 30, "a slower bite stays");
        check(new Settings(config("settings-version", 46, "combat.attack-interval-ticks", 3)).attackTicks == 10, "nothing bites faster than a player can be hurt");
        check(new Settings(config("settings-version", 47, "movement.combat-speed-bonus", 0.15)).combatSpeed == 0.22, "the old default speed grows");
        check(new Settings(config("settings-version", 47, "movement.combat-speed-bonus", 0.1)).combatSpeed == 0.1, "a speed somebody chose stays");
        check(Math.abs(Tactics.meleeReach(0.6, 0.6) - 1.9) < 1e-9, "a bite reaches a player from 1.9 blocks");
        check(new Settings(config("settings-version", 46, "combat.max-chase-distance", 22)).chaseLimit == 32, "the old default limit for monsters grows");
        check(new Settings(config("settings-version", 46, "combat.max-chase-distance", 18)).chaseLimit == 18, "a limit somebody chose stays");
        check(new Settings(CombatScenarioTest.emptyConfig()).playerChase == 64, "players are pursued for 64 blocks");
        check(new Settings(config("settings-version", 47, "combat.player-chase-distance", 500)).playerChase == 96, "and never without end");
        check(PursuitPolicy.range(false) == 64 && PursuitPolicy.range(true) == 96, "one pursuit limit, near the opponent or not");
        check(Settings.ArrowDodgeMode.OFF == new Settings(config("settings-version", 41, "combat.arrow-dodge-mode", "off")).arrowDodgeMode, "off stays off");
    }

    /** Whether the wolf runs across the line of aim within the first ticks of a draw. */
    private static boolean weaves(Duel duel) {
        // Exercise actual travel across the aim line. Velocity at the
        // end of a tick has already been multiplied by ground friction.
        double before = duel.stage.wolf().at.getZ();
        for (int i = 0; i < 15; i++) {
            duel.tick();
            if (duel.leads() && Math.abs(duel.stage.wolf().at.getZ()-before) > .70) return true;
        }
        return false;
    }

    private static void testWeave() throws Exception {
        check(weaves(new Duel(18)), "a wolf runs sideways while an enemy draws a bow");
        Duel behind = new Duel(18);
        behind.stage.wolf().at.setYaw(90);
        check(weaves(behind), "also when it looks away");
        Duel unseen = new Duel(18);
        unseen.archer.invisible = true;
        check(weaves(unseen), "also when the archer is invisible");
        Duel walled = new Duel(18);
        walled.stage.block(Material.STONE, 12, 12, 64);
        for (int i = 0; i < 12; i++) {
            walled.tick();
            check(!walled.leads(), "but the way around comes first while a wall stops every arrow");
        }
        Duel idle = new Duel(18);
        idle.shooting = false;
        check(!weaves(idle), "holding a bow is no reason to weave");

        check(Reflex.ticksToShot((Player) idle.archer.entity) == -1, "nor is it a threat");
        idle.archer.draw = 5;
        check(Reflex.ticksToShot((Player) idle.archer.entity) == 15, "a bow needs 20 ticks for a full draw");
        idle.archer.held = Material.TRIDENT;
        check(Reflex.ticksToShot((Player) idle.archer.entity) == 5, "a trident 10");
        idle.archer.held = Material.GOLDEN_APPLE;
        check(Reflex.ticksToShot((Player) idle.archer.entity) == -1, "eating is no draw");

        Duel near = new Duel(6);
        for (int i = 0; i < 13; i++) near.tick();
        check(near.gap() < 4.2 && Math.abs(near.stage.wolf().at.getZ() - 0.5) < 0.6, "a wolf that can bite before the shot runs straight in, now " + near.gap());

        int fired = 0, hits = 0, slowest = 0;
        for (int i = 0; i < 40; i++) {
            Duel duel = new Duel(12 + i % 4 * 4);
            duel.lead = i / 4 % 2;
            int t = 0;
            while (duel.gap() > 3.2 && t++ < 400) duel.tick();
            fired += duel.fired;
            hits += duel.hits;
            slowest = Math.max(slowest, t);
            check(!duel.stage.game.trace.toString().contains(" teleport "), "a weaving wolf is not called back to its owner");
        }
        System.out.println("Weaving at an archer from 12 to 24 blocks: " + hits + " of " + fired + " arrows hit, slowest approach " + slowest + " ticks");
        check(fired >= 80 && hits * 10 <= fired, "at most one arrow in ten hits: " + hits + "/" + fired);
        check(slowest <= 220, "and the wolf still arrives: " + slowest);

        Duel pit = new Duel(18);
        for (int y = 63; y > 50; y--) for (int x = 10; x <= 13; x++) for (int z = -40; z <= 40; z++) pit.stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.AIR);
        int plain = 0;
        for (int i = 0; i < 200; i++) {
            pit.tick();
            if (!pit.leads() && pit.archer.draw >= 0) plain++;
        }
        check(plain >= 20, "a wolf that gets no closer lets the route planner try: " + plain);
    }

    /** The closest a wolf gets to an enemy who swims a rectangle, 20 blocks away at first. */
    private static double chase(int depthStrider) throws Exception {
        Stage stage = new Stage(CombatScenarioTest.emptyConfig(), true, 2.5);
        for (int x = -30; x <= 50; x++) for (int z = -30; z <= 40; z++) for (int y = 58; y <= 63; y++) {
            stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.WATER);
        }
        stage.owner.at.setY(62.6);
        stage.wolf().at.setY(63.4);
        var gear = Pack.state(stage.pet()).gear;
        gear.depth = depthStrider;
        var next = WolfGear.class.getDeclaredField("next");
        next.setAccessible(true);
        next.setLong(gear, Long.MAX_VALUE);
        CombatScenarioTest.Actor foe = stage.game.new Actor(Player.class, "swimmer", 22.5, 0.5, 20);
        foe.at.setY(62.6);
        stage.pet().makeHostile(foe.uuid);
        double least = 99;
        int strokes = 0;
        for (int t = 0; t < 400; t++) {
            stage.wolf().target = foe.entity;
            int leg = t / 50 % 4;
            foe.at.add(leg == 0 ? 0.16 : leg == 2 ? -0.16 : 0, 0, leg == 1 ? 0.16 : leg == 3 ? -0.16 : 0);
            stage.game.tick(stage.owner, stage.pack, stage.wolves, () -> { });
            stage.wolf().glide(depthStrider);
            least = Math.min(least, stage.wolf().at.distance(foe.at));
            strokes += Pack.state(stage.pet()).swimmer.swimming(stage.game.app.time) ? 1 : 0;
        }
        if (depthStrider > 0) {
            // A long fight at close range must not count as a hopeless chase.
            foe.at.add(-20, 0, 0);
            for (int t = 0; t < 4; t++) stage.game.tick(stage.owner, stage.pack, stage.wolves, () -> { });
            check(Pack.state(stage.pet()).swimmer.swimming(stage.game.app.time), "the wolf follows again when the swimmer gets away");
        }
        // Without it a wolf still lunges at an enemy who swims past within a block of its reach.
        check(depthStrider > 0 ? strokes > 200 : strokes <= 40, "only Depth Strider allows a chase through open water: " + strokes);
        check(depthStrider == 0 || !stage.game.trace.toString().contains(" teleport "), "a swimming wolf is not called back to its owner");
        return least;
    }

    private static void testWaterChase() throws Exception {
        double fast = chase(3);
        check(fast < 1.7, "a wolf with Depth Strider catches a swimmer who starts 20 blocks away, closest " + fast);
        chase(0);
    }

    /** Whether the wounded pack goes on fighting a man who cuts the owner down in deep water. */
    private static void testLastStand() throws Exception {
        Stage stage = new Stage(CombatScenarioTest.emptyConfig(), true, 2.5, 4.5);
        for (int x = -10; x <= 20; x++) for (int z = -10; z <= 10; z++) for (int y = 58; y <= 63; y++) {
            stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.WATER);
        }
        stage.owner.at.setY(62.6);
        for (var wolf : stage.wolves) wolf.at.setY(63.4);
        CombatScenarioTest.Actor foe = stage.game.new Actor(Player.class, "raider", 6.5, 0.5, 20);
        foe.at.setY(62.6);
        for (Companion c : stage.pack) c.makeHostile(foe.uuid);
        for (var wolf : stage.wolves) wolf.target = foe.entity;
        Companion c = stage.pack.getFirst();
        long now = stage.game.app.time;
        check(!LastStand.holds(c), "a swimmer who has struck nobody is no reason to stay");
        Pack.state(c).enemies.computeIfAbsent(foe.uuid, id -> new Pack.History()).ownerHit = now;
        check(LastStand.holds(c) && !LastStand.finish(c, (Player) foe.entity), "two wolves in the water hold together in front of the owner");
        stage.wolves.get(1).target = null;
        check(!LastStand.holds(c), "a wolf alone may still save itself");
        foe.health = 5;
        check(LastStand.holds(c) && LastStand.finish(c, (Player) foe.entity), "it gives its life for the last bites");
        stage.owner.at.setY(64);
        for (int x = -10; x <= 1; x++) for (int z = -10; z <= 10; z++) for (int y = 58; y <= 63; y++) {
            stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.STONE);
        }
        check(!LastStand.holds(c), "an owner on dry land needs no last stand");
    }

    enum Way { OPEN, HALL, TUNNEL, BRIDGE, CAUSEWAY }

    /** An enemy or the owner on a straight way one block wide, from x = 5 eastward. */
    static final class Lane {
        final Stage stage;
        CombatScenarioTest.Actor walker;
        /** Bites by any wolf, ticks with a wolf in reach, ticks in which a wolf stood inside the walker. */
        int bites, close, overlap;
        /** Whether the walker uses its sword, how often it hit, and when it last swung. */
        boolean fights;
        int hits, swung;
        double farthest;

        Lane(Way way, double... wolfX) throws Exception {
            this.stage = new Stage(CombatScenarioTest.emptyConfig(), true, wolfX);
            this.walker = this.stage.owner;
            if (way == Way.HALL || way == Way.TUNNEL) {
                this.fill(Material.STONE, 64, 67, -3, -1);
                this.fill(Material.STONE, 64, 67, 1, 3);
                if (way == Way.TUNNEL) this.fill(Material.STONE, 66, 67, 0, 0);
            } else if (way != Way.OPEN) {
                Material side = way == Way.BRIDGE ? Material.AIR : Material.WATER;
                this.fill(side, way == Way.BRIDGE ? 40 : 58, 63, -12, -1);
                this.fill(side, way == Way.BRIDGE ? 40 : 58, 63, 1, 12);
            }
        }

        private void fill(Material type, int fromY, int toY, int fromZ, int toZ) {
            for (int x = 5; x <= 60; x++) for (int y = fromY; y <= toY; y++) for (int z = fromZ; z <= toZ; z++) {
                this.stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), type);
            }
        }

        void wall(int x, int z) {
            for (int y = 64; y <= 67; y++) this.stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.STONE);
        }

        Lane enemy(double x, double z) {
            this.stage.owner.at.set(-1.5, 64, 0.5);
            this.walker = this.stage.game.new Actor(Player.class, "enemy", x, z, 20);
            this.walker.held = Material.IRON_SWORD;
            for (Companion wolf : this.stage.pack) wolf.makeHostile(this.walker.uuid);
            return this;
        }

        /** One tick at this place. The walker looks along the given yaw. */
        void step(double x, double z, double yaw) {
            boolean wet = this.stage.game.blocks.get(CombatScenarioTest.cell((int) Math.floor(x), 63, (int) Math.floor(z))) == Material.WATER;
            this.walker.at.set(x, wet ? 62.6 : 64, z);
            this.walker.at.setYaw((float) yaw);
            boolean fight = this.walker != this.stage.owner;
            // Somebody who looks at a wolf looks down on it. The sword only threatens what is in view.
            CombatScenarioTest.Actor nearest = this.nearest();
            double gap = nearest.at.distance(this.walker.at);
            this.walker.at.setPitch(fight ? (float) Math.toDegrees(Math.atan2(1.2, gap)) : 0);
            if (this.fights && gap < 3.3 && ++this.swung >= 13) {
                this.swung = 0;
                this.hits++;
                hurt(this.stage, this.walker, nearest, DamageCause.ENTITY_ATTACK);
                Vector push = nearest.at.toVector().subtract(this.walker.at.toVector()).setY(0);
                if (push.lengthSquared() > 0.01) nearest.velocity = push.normalize().multiply(0.4);
            }
            if (fight) for (CombatScenarioTest.Actor wolf : this.stage.wolves) wolf.target = this.walker.entity;
            int mark = this.stage.game.trace.length();
            this.stage.game.tick(this.stage.owner, this.stage.pack, this.stage.wolves, () -> { });
            this.bites += this.stage.game.trace.substring(mark).split(" attack ", -1).length - 1;
            double least = 99;
            for (CombatScenarioTest.Actor wolf : this.stage.wolves) {
                wolf.glide(0);
                least = Math.min(least, wolf.at.distance(this.walker.at));
            }
            this.close += least < 2.5 ? 1 : 0;
            this.overlap += least < 0.6 ? 1 : 0;
            this.farthest = Math.max(this.farthest, this.stage.wolf().at.distance(this.walker.at));
        }

        CombatScenarioTest.Actor nearest() {
            CombatScenarioTest.Actor best = this.stage.wolf();
            for (CombatScenarioTest.Actor wolf : this.stage.wolves) {
                if (wolf.at.distanceSquared(this.walker.at) < best.at.distanceSquared(this.walker.at)) best = wolf;
            }
            return best;
        }

        boolean recalled() {
            return this.stage.game.trace.toString().contains(" teleport ");
        }
    }

    static final double EAST = -90, WEST = 90;

    private static void testSentryAlarm() throws Exception {
        Lane lane = new Lane(Way.BRIDGE, 2.5, 1.2, -.1).enemy(26.5, .5);
        Companion front = lane.stage.pet();
        Companion rear = lane.stage.pack.getLast();
        var player = (Player) lane.walker.entity;
        for (Companion member : lane.stage.pack) member.sitHome = member.wolf.getLocation();
        check(front.sentryThreat() == player, "the first guard sees its own enemy at twenty-four blocks");
        check(rear.sentryThreat() == null, "a lone distant grudge does not wake the rear guard");
        lane.stage.wolf().target = player;
        check(rear.sentryThreat() == player, "a neighbouring sentry need not get hit to raise the alarm");
        check(rear.wolf.getTarget() == null, "checking the alarm does not assign a target");
        lane.stage.wolf().at.setX(2.1);
        check(rear.sentryThreat() == null, "the alarm cannot propagate along a line of sentries");
        lane.stage.wolf().at.setX(2.5);
        Location post = front.sitHome;
        front.sitHome = post.clone().add(0, 0, 9);
        check(rear.sentryThreat() == null, "distant posts act independently");
        front.sitHome = null;
        check(rear.sentryThreat() == null, "a passing escort is not a sentry");
        front.sitHome = post;
        CombatScenarioTest game = lane.stage.game;
        var visitor = game.new Actor(Wolf.class, "visitor", -.1, .5, 40);
        visitor.owner = game.new Actor(Player.class, "other", 1.5, 4.5, 20).uuid;
        Companion differentOwner = game.recruit(game.app, visitor);
        differentOwner.sitHome = visitor.at.clone();
        differentOwner.makeHostile(player.getUniqueId());
        check(differentOwner.sentryThreat() == null, "another owner cannot trigger this alarm");
        rear.grudge.foes.remove(player.getUniqueId());
        check(rear.sentryThreat() == null && !rear.grudge.foes.contains(player.getUniqueId()),
                "a neutral wolf never inherits another wolf's grudge");
        rear.makeHostile(player.getUniqueId());
        lane.wall(8, 0);
        check(rear.sentryThreat() == null, "the extended alarm requires sight of the enemy");
    }

    private static void testNarrowChase() throws Exception {
        for (Way way : Way.values()) for (int size : new int[]{1, 3}) {
            double[] start = size == 1 ? new double[]{2.5} : new double[]{2.5, 1.2, -0.1};
            String where = way + " with " + size + " wolves";

            Lane flight = new Lane(way, start).enemy(8.5, 0.5);
            // Faster than a sprinting player and slower than one who jumps while sprinting.
            for (int t = 0; t < 90; t++) flight.step(8.5 + 0.32 * t, 0.5, EAST);
            double pursuitGap = flight.nearest().at.distance(flight.walker.at);
            check(flight.bites==0 && pursuitGap>6 && pursuitGap<10.5,
                    "a wolf cannot overtake a faster runner on a straight path: " + where + ", gap " + pursuitGap);
            for (int t = 0; t < 125; t++) flight.step(8.5+0.32*89, 0.5, EAST);
            check(!flight.recalled(), "no wolf is called back while it chases: " + where);
            check(flight.close > 60 && flight.bites >= 3, "catch up promptly once the faster walker stops: " + where + ", " + flight.close + " ticks, " + flight.bites + " bites");

            Lane guard = new Lane(way, start).enemy(14.5, 0.5);
            int first = -1;
            for (int t = 0; t < 200; t++) {
                guard.step(14.5, 0.5, WEST);
                if (first < 0 && guard.bites > 0) first = t;
            }
            boolean singleFile = way != Way.OPEN;
            if (singleFile) {
                double d = guard.nearest().at.distance(guard.walker.at);
                // A pack may test a sword that never swings with one quick bite.
                check(guard.bites <= (size > 1 ? 1 : 0) && d >= 3.3 && d < 6, "watch the sword from outside reach: " + where + ", gap " + d + ", " + guard.bites + " bites");
            } else {
                check(first >= 0 && first < 110, "close on open ground: " + where + ", first bite " + first);
            }
            check(!guard.recalled(), "a wolf that waits its turn is not called back: " + where);

            Lane duel = new Lane(way, start).enemy(14.5, 0.5);
            duel.fights = true;
            for (int t = 0; t < 400; t++) duel.step(14.5, 0.5, WEST);
            if (singleFile) {
                // One dash of a pack may trade a bite for a hit. It must not go on.
                check(duel.hits == 0 && duel.close == 0 || size > 1 && duel.hits <= 1 && duel.bites >= duel.hits,
                        "do not feed a sword in a single file: " + where + ", " + duel.bites + " bites, " + duel.hits + " hits");
                duel.fights = false;
                for (int t = 0; t < 110; t++) duel.step(Math.min(18, 14.5 + .18*t), .5, EAST);
                check(duel.bites >= 1, "take the opening when the guard turns away: " + where);
            } else {
                check(duel.bites >= 4 && duel.hits > 0, "a sword only delays the pack: " + where + ", " + duel.bites + " bites, " + duel.hits + " hits");
            }
            check(!duel.recalled(), "a wolf that was hit fights on: " + where);
        }
    }

    private static void testWaterRefuge() throws Exception {
        for (Way way : new Way[]{Way.OPEN, Way.CAUSEWAY}) {
            Lane still = new Lane(way, 2.5).enemy(14.5, 2.7);
            for (int x = 12; x <= 17; x++) for (int y = 58; y <= 63; y++) for (int z = 1; z <= 6; z++) {
                still.stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.WATER);
            }
            int first = -1;
            for (int t = 0; t < 260; t++) {
                still.step(14.5, 3.7, WEST);
                if (first < 0 && still.bites > 0) first = t;
            }
            check(first > 40, "a wolf without Depth Strider waits on the bank first: " + way + ", first bite " + first);
            check(first < 200, "but water is no safe place to stay: " + way + ", first bite " + first);
            check(!still.recalled(), "it is not called back meanwhile: " + way);
        }

        // Between the causeway and the water beside it, and never long in one place.
        // How often the wolf arrives between two crossings swings widely with the beat, so the beats count together.
        int[] beats = {30, 35, 40, 45, 50, 60, 70, 80};
        for (int size : new int[]{1, 3}) {
        int close = 0, bites = 0;
        for (int beat : beats) {
            Lane hopper = new Lane(Way.CAUSEWAY, size == 1 ? new double[]{2.5} : new double[]{2.5, 1.2, -0.1}).enemy(14.5, 0.5);
            for (int t = 0; t < 560; t++) {
                double part = Math.min(1, t % beat / 8.0);
                hopper.step(14.5, 0.5 + 2.2 * (t < beat ? 0 : t / beat % 2 == 1 ? part : 1 - part), WEST);
            }
            String where = "every " + beat + " ticks, " + size + " wolves";
            check(!hopper.recalled(), "changing between the way and the water does not send the pack home: " + where);
            close += hopper.close;
            bites += hopper.bites;
            if (beat != 40 && beat != 70) continue;
            int before = hopper.bites;
            // The wolf can come ashore on either side of the crossing.
            // Turn away from the actual approach, then keep that heading.
            double look = hopper.nearest().at.getX()<14.5 ? EAST : WEST;
            // Allow a 120-tick swim back to the dry side and five cooldowns.
            for (int t = 0; t < 220; t++) hopper.step(14.5, .5, look);
            check(hopper.bites >= before + 5 && !hopper.recalled(), "recover and attack on land: " + where + ", " + hopper.close + " ticks, " + hopper.bites + " bites");
        }
        check(close > 120 * beats.length && bites >= 6 * beats.length,
            "intercept a moving target in water: " + size + " wolves, " + close + " close, " + bites + " bites");
        }

        // An enemy that swims on is faster. The wolf must not end up alone in the water.
        Lane crossing = new Lane(Way.OPEN, 2.5).enemy(10.5, 0.5);
        for (int x = 14; x <= 24; x++) for (int y = 58; y <= 63; y++) for (int z = -12; z <= 12; z++) {
            crossing.stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.WATER);
        }
        int wet = 0;
        for (int t = 0; t < 300; t++) {
            double p = 0.16 * t % 20;
            double x = 11.5 + (p < 10 ? p : 20 - p);
            crossing.step(x, 0.5, p < 10 ? EAST : WEST);
            wet += crossing.stage.wolf().in(Material.WATER) ? 1 : 0;
        }
        check(wet == 0, "a wolf without Depth Strider does not swim after a faster swimmer, " + wet + " ticks in water");
    }

    private static void testNarrowFollow() throws Exception {
        for (Way way : Way.values()) {
            int[] overlap = new int[2];
            for (int look = 0; look < 2; look++) {
                Lane walk = new Lane(way, 2.5, 1.2, -0.1);
                for (int t = 0; t < 480; t++) {
                    double p = 0.216 * t % 68;
                    boolean out = p < 34;
                    walk.step(6.5 + (out ? p : 68 - p), 0.5, out == (look == 0) ? EAST : WEST);
                }
                check(!walk.recalled(), "wolves that follow on foot are not teleported: " + way);
                check(walk.farthest < 11, "they keep up: " + way + ", farthest " + walk.farthest);
                overlap[look] = walk.overlap;
            }
            check(overlap[1] <= overlap[0] + 5, "an owner that looks back while walking is not in their way: " + way + ", " + overlap[0] + " and " + overlap[1]);
        }
    }

    /** A wall across the straight line, closed towards the walker, with a way round at one end. */
    private static Lane pocket(boolean fight) throws Exception {
        Lane lane = new Lane(Way.OPEN, 2.5);
        if (fight) lane.enemy(24.5, 0.5);
        for (int z = -7; z <= 7; z++) lane.wall(13, z);
        for (int x = 6; x < 13; x++) {
            lane.wall(x, -7);
            lane.wall(x, 7);
        }
        return lane;
    }

    private static void testWayRound() throws Exception {
        for (boolean fight : new boolean[]{false, true}) {
            Lane lane = pocket(fight);
            int near = -1;
            for (int t = 0; t < 260 && near < 0; t++) {
                lane.step(24.5, 0.5, WEST);
                if (lane.stage.wolf().at.distance(lane.walker.at) < 4) near = t;
            }
            String who = fight ? "an enemy" : "its owner";
            check(!lane.recalled(), "a wolf that can walk round a wall to " + who + " is not teleported");
            check(near >= 0, "a wolf goes round a dead end to " + who + ", now at " + lane.stage.wolf().at);
        }
    }

    /** Keep space on an exposed strip, then close together when the guard turns. */
    private static void testRush() throws Exception {
        for (Way way : new Way[]{Way.HALL, Way.TUNNEL, Way.BRIDGE, Way.CAUSEWAY}) {
            Lane lane = new Lane(way, 2.5, 1.2, -0.1).enemy(14.5, 0.5);
            lane.fights = true;
            int together = 0;
            for (int t = 0; t < 120; t++) lane.step(14.5, 0.5, WEST);
            int traded = lane.hits;
            check(traded <= 1 && lane.bites >= traded, "the waiting pack stays safe but for one dash: " + way + ", " + lane.bites + " bites, " + traded + " hits");
            lane.fights = false;
            for (int t = 0; t < 400; t++) {
                lane.step(14.5, 0.5, EAST);
                long near = lane.stage.wolves.stream().filter(wolf -> wolf.at.distance(lane.walker.at) < 3.2).count();
                if (near >= 2) together++;
            }
            check(together > 200, "wolves do not wait for each other on a narrow way: " + way + ", together for " + together + " ticks");
            check(lane.bites > lane.hits && lane.bites >= 12, "use the opening together: " + way + ", " + lane.bites + " bites, " + lane.hits + " hits");
            lane.fights = true;
            for (int t = 0; t < 60; t++) lane.step(14.5, .5, WEST);
            int hits = lane.hits, close = lane.close;
            check(hits - traded <= 2, "leave the file before three consecutive hits: " + way + ", " + (hits - traded));
            for (int t = 0; t < 120; t++) lane.step(14.5, .5, WEST);
            double gap = lane.nearest().at.distance(lane.walker.at);
            check(lane.hits == hits && lane.close == close && gap >= 3.3 && gap < 6,
                    "clear the sword again when the guard faces the pack: " + way + ", gap " + gap);
            int before = lane.bites;
            lane.fights = false;
            for (int t = 0; t < 90; t++) lane.step(14.5, .5, EAST);
            check(lane.bites > before, "take the next opening after a withdrawal: " + way);
            check(!lane.recalled(), "the pack returns to guard on foot: " + way);
        }
    }

    /** The owner looks at an enemy that hits from this far away and then keeps its distance. */
    private static int firstBite(Way way, double gap) throws Exception {
        Lane lane = new Lane(way, 2.5).enemy(gap - 1.5, 0.5);
        lane.stage.owner.at.setYaw((float) EAST);
        for (int t = 0; t < 200; t++) {
            lane.step(gap - 1.5, 0.5, WEST);
            if (t % 12 == 8) lane.stage.game.damage(lane.walker, lane.stage.owner, 3);
            if (lane.bites > 0) return t;
        }
        return 999;
    }

    private static void testPursuitAfterHit() throws Exception {
        for (Way way : new Way[]{Way.OPEN, Way.BRIDGE}) {
            int first = firstBite(way, 17);
            check(first < 130, "a wolf goes after whoever hits its owner from afar: " + way + ", first bite " + first);
        }
    }

    /** Whether three hits it had no answer to make a wolf keep its distance. */
    private static boolean beaten(DamageCause cause) throws Exception {
        Lane lane = new Lane(Way.OPEN, 2.5).enemy(14.5, 0.5);
        for (int t = 0; t < 12; t++) {
            lane.step(14.5, 0.5, WEST);
            if (t % 4 == 2) hurt(lane.stage, lane.walker, lane.stage.wolf(), cause);
        }
        return Pack.state(lane.stage.pet()).enemy(lane.walker.uuid).disengage.beaten(lane.stage.game.app.time);
    }

    private static void testBeaten() throws Exception {
        check(beaten(DamageCause.ENTITY_ATTACK), "a wolf keeps its distance after three hits with a sword");
        check(!beaten(DamageCause.PROJECTILE), "but not after three arrows, which hit it there as well");
    }

    private static void testHeavyPursuer() throws Exception {
        Stage bridge = new Stage(3.5);
        var c = bridge.pet();
        var enemy = bridge.hunter(Zombie.class, 6.5, .5, bridge.wolf());
        enemy.width = 1.95;
        enemy.health = 100;
        enemy.attributes.put("attack_damage", CombatScenarioTest.proxy(org.bukkit.attribute.AttributeInstance.class,
                (method, args) -> method.equals("getValue") ? 12.0 : CombatScenarioTest.UNSET));
        var hunt = c.app.combat.urgency.hunt(c.wolf);
        Location at = c.wolf.getLocation();
        check(!EdgeEscape.exposed(at, true), "ordinary ground is not an edge");
        for (int y = 63; y >= 57; y--) bridge.block(Material.AIR, 4, 4, y);
        check(EdgeEscape.exposed(at, true) && !EdgeEscape.exposed(at, false), "ledge, not a vertical launch");
        check(!c.odds.leave(c, hunt), "do not abandon the first exchange");
        c.memory.landed(enemy.uuid, c.app.time);
        check(c.odds.leave(c, hunt) && c.odds.pursuedBy(enemy.uuid), "withdraw after drawing a heavy hunter");
        check(!c.odds.pursuedBy(bridge.owner.uuid), "the escape belongs only to this hunter");
        enemy.target = bridge.owner.entity;
        check(!c.odds.leave(c, hunt) && !c.odds.pursuedBy(enemy.uuid), "do not use a stale target");
        enemy.target = c.wolf;
        enemy.health = 2;
        check(!c.odds.leave(c, hunt), "finish an enemy that is nearly beaten");
        enemy.health = 100;
        c.app.time += 61;
        check(!c.odds.leave(c, hunt), "the bite record expired");
        c.danger = enemy.uuid;
        c.dangerUntil = c.app.time + 80;
        check(c.odds.leave(c, hunt), "a recent attack also counts");
        bridge.block(Material.STONE, 4, 4, 63);
        check(!c.odds.leave(c, hunt), "recover on a wide safe floor without waiting for the next damage estimate");
        bridge.block(Material.LAVA, 4, 4, 63);
        check(c.odds.leave(c, hunt), "shallow lava is dangerous too");
        c.sitHome = at;
        check(!c.odds.leave(c, hunt), "guard duties do not use the escort diversion");
        c.sitHome = null;
        enemy.width = .6;
        check(!c.odds.leave(c, hunt), "ordinary opponents keep their original rule");
        Location owner = at.clone().add(0, 0, 4);
        check(EdgeEscape.across(at, at.clone().add(0, 0, 7), owner), "do not draw a pursuer across the owner");
        check(!EdgeEscape.across(at, at.clone().subtract(0, 0, 7), owner), "prefer the other arm of a junction");
        check(!EdgeEscape.across(at, at.clone().add(0, 0, 7), owner.clone().add(0, 4, 0)), "different deck");
        check(EdgeEscape.deadEnd(at.clone().subtract(3, 0, 0), at), "lava beyond a retreat point");
        check(!EdgeEscape.deadEnd(at.clone().add(3, 0, 0), at), "clear space beyond the other exit");
    }

    private static void testEdgeOfBridge() throws Exception {
        Lane bridge = new Lane(Way.BRIDGE, 2.5);
        Companion pet = bridge.stage.pet();
        World world = bridge.stage.game.world;
        for (double z : new double[]{-0.2, 1.2}) {
            Location middle = NarrowLane.middle(pet, new Location(world, 12.3, 64, z));
            check(middle != null && middle.getX() == 12.3 && middle.getZ() == 0.5, "a wolf on the edge of a bridge steps back to its middle: " + middle);
        }
        check(NarrowLane.middle(pet, new Location(world, 12.3, 64, 0.8)) == null, "one that stands on the bridge does not");
        check(NarrowLane.middle(pet, new Location(world, 12.3, 64, 1.5)) == null, "nor does one that falls");
        check(NarrowLane.middle(pet, new Location(world, 2.3, 64, 1.2)) == null, "nor one on open ground");
    }

    /** A wall four blocks high, one block thick, with ground on its east side only. */
    private static void testWayDown() throws Exception {
        Stage stage = new Stage(-1.5);
        World world = stage.game.world;
        for (int z = -4; z <= 4; z++) {
            for (int y = 64; y <= 67; y++) stage.game.blocks.put(CombatScenarioTest.cell(8, y, z), Material.STONE);
            for (int x = 5; x <= 7; x++) for (int y = 40; y <= 63; y++) stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.AIR);
        }
        var top = new WayDown.Spot(8, 68, 0, null, 0, 0, 0);
        List<WayDown.Spot> ways = WayDown.around(world, top, WayDown.DROP);
        check(ways.stream().anyMatch(s -> s.x() == 9 && s.y() == 64 && s.z() == 0 && s.fall() == 1), "a wolf sees the ground four blocks below: " + ways);
        check(ways.stream().noneMatch(s -> s.x() == 7), "and never the void on the other side");
        check(!WayDown.roomy(world, 8, 68, 0) && WayDown.roomy(world, 11, 64, 0), "a wall top is no place to rest, open ground is");
        check(WayDown.around(world, top, 2).stream().noneMatch(s -> s.y() == 64), "nor a drop beyond the limit");

        check(!WayDown.notch(new Location(world, 8.5, 68, 0.5)), "a plain wall top is not a notch");
        stage.game.blocks.put(CombatScenarioTest.cell(8, 68, 1), Material.STONE);
        check(WayDown.notch(new Location(world, 8.5, 68, 0.5)), "one with a block across the way is");
        check(!WayDown.notch(new Location(world, 14.5, 64, 0.5)), "open ground is not");
        check(WayDown.around(world, top, WayDown.DROP).stream().anyMatch(s -> s.z() == 1 && s.y() == 69), "a single block can be jumped");
        stage.game.blocks.put(CombatScenarioTest.cell(8, 69, 1), Material.STONE);
        check(WayDown.around(world, top, WayDown.DROP).stream().noneMatch(s -> s.x() == 8 && s.z() == 1), "two blocks cannot");
        stage.game.blocks.put(CombatScenarioTest.cell(9, 63, 0), Material.LAVA);
        check(WayDown.around(world, top, WayDown.DROP).stream().noneMatch(s -> s.x() == 9 && s.z() == 0), "nobody drops into lava");
        // A pocket has no open side, and something in one of them to hop over.
        var cell = new Location(world, 12.5, 64, 4.5);
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}}) stage.game.blocks.put(CombatScenarioTest.cell(12 + d[0], 64, 4 + d[1]), Material.STONE);
        check(!WayDown.pocket(cell), "one open side is a way out");
        check(WayDown.damage(3) == 0 && WayDown.damage(5) == 2, "the fall costs what vanilla takes");
    }

    private static Shoal.Mate swimmer(double x, double z, boolean ready, boolean wet) {
        return new Shoal.Mate(UUID.randomUUID(), x, z, Math.hypot(x, z), 0, ready, wet);
    }

    /** When a pack goes for an enemy who swims. */
    private static void testShoal() {
        Vector still = new Vector(), back = new Vector(-0.1, 0, 0);
        var right = swimmer(3.5, 0, true, true);
        var left = swimmer(-3.5, 0, true, true);
        check(!Shoal.together(List.of(right), still), "one swimmer never goes in alone");
        check(Shoal.together(List.of(right, left), still), "two from opposite sides do");
        check(!Shoal.together(List.of(right, swimmer(3.6, 0.8, true, true)), still), "two in one view do not");
        check(Shoal.together(List.of(right, swimmer(3.6, 0.8, true, true), swimmer(3.6, -0.8, true, true)), still), "three do anyway");
        check(!Shoal.together(List.of(right, swimmer(-3.5, 0, true, false)), still), "a wolf on the bank can wait");
        check(!Shoal.together(List.of(right, swimmer(-3.5, 0, false, true)), still), "one that cannot bite yet does not count");
        check(!Shoal.together(List.of(right, left), back), "nor one he backs away from");
        check(Shoal.outpaces(right, back) && !Shoal.outpaces(left, back), "he leaves one behind and meets the other");
        check(Shoal.facing(0, 2, new Vector(0, 0, 1)) == 1 && Shoal.facing(2, 0, new Vector(0, 0, 1)) == 0, "straight ahead is one");
    }

    /** The simulated world has no wider search, so this only covers when one is asked for. */
    private static void testInsist() throws Exception {
        Lane lane = new Lane(Way.CAUSEWAY, 2.5);
        Companion pet = lane.stage.pet();
        TrailFang app = lane.stage.game.app;
        Location end = new Location(lane.stage.game.world, 12.5, 64, 0.5);
        PathResult path = ((Wolf) lane.stage.wolf().entity).getPathfinder().findPath(end);
        check(path != null && path.canReachFinalPoint(), "the causeway can be walked");
        app.time += 5;
        check(pet.far.insist(pet, path, end) == path && app.reserveWidePath(), "a path that arrives needs no wide search");
        app.time += 5;
        check(pet.far.insist(pet, null, end) == null && !app.reserveWidePath(), "one that stops short gets one");
        app.time += 5;
        check(pet.far.insist(pet, null, end) == null && app.reserveWidePath(), "but not again at once");
    }

    /** How far a wolf runs sideways in front of a fully drawn bow. */
    private static double sideways(double gap, boolean struck) throws Exception {
        double most = 0;
        for (int i = 0; i < 5; i++) {
            Duel duel = new Duel(gap);
            if (struck) hurt(duel.stage, duel.archer, duel.stage.wolf(), DamageCause.PROJECTILE);
            duel.shooting = false;
            duel.archer.draw = 20;
            for (int t = 0; t < 8 && duel.gap() > 3.5; t++) {
                duel.tick();
                if (duel.leads()) most = Math.max(most, Math.abs(duel.stage.wolf().at.getZ() - 0.5));
            }
        }
        return most;
    }

    private static void testCharge() throws Exception {
        check(sideways(6.4, false) < 0.3, "a wolf six blocks from an archer runs straight in");
        for (double gap : new double[]{7.5, 9.5}) {
            check(sideways(gap, false) > 0.8, "farther away it weaves first, from " + gap + " blocks");
            check(sideways(gap, true) < 0.3, "until an arrow hits it, from " + gap + " blocks");
        }
        check(sideways(14, true) > 0.8, "from 14 blocks it always weaves");
    }

    private static void testUnreachableTarget() throws Exception {
        Lane lane = new Lane(Way.OPEN, 2.5).enemy(24.5, 0.5);
        for (int z = -6; z <= 6; z++) for (int x : new int[]{18, 31}) lane.wall(x, z);
        for (int x = 18; x <= 31; x++) for (int z : new int[]{-6, 6}) lane.wall(x, z);
        double nearest = 99;
        for (int t = 0; t < 120; t++) {
            lane.step(24.5, 0.5, WEST);
            nearest = Math.min(nearest, lane.stage.wolf().at.distance(lane.walker.at));
        }
        check(nearest < 14, "a wolf still approaches an enemy it cannot reach, nearest " + nearest);

        FarRoute route = lane.stage.pet().far;
        Location here = lane.stage.wolf().at, there = lane.walker.at;
        check(!route.keep(lane.stage.wolf().entity instanceof Wolf wolf ? wolf.getPathfinder() : null, here, there, lane.stage.game.app.time, false),
            "there is no wide route to follow when none was found");
        check(lane.stage.game.app.reserveWidePath() && !lane.stage.game.app.reserveWidePath(), "one wide search at a time for all wolves");
    }

    private static TerrainMap map(Lane lane, double x, double z) {
        TerrainMap map = TerrainMap.from(new Location(lane.stage.wolf().at.getWorld(), x, 64, z), 0);
        while (!map.finished()) map.grow(500);
        return map;
    }

    private static List<Location> way(TerrainMap map, double x, double z) {
        return map.route(new Location(map.world, x, 64, z));
    }

    private static void testTerrainMap() throws Exception {
        Lane open = new Lane(Way.OPEN, 2.5);
        List<Location> plain = way(map(open, 20.5, 0.5), 0.5, 0.5);
        check(plain.size() == 21 && plain.getFirst().getX() == 0.5 && plain.getLast().getX() == 20.5, "straight over open ground, " + plain.size());

        // A pit from z = 0 up: the straight way runs along its edge at z = -1.
        Lane pit = new Lane(Way.OPEN, 2.5);
        for (int x = 5; x <= 15; x++) for (int z = 0; z <= 6; z++) for (int y = 56; y <= 63; y++) {
            pit.stage.game.blocks.put(CombatScenarioTest.cell(x, y, z), Material.AIR);
        }
        TerrainMap safe = map(pit, 20.5, -0.5);
        List<Location> round = way(safe, 0.5, -0.5);
        check(!round.isEmpty() && safe.risks(round, 0, round.size()) == 0, "the way keeps off the edge of a pit");
        check(round.size() <= 23, "without a long detour, " + round.size());
        List<Location> edge = new ArrayList<>();
        for (int x = 0; x <= 20; x++) edge.add(new Location(safe.world, x + 0.5, 64, -0.5));
        check(safe.risks(edge, 0, edge.size()) == 11 && TerrainMap.dangerous(edge), "the straight way is dangerous");
        check(!TerrainMap.dangerous(round) && !TerrainMap.dangerous(plain), "the others are not");

        Lane lava = new Lane(Way.OPEN, 2.5);
        for (int x = 8; x <= 12; x++) for (int z = -4; z <= 4; z++) lava.stage.game.blocks.put(CombatScenarioTest.cell(x, 63, z), Material.LAVA);
        List<Location> dry = way(map(lava, 20.5, 0.5), 0.5, 0.5);
        check(!dry.isEmpty() && dry.stream().noneMatch(l -> l.getX() > 7 && l.getX() < 14 && Math.abs(l.getZ() - 0.5) < 5.5), "and a wide berth around lava");

        Lane fenced = new Lane(Way.OPEN, 2.5);
        for (int z = -8; z <= 8; z++) fenced.stage.game.blocks.put(CombatScenarioTest.cell(10, 64, z), Material.OAK_FENCE);
        List<Location> fence = way(map(fenced, 20.5, 0.5), 0.5, 0.5);
        check(!fence.isEmpty() && fence.stream().anyMatch(l -> Math.abs(l.getZ() - 0.5) > 8), "a fence is no step");

        Lane step = new Lane(Way.OPEN, 2.5);
        for (int z = -60; z <= 60; z++) step.stage.game.blocks.put(CombatScenarioTest.cell(10, 64, z), Material.STONE);
        List<Location> over = way(map(step, 20.5, 0.5), 0.5, 0.5);
        check(over.size() == 21 && over.get(10).getY() == 65, "a single block is climbed");
        for (int z = -60; z <= 60; z++) step.stage.game.blocks.put(CombatScenarioTest.cell(10, 65, z), Material.STONE);
        check(way(map(step, 20.5, 0.5), 0.5, 0.5).isEmpty(), "two are not");
    }

    private static void testSharedMap() throws Exception {
        Lane lane = pocket(false);
        TerrainMaps maps = new TerrainMaps();
        World world = lane.stage.wolf().at.getWorld();
        Location first = new Location(world, 9.5, 64, 0.5), second = new Location(world, 3.5, 64, 5.5), end = new Location(world, 24.5, 64, 0.5);
        check(maps.route(first, end, 0) == null, "no map before anyone asks");
        maps.ask(first, end, 0);
        maps.ask(second, end.clone().add(2, 0, 0), 1);
        check(maps.size() == 1, "wolves with the same target share one map");
        int ready = 0;
        for (int t = 1; t <= 40 && ready == 0; t++) {
            maps.tick(t);
            if (maps.route(first, end, t) != null && maps.route(second, end, t) != null) ready = t;
        }
        check(ready > 1 && ready < 30, "it grows over several ticks, ready after " + ready);
        TerrainMaps.Way way = maps.route(first, end, ready);
        check(way.map().cells() <= ready * 250, "by a fixed number of cells per tick");
        check(way.steps().stream().noneMatch(l -> l.getBlockX() == 13 && Math.abs(l.getZ() - 0.5) < 8), "and leads round the wall");
        check(maps.route(first, end.clone().add(9, 0, 0), ready) == null, "it does not serve a target far from its own");
        maps.refuse(end, ready);
        maps.ask(first, end, ready + 1);
        check(maps.size() == 0, "a map vanilla cannot follow is not made again at once");
        maps.ask(first, end, ready + 101);
        maps.tick(ready + 102);
        check(maps.size() == 1, "but later");
        maps.tick(ready + 200);
        check(maps.size() == 0, "and an unused map is dropped");

        Lane live = new Lane(Way.OPEN, 2.5);
        for (int z = -22; z <= 22; z++) live.wall(13, z);
        boolean used = false;
        for (int t = 0; t < 260; t++) {
            live.step(24.5, 0.5, WEST);
            used |= live.stage.game.app.terrain.size() > 0;
        }
        check(used, "a wolf facing a long way round asks for a map");
        check(!live.recalled() && live.stage.wolf().at.distance(live.walker.at) < 6, "and reaches its owner, now at " + live.stage.wolf().at);
    }

    private static FileConfiguration config(Object... pairs) {
        FileConfiguration config = CombatScenarioTest.emptyConfig();
        for (int i = 0; i < pairs.length; i += 2) config.set((String) pairs[i], pairs[i + 1]);
        return config;
    }

    private static void learnedFootwork() {
        java.util.Set<Integer> states=new java.util.HashSet<>();
        for(int band=0;band<4;band++)for(double forward:new double[]{0,-.15,.15})
            for(double strafe:new double[]{0,.2})for(double cross:new double[]{0,.8})
                for(boolean hurt:new boolean[]{false,true}) {
                    int state=RushPolicy.context(band,cross,forward,strafe,hurt);
                    states.add(state);
                    check(state==RushPolicy.context(band,-cross,forward,-strafe,hurt),"symmetric training state");
                    check(state>=0 && state<RushPolicy.STATES,"bounded training state");
                    for(boolean opening:new boolean[]{false,true}) {
                        int move=RushPolicy.choose(state,opening);
                        check(move>=0 && move<RushPolicy.ACTIONS,"bounded movement");
                        if(state<32)check(move==RushPolicy.choose(state,false),"maintain diagonal charge");
                    }
                }
        check(states.size()==RushPolicy.STATES,"unreachable movement state");
        states.clear();
        for(int band=0;band<4;band++)for(double cross:new double[]{0,.8})for(boolean hurt:new boolean[]{false,true})
            for(double between:new double[]{1,0,-1})for(boolean open:new boolean[]{false,true}) {
                int state=GuardFootwork.context(band,cross,between,open,hurt);
                states.add(state);
                check(state==GuardFootwork.context(band,-cross,between,open,hurt),"symmetric post state");
                int move=GuardFootwork.post(null,state);
                check(move>=0 && move<RushPolicy.ACTIONS,"bounded post movement");
            }
        check(states.size()==RushPolicy.STATES,"unreachable post state");
        states.clear();
        for(int count=2;count<=4;count++)for(int band=0;band<=4;band++)
            for(int mask=0;mask<8;mask++) {
                int state=RushFormation.context(count,band,(mask&4)!=0,(mask&2)!=0,(mask&1)!=0);
                check(states.add(state) && state>=0 && state<RushFormation.STATES,"unique formation state");
                int move=RushFormation.choose(new java.util.UUID(0,0),state);
                check(move>=0 && move<RushFormation.ACTIONS,"bounded formation decision");
            }
        check(states.size()==RushFormation.STATES,"unreachable pack state");
        states.clear();
        for(double gap:new double[]{2,3,3.6})for(double cross:new double[]{.1,.7})
            for(double opening:new double[]{-.11,0})for(int chain=2;chain<=3;chain++) {
                int state=RushCounter.context(gap,cross,opening,chain);
                check(state==RushCounter.context(gap,-cross,opening,chain),"symmetric counter state");
                check(states.add(state) && state>=0 && state<RushCounter.STATES,"unique counter state");
                int move=RushCounter.choose(state);
                check(move>=0 && move<RushCounter.ACTIONS,"bounded counter decision");
            }
        check(states.size()==RushCounter.STATES,"unreachable counter state");
        var memory=new Pack.History();
        var counter=new RushCounter();
        var foe=new java.util.UUID(1,2);
        var feet=new Location(null,2.1,67,0);
        memory.direct=80;
        memory.impulse(80);
        check(counter.step(memory,foe,feet,2.1,0,2.1,2.1,0,0,1,87)==null,
                "one push is not a combo");
        memory.direct=93;
        memory.impulse(93);
        check(counter.step(memory,foe,feet,2.1,0,2.1,2.1,0,0,1,94)==null,
                "do not interfere with the initial knockback");
        var step=counter.step(memory,foe,feet,2.1,0,2.1,2.1,0,0,1,100);
        check(step!=null && Math.abs(Math.hypot(step.getX()-2.1,step.getZ())-1.56)<1e-8
                && step.getY()==feet.getY(),"a short horizontal order");
        check(counter.step(memory,foe,feet,2.1,0,2.1,2.1,0,0,1,111)==null,
                "the short response must expire");
        memory.ownBite=100;
        check(counter.step(memory,foe,feet,2.1,0,2.1,2.1,0,0,1,101)==null,
                "successful reply cancels a combo response");
    }

    private static void rushRear() {
        for(int yaw=-360;yaw<=360;yaw+=15) {
            Location player=new Location(null,2,75,4,yaw,90);
            Location rear=RushTrial.rear(player,74);
            double dx=rear.getX()-2,dz=rear.getZ()-4;
            check(Math.abs(Math.hypot(dx,dz)-.5)<1e-8 && rear.getY()==74,"rear offset and floor");
            check(Math.abs(dx*Math.sin(Math.toRadians(yaw))-dz*Math.cos(Math.toRadians(yaw))-.5)<1e-8,
                    "turn even at vertical pitch");
            check(player.getX()==2 && player.getY()==75 && player.getZ()==4,"preserve original position");
        }
    }

    public static void main(String[] args) throws Exception {
        rushRear();
        learnedFootwork();
        testCalmFollow();
        testPressedFollow();
        testSwimming();
        waterControl();
        fins();
        combatStride();
        testLeap();
        modestLeap();
        quietFollow();
        quietCreeper();
        testNoLeapInPvp();
        testOdds();
        testHeavyPursuer();
        testArrowReaction();
        testWeave();
        testWaterChase();
        testLastStand();
        testSentryAlarm();
        testNarrowChase();
        testWaterRefuge();
        testNarrowFollow();
        testWayRound();
        testUnreachableTarget();
        testRush();
        testPursuitAfterHit();
        testBeaten();
        testEdgeOfBridge();
        testWayDown();
        testShoal();
        testInsist();
        testCharge();
        testTerrainMap();
        testSharedMap();
        CombatScenarioTest.FAILURES.forEach((where, cause) -> System.out.println("Error during simulation: " + where + ": " + cause));
        check(CombatScenarioTest.FAILURES.isEmpty(), "no errors during simulation");
        System.out.println("WolfBehaviorTest PASSED (" + checks + " checks)");
    }
}
