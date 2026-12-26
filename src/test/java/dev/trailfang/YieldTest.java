package dev.trailfang;

import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.util.Vector;

/**
 * Checks that the owner's wolves get out of the way: seats, clicks, swings, block placement in a
 * fight, trusted friends, full vehicles, and where an idle wolf settles.
 *
 * Uses the simulated world of CombatScenarioTest and moves wolves by vanilla's ground formulas.
 * Hit cooldowns, client prediction and real dismounting need a server to verify.
 */
public final class YieldTest {
    private static int checks;

    /** The owner stands at x 0.5 and looks east, toward the wolves. */
    private static final class Yard {
        final CombatScenarioTest game = new CombatScenarioTest(1, new TreeMap<>());
        final CombatScenarioTest.Actor owner;
        final List<CombatScenarioTest.Actor> wolves = new ArrayList<>();
        final List<Companion> pack = new ArrayList<>();
        final TrailFang app;
        final Yield yield;

        Yard(double... wolfX) throws Exception {
            this.game.physics = true;
            CombatScenarioTest.installServer(this.game);
            this.app = this.game.boot(CombatScenarioTest.emptyConfig());
            this.app.interactionGuard = new InteractionGuard(this.app);
            this.app.trust = new TrustList(this.app, Files.createTempDirectory("tf-yield").resolve("trust.txt"));
            this.game.app = this.app;
            this.yield = new Yield(this.app);
            this.owner = this.game.new Actor(Player.class, "owner", 0.5, 0.5, 20);
            this.look(-90, 0);
            for (double x : wolfX) {
                CombatScenarioTest.Actor wolf = this.game.new Actor(Wolf.class, "wolf", x, 0.5, 40);
                wolf.owner = this.owner.uuid;
                this.wolves.add(wolf);
                this.pack.add(this.game.recruit(this.app, wolf));
            }
        }

        Player player() {
            return (Player) this.owner.entity;
        }

        CombatScenarioTest.Actor wolf() {
            return this.wolves.getFirst();
        }

        void look(double yaw, double pitch) {
            this.owner.at.setYaw((float) yaw);
            this.owner.at.setPitch((float) pitch);
        }

        Yard seated() {
            this.wolf().sitting = true;
            this.run(3);
            return this;
        }

        void run(int ticks) {
            for (int i = 0; i < ticks; i++) {
                this.game.tick(this.owner, this.pack, this.wolves, () -> { });
                // The server gives pack orders after every wolf's tick and runs goals after that.
                WorkSpace.check(this.player(), this.pack, this.app.time);
                for (Companion pet : this.pack) if (pet.rest.spot != null && pet.goal.shouldActivate()) pet.goal.tick();
                for (CombatScenarioTest.Actor wolf : this.wolves) if (!wolf.sitting) wolf.glide(0);
            }
        }

        Block block(int x, int y, int z) {
            return new Location(this.game.app == null ? null : this.owner.at.getWorld(), x, y, z).getBlock();
        }

        void obstruct(int x) {
            Block b = this.block(x, 64, 0);
            this.yield.obstructed(new BlockCanBuildEvent(b, this.player(), b.getBlockData(), false));
        }

        boolean leaves(int x) {
            return !this.wolf().entity.getBoundingBox().overlaps(org.bukkit.util.BoundingBox.of(new Vector(x, 64, 0), new Vector(x + 1, 65, 1)));
        }

        boolean click(Entity on) {
            PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(this.player(), on);
            this.yield.clicked(event);
            return event.isCancelled();
        }

        boolean swing() {
            PrePlayerAttackEntityEvent event = new PrePlayerAttackEntityEvent(this.player(), this.wolf().entity, true);
            this.yield.swing(event);
            return event.isCancelled();
        }

        boolean hit(CombatScenarioTest.Actor victim) {
            return this.game.trace.toString().contains(this.owner.name + " attack " + victim.entity);
        }

        void put(Material type, int x, int y, int z, BlockFace facing) {
            this.game.blocks.put(CombatScenarioTest.cell(x, y, z), type);
            if (facing != null) this.game.facings.put(CombatScenarioTest.cell(x, y, z), facing);
        }
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + message);
    }

    private static void testSeatedWolfMakesRoom() throws Exception {
        Yard yard = new Yard(3.5).seated();
        yard.obstruct(3);
        yard.run(50);
        check(yard.leaves(3), "a seated wolf leaves the cell its owner builds in, now at " + yard.wolf().at);
        check(yard.wolf().sitting, "and sits down again");
        check(yard.wolf().at.distance(new Location(yard.owner.at.getWorld(), 3.5, 64, 0.5)) < 2.2, "right beside the old seat");
        Location seat = yard.wolf().at.clone();
        yard.run(120);
        check(yard.wolf().sitting && yard.wolf().at.distance(seat) < 0.05, "and stays at the new seat");

        Yard walled = new Yard(3.5).seated();
        for (int x = 2; x <= 4; x++) for (int z = -1; z <= 1; z++) if (x != 3 || z != 0) walled.put(Material.STONE, x, 64, z, null);
        Location before = walled.wolf().at.clone();
        walled.obstruct(3);
        walled.run(40);
        check(walled.wolf().sitting && walled.wolf().at.distance(before) < 0.01, "a seated wolf with nowhere to go stays seated");

        Yard elsewhere = new Yard(3.5).seated();
        elsewhere.obstruct(5);
        elsewhere.run(40);
        check(elsewhere.wolf().sitting && !elsewhere.leaves(3), "building next to a seated wolf does not move it");
    }

    private static void testClicksWhileBuilding() throws Exception {
        Yard yard = new Yard(2.5);
        yard.look(-90, 35);
        yard.owner.held = Material.STONE;
        check(!yard.click(yard.wolf().entity), "a block in hand still seats a wolf when nothing was built");
        yard.yield.building(yard.player());
        check(yard.click(yard.wolf().entity), "but not right after building");
        yard.run(12);
        check(Math.abs(yard.wolf().at.getZ() - 0.5) > 0.6 && !yard.wolf().sitting, "and the wolf steps aside, now at " + yard.wolf().at);

        yard.owner.held = Material.AIR;
        check(!yard.click(yard.wolf().entity), "an empty hand always seats");
        yard.owner.held = Material.COOKED_BEEF;
        check(!yard.click(yard.wolf().entity), "meat still feeds");
        yard.owner.held = Material.NAME_TAG;
        check(!yard.click(yard.wolf().entity), "a name tag still names");
        yard.owner.held = Material.STONE;
        yard.owner.sneaking = true;
        check(!yard.click(yard.wolf().entity), "sneaking keeps the usual click");
        yard.owner.sneaking = false;
        yard.app.time += Yield.BUILDING_TICKS;
        check(!yard.click(yard.wolf().entity), "and three seconds later the click is ordinary again");
    }

    private static void testSwings() throws Exception {
        Yard yard = new Yard(1.6);
        yard.look(-90, 20);
        CombatScenarioTest.Actor zombie = yard.game.new Actor(Zombie.class, "zombie", 2.7, 0.5, 20);
        check(yard.swing() && yard.hit(zombie), "a swing stopped by the wolf hits the zombie behind it");

        Yard far = new Yard(1.6);
        far.look(-90, 20);
        CombatScenarioTest.Actor distant = far.game.new Actor(Zombie.class, "zombie", 4.5, 0.5, 20);
        far.swing();
        check(!far.hit(distant), "but not beyond the player's own reach");

        Yard villager = new Yard(1.6);
        villager.look(-90, 20);
        CombatScenarioTest.Actor bystander = villager.game.new Actor(Villager.class, "villager", 2.4, 0.5, 20);
        CombatScenarioTest.Actor behind = villager.game.new Actor(Zombie.class, "zombie", 2.9, 0.5, 20);
        villager.swing();
        check(!villager.hit(bystander) && !villager.hit(behind), "a villager is never hit, nor anything behind it");

        Yard players = new Yard(1.6);
        players.look(-90, 20);
        CombatScenarioTest.Actor other = players.game.new Actor(Player.class, "other", 2.7, 0.5, 20);
        players.swing();
        check(!players.hit(other), "a player the pack is not fighting is spared");
        players.pack.getFirst().makeHostile(other.uuid);
        check(players.swing() && players.hit(other), "an enemy player is hit");
        Yard trusted = new Yard(1.6);
        trusted.look(-90, 20);
        CombatScenarioTest.Actor friend = trusted.game.new Actor(Player.class, "friend", 2.7, 0.5, 20);
        trusted.pack.getFirst().makeHostile(friend.uuid);
        trusted.app.trust.add(trusted.owner.uuid, friend.uuid, "friend");
        trusted.swing();
        check(!trusted.hit(friend), "a trusted friend is not");

        Yard sneaking = new Yard(1.6);
        sneaking.look(-90, 20);
        sneaking.owner.sneaking = true;
        sneaking.game.new Actor(Zombie.class, "zombie", 2.7, 0.5, 20);
        check(!sneaking.swing(), "a sneaking owner still hits the wolf itself");

        Yard seat = new Yard(2.5).seated();
        seat.look(-90, 35);
        check(!seat.swing(), "a swing at a seated wolf pushes it");
        seat.yield.building(seat.player());
        check(!seat.swing(), "with an empty hand too, whatever was built before");
        seat.owner.held = Material.STONE;
        check(seat.swing(), "in the way of the owner's work it steps aside instead");
        seat.run(50);
        check(seat.wolf().sitting && Math.abs(seat.wolf().at.getZ() - 0.5) > 0.6, "out of the line of sight, still seated, now at " + seat.wolf().at);

        for (boolean byOwner : new boolean[]{true, false}) {
            Yard push = new Yard(2.5).seated();
            if (byOwner) Pack.state(push.pack.getFirst()).seat.pushed(push.pack.getFirst(), push.app.time);
            push.wolf().at.add(1.5, 0, 0);
            push.run(80);
            double x = push.wolf().at.getX();
            check(push.wolf().sitting && Math.abs(x - (byOwner ? 4.0 : 2.5)) < 0.4, (byOwner ? "the owner's push moves the seat" : "any other push does not") + ", now at " + x);
        }
    }

    private static void testBuildingInAFight() throws Exception {
        Yard yard = new Yard(2.5);
        CombatScenarioTest.Actor zombie = yard.game.new Actor(Zombie.class, "zombie", 9.5, 0.5, 20);
        yard.wolf().target = zombie.entity;
        yard.obstruct(2);
        check(yard.wolf().velocity.length() > 0.2, "a fighting wolf steps out of the block's cell");
        for (int i = 0; i < 12; i++) yard.wolf().glide(0);
        check(yard.leaves(2), "far enough, now at " + yard.wolf().at);
        check(yard.wolf().at.distance(new Location(yard.owner.at.getWorld(), 2.5, 64, 0.5)) < 1.6, "and no farther than one step");
        check(yard.wolf().target == zombie.entity, "and keeps its target");

        Yard ledge = new Yard(2.5);
        for (int x = 0; x <= 5; x++) for (int z = -3; z <= 3; z++) if (z != 0) for (int y = 40; y < 64; y++) ledge.put(Material.AIR, x, y, z, null);
        ledge.wolf().target = ledge.game.new Actor(Zombie.class, "zombie", 9.5, 0.5, 20).entity;
        ledge.obstruct(2);
        check(Math.abs(ledge.wolf().velocity.getZ()) < 0.01, "it never steps off a ledge");
    }

    private static void testFriends() throws Exception {
        Yard yard = new Yard(2.5);
        Wolf wolf = (Wolf) yard.wolf().entity;
        CombatScenarioTest.Actor friend = yard.game.new Actor(Player.class, "friend", 2.6, 0.5, 20);
        SingleFile contact = new SingleFile(yard.app);
        Arrow arrow = CombatScenarioTest.proxy(Arrow.class, (name, args) -> "getShooter".equals(name) ? friend.entity : CombatScenarioTest.UNSET);
        ThrownPotion potion = CombatScenarioTest.proxy(ThrownPotion.class, (name, args) -> "getShooter".equals(name) ? friend.entity : CombatScenarioTest.UNSET);

        check(!pushes(contact, wolf, friend), "anyone else still bumps into a wolf");
        check(!CombatRules.through(yard.app, arrow, wolf), "and their arrows still hit it");
        check(yard.app.contact.viewers(yard.owner.uuid).equals(List.of(yard.owner.entity)), "only the owner's client is told to pass through");

        yard.app.trust.add(yard.owner.uuid, friend.uuid, "friend");
        check(pushes(contact, wolf, friend), "a friend added with /tf trust walks through");
        check(CombatRules.through(yard.app, arrow, wolf), "a trusted friend's arrow flies through");
        check(!CombatRules.through(yard.app, potion, wolf), "a splash potion does not");
        check(yard.app.contact.viewers(yard.owner.uuid).contains(friend.entity), "and the friend's client is told as well");

        yard.app.trust.remove(yard.owner.uuid, friend.uuid);
        check(!pushes(contact, wolf, friend) && !CombatRules.through(yard.app, arrow, wolf), "removing the friend undoes both");
    }

    /** Returns whether the plugin cancelled the bump. */
    private static boolean pushes(SingleFile contact, Wolf wolf, CombatScenarioTest.Actor friend) {
        EntityCollideWithEntityEvent event = new EntityCollideWithEntityEvent(wolf, friend.entity);
        contact.collision(event);
        return event.isCancelled();
    }

    private static <T extends Entity> T vehicle(Class<T> type, List<Entity> riders) {
        return CombatScenarioTest.proxy(type, (name, args) -> "getPassengers".equals(name) ? List.copyOf(riders) : CombatScenarioTest.UNSET);
    }

    private static void testFullVehicles() throws Exception {
        Yard yard = new Yard(2.5, 3.5);
        Entity first = yard.wolves.get(0).entity, second = yard.wolves.get(1).entity;
        check(leaves(yard, vehicle(Boat.class, List.of(first))), "a wolf left in a boat gets out even while there is room");
        check(leaves(yard, vehicle(RideableMinecart.class, List.of(first))), "a wolf leaves a full minecart for its owner");
        check(leaves(yard, vehicle(Boat.class, List.of(first, second))), "and a full boat");
        yard.owner.sneaking = true;
        check(!leaves(yard, vehicle(RideableMinecart.class, List.of(first))), "but not for a sneaking owner");
        yard.owner.sneaking = false;
        yard.wolves.get(0).owner = new java.util.UUID(5, 5);
        check(!leaves(yard, vehicle(RideableMinecart.class, List.of(first))), "nor for somebody else");
    }

    private static boolean leaves(Yard yard, Entity vehicle) {
        int mark = yard.game.trace.length();
        yard.yield.board(new PlayerInteractEntityEvent(yard.player(), vehicle));
        return yard.game.trace.substring(mark).contains("leaveVehicle");
    }

    private static void testWhereWolvesSettle() throws Exception {
        for (Material type : List.of(Material.CHEST, Material.OAK_DOOR, Material.RED_BED, Material.STONE_PRESSURE_PLATE, Material.TURTLE_EGG)) {
            Yard yard = new Yard(3.5);
            boolean under = Manners.trodden(type);
            yard.put(type, under ? 3 : 4, 64, 0, under ? null : BlockFace.WEST);
            check(Manners.poor(yard.wolf().at), "an idle wolf is in the way at " + type);
            yard.run(80);
            check(!Manners.poor(yard.wolf().at), "and moves on: " + type + ", now at " + yard.wolf().at);
            Location settled = yard.wolf().at.clone();
            yard.run(200);
            check(yard.wolf().at.distance(settled) < 0.05, "and stays there");

            Yard told = new Yard(3.5);
            told.put(type, under ? 3 : 4, 64, 0, under ? null : BlockFace.WEST);
            told.seated().run(80);
            check(told.wolf().at.distance(new Location(told.owner.at.getWorld(), 3.5, 64, 0.5)) < 0.01, "a wolf told to sit stays at " + type);
        }
        Yard behind = new Yard(3.5);
        behind.put(Material.CHEST, 4, 64, 0, BlockFace.EAST);
        check(!Manners.poor(behind.wolf().at), "the back of a chest is fine");
    }

    /** Seated wolves by level, then a middle click on one of them. */
    private static void testSitLevels() throws Exception {
        for (int clicked : new int[]{0, 2}) {
            Yard yard = levels();
            pick(yard, clicked);
            check(!yard.wolves.get(0).sitting && !yard.wolves.get(1).sitting, "the resting pack gets up");
            check(yard.wolves.get(2).sitting == (clicked == 0), "a posted wolf gets up only for a posted wolf");
            check(yard.wolves.get(3).sitting && SitLevel.of((Wolf) yard.wolves.get(3).entity) == SitLevel.POST, "wolves out of range keep their order");
            check(SitLevel.of((Wolf) yard.wolves.get(2).entity) == (clicked == 0 ? SitLevel.POST : SitLevel.PACK), "getting up on an order ends the post");
        }

        Yard yard = levels();
        pick(yard, 0);
        Companion guard = yard.pack.get(2);
        yard.wolves.get(2).sitting = false; // Up for an intruder.
        guard.setSitHome(yard.wolves.get(2).at);
        yard.app.time += 10;
        pick(yard, 0);
        check(yard.wolves.get(0).sitting && yard.wolves.get(1).sitting, "the pack sits down");
        check(!yard.wolves.get(2).sitting && guard.sitHome != null, "a guard on duty goes on");
        yard.app.time += 10;
        pick(yard, 0);
        check(!yard.wolves.get(0).sitting && guard.sitHome != null && SitLevel.of(guard.wolf) == SitLevel.POST, "calling the pack leaves the guard its post");

        TrailFang.SitIntent click = new TrailFang.SitIntent(java.util.UUID.randomUUID(), 100L, true, false, org.bukkit.inventory.EquipmentSlot.HAND, true);
        check(click.explains(true, 100L) && click.explains(true, 102L), "the pose may follow the click a few ticks later");
        check(!click.explains(false, 101L) && !click.explains(true, 105L), "a wolf knocked up, or seated much later, was not clicked");
    }

    private static void testHurtWolfReturns() throws Exception {
        record Case(int wolf, double ownerX, boolean returns) {
        }
        for (Case c : List.of(new Case(0, 0.5, false), new Case(0, -47.0, false), new Case(0, -48.0, true), new Case(2, 0.5, true), new Case(2, -48.0, true))) {
            Yard yard = levels();
            yard.owner.at.setX(c.ownerX);
            CombatScenarioTest.Actor wolf = yard.wolves.get(c.wolf);
            Companion pet = yard.pack.get(c.wolf);
            Location seat = wolf.at.clone();
            new CombatEvents(yard.app, yard.app.combat).hurt(new EntityDamageEvent(wolf.entity, EntityDamageEvent.DamageCause.CONTACT,
                CombatScenarioTest.proxy(DamageSource.class, (name, args) -> name.equals("getCausingEntity") ? null : CombatScenarioTest.UNSET), 1));
            if (!c.returns) {
                check(pet.sitHome == null, "a resting wolf near its owner just gets up, as in vanilla: " + c);
                continue;
            }

            check(!wolf.sitting && seat.equals(pet.sitHome), "a wolf that gets hurt remembers its place: " + c);
            check(yard.wolves.get(1).sitting, "the others keep resting");
            pet.reSitAtHome();
            check(!wolf.sitting && pet.sitHome != null, "it does not sit down while the knockback carries it");
            yard.app.time += 20;
            pet.reSitAtHome();
            check(wolf.sitting && pet.sitHome == null && SitLevel.of(pet.wolf) == (c.wolf == 2 ? SitLevel.POST : SitLevel.PACK), "it sits down again with the same order");
        }
    }

    /** Two resting wolves, a posted one, and a posted one 20 blocks away. */
    private static Yard levels() throws Exception {
        Yard yard = new Yard(2.5, 3.5, 4.5, 24.5);
        for (CombatScenarioTest.Actor wolf : yard.wolves) wolf.sitting = true;
        SitLevel.post((Wolf) yard.wolves.get(2).entity);
        SitLevel.post((Wolf) yard.wolves.get(3).entity);
        return yard;
    }

    private static void pick(Yard yard, int wolf) {
        CombatScenarioTest.Actor to = yard.wolves.get(wolf);
        yard.owner.at.setX(to.at.getX() - 1.5);
        new Forage(yard.app).pick(new io.papermc.paper.event.player.PlayerPickEntityEvent(yard.player(), to.entity, null, false, 0, 0));
    }

    public static void main(String[] args) throws Exception {
        testSeatedWolfMakesRoom();
        testClicksWhileBuilding();
        testSwings();
        testBuildingInAFight();
        testFriends();
        testFullVehicles();
        testWhereWolvesSettle();
        testSitLevels();
        testHurtWolfReturns();
        CombatScenarioTest.FAILURES.forEach((where, cause) -> {
            System.out.println("Error during simulation: " + where + ": " + cause);
        });
        check(CombatScenarioTest.FAILURES.isEmpty(), "no errors during simulation");
        System.out.println("YieldTest PASSED (" + checks + " checks)");
    }
}
