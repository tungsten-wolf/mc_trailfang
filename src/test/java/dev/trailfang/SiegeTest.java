package dev.trailfang;

import org.bukkit.Material;

/** When a pack stops trading blows, and how much it risks after that. */
public final class SiegeTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static void exchange() {
        var toll = new Siege.Toll();
        check(!toll.losing(160, 20, 0), "nothing has happened yet");
        toll.hurt(7, 0);
        check(!toll.losing(153, 20, 1), "one blow is bad luck");
        toll.hurt(7, 20);
        check(toll.losing(146, 20, 21), "two blows without a bite cost the pack more than the opponent");
        toll.bite(1.5, 40);
        check(toll.losing(146, 18.5, 41), "one bite does not turn it");
        for (int i = 0; i < 6; i++) toll.bite(1.5, 60 + i * 20);
        check(!toll.losing(146, 9.5, 181), "an opponent bitten that often dies first");

        var even = new Siege.Toll();
        even.hurt(14, 0);
        even.bite(5, 0);
        check(!even.losing(146, 15, 1), "a pack that is ahead goes on as before");
        check(even.losing(20, 15, 2), "the same blows are too much for a pack that is nearly dead");
    }

    private static void memory() {
        var toll = new Siege.Toll();
        toll.hurt(14, 0);
        check(toll.losing(146, 20, 1), "beaten");
        check(toll.losing(146, 20, 600), "half a minute later the pack still knows");
        check(!toll.losing(146, 20, 4000), "after some minutes it tries again");
    }

    private static void risk() {
        var toll = new Siege.Toll();
        double fresh = toll.lead(160, 20);
        check(fresh == 1, "without a wound the pack can afford something");
        double last = fresh;
        for (int i = 1; i <= 4; i++) {
            toll.hurt(7, i);
            double now = toll.lead(160 - 7 * i, 20);
            check(now <= last, "every unanswered blow makes it more careful");
            last = now;
        }
        check(last == 0, "after four of them it takes no risk");
        for (int i = 0; i < 10; i++) toll.bite(1.5, 10);
        check(toll.lead(132, 5) > 0, "bites pay for new risks");
    }

    private static void league() {
        // Four wolves with 160 health. Iron takes about 11 bites and gives 23 blows, diamond 21 and 20.
        check(!Siege.hopeless(false, 11, 23), "iron armor is a fight");
        check(!Siege.hopeless(false, 21, 20), "so is plain diamond");
        check(Siege.hopeless(false, 59, 14), "netherite with Protection IV and Sharpness V is not");
        check(!Siege.hopeless(false, 12, 14), "unless there is little left of whoever wears it");
        check(Siege.hopeless(false, 21, 5), "a pack that has nearly bled out does not finish diamond either");
        check(Siege.hopeless(true, 36, 20) && !Siege.hopeless(false, 36, 20), "it does not change its mind back and forth");
    }

    private static void worth() {
        // Iron against four wolves takes half as many bites as the pack can take blows.
        check(!Siege.pointless(false, 0.5, false), "iron armor is a fight");
        check(Siege.outclassed(false, 4, 4, 20) && !Siege.outclassed(false, 2.2, 2.2, 20), "four guards only save themselves from the best armour, not from diamond");
        check(Siege.outclassed(true, 0.7, 2.5, 20) && !Siege.outclassed(true, 0.7, 2.1, 20), "a few bites do not turn them back into brawlers");
        check(Siege.outclassed(false, 1.4, 1.4, 60) && !Siege.outclassed(true, 0.2, 1.4, 60), "well dressed guards do not brawl with someone they only scratch, unless he is nearly dead");
        var fire = org.bukkit.event.entity.EntityDamageEvent.DamageCause.FIRE_TICK;
        check(Fright.over(fire, 0, false) && !Fright.over(fire, 20, false) && !Fright.over(fire, 0, true), "a wolf stops running once the fire is out, but not in the fire");
        check(!Fright.over(org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK, 0, false), "a hurt wolf runs from the rest as ever");
        check(Siege.pointless(false, 0.5, true), "but not one to have again and again, or among traps");
        check(!Siege.pointless(false, 0.2, true), "someone who comes back with empty hands or is nearly dead is finished off");
        check(Siege.pointless(true, 0.25, true) && !Siege.pointless(false, 0.25, true), "it does not change its mind back and forth here either");
    }

    private static void returns() {
        var r = new Comeback.Record();
        r.died(100, true);
        r.fights(200);
        check(!r.stubborn(), "it died of something else, before the first fight");
        r.died(300, true);
        check(!r.stubborn(), "dead and not back yet");
        r.fights(900);
        check(r.stubborn(), "back from a bed next to the fight");
        r.fights(901);
        check(r.stubborn(), "and so for the rest of this fight");
        r.fights(901 + Comeback.REST + 1);
        check(!r.stubborn(), "forgotten after a long rest");

        var far = new Comeback.Record();
        far.fights(0);
        far.died(100, false);
        far.fights(500);
        check(!far.stubborn(), "once can be a coincidence without a bed nearby");
        far.died(600, false);
        far.fights(1000);
        check(far.stubborn(), "twice is not");
        far.died(1100, false);
        far.fights(1100 + Comeback.BACK + 1);
        check(!far.stubborn(), "someone who took its time has something else in mind");
    }

    private static void traps() {
        for (Material m : new Material[] {Material.COBWEB, Material.LAVA, Material.TNT, Material.STONE_PRESSURE_PLATE, Material.OAK_TRAPDOOR, Material.TRIPWIRE})
            check(Snares.trap(m), m + " is a trap");
        for (Material m : new Material[] {Material.STONE, Material.OAK_PLANKS, Material.TORCH, Material.CHEST, Material.OAK_DOOR, Material.WATER})
            check(!Snares.trap(m), m + " is not");
    }

    private static void patrol() {
        double alone = GuardStrength.radius(500, .3125, 1, 0);
        double pair = GuardStrength.radius(500, .15625, 1, 0);
        double backed = GuardStrength.radius(500, .15625, 1, 1);
        check(alone < 500 && pair > 500 && backed > pair, "choose a range for the actual expedition");
        check(pair < 590 && backed > 590, "a defender at the post changes the decision at the same distance");
        check(GuardStrength.radius(500, .3125, 1, 1) < 590, "rapid respawn shortens a still winnable trip");
        check(GuardStrength.radius(500, .15625, .75, 1) < 590, "less room for a weakened member");
        check(GuardStrength.radius(500, .15625, 1, .5) > pair
                && GuardStrength.radius(500, .15625, 1, .5) < backed, "partial cover is worth part of the range");
        check(GuardStrength.radius(500, .15625, 2, 2) == backed, "no infinite range from absorption");
        check(GuardStrength.radius(250, .15625, 1, 1) == backed/2, "configured distance scales the decision");
        check(GuardStrength.radius(0, .15625, 1, 1) == 0, "zero disables even a well-supported trip");
        double marching = GuardStrength.continuation(backed, 150);
        double close = GuardStrength.continuation(backed, 1);
        check(marching > backed && close > marching, "extra leeway during contact");
        check(GuardStrength.continuation(0, 0) == 0, "zero stays disabled");
        for (double invalid : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
            check(GuardStrength.radius(500, invalid, 1, 1) == 0
                    && GuardStrength.radius(500, .2, invalid, 1) == 0
                    && GuardStrength.radius(500, .2, 1, invalid) == 0
                    && GuardStrength.continuation(500, invalid) == 0, "unavailable patrol data");
        }
    }

    private static void corners() {
        check(Siege.aware(false, false, 0, 0) && !Siege.aware(false, false, 1, 0), "in a fight that can be won a wolf goes looking at once");
        check(Siege.aware(true, false, 100, 0) && !Siege.aware(true, false, 201, 0), "else it stays on the circle while another one sees the opponent");
        check(!Siege.aware(true, false, 61, 61), "when nobody does, somebody has to look");
        check(Siege.aware(true, true, 500, 500) && !Siege.aware(true, true, 601, 0), "but not the one that the next blow kills");
    }

    public static void main(String[] args) {
        patrol();
        check(GuardStrength.decisive(.4, false) && !GuardStrength.decisive(.41, false), "require a clear advantage to dispatch");
        check(GuardStrength.decisive(.5, true) && !GuardStrength.decisive(.56, true), "recheck without turning every tick");
        check(!GuardStrength.decisive(Double.NaN, false) && !GuardStrength.decisive(0, true), "decline unknown estimates");
        check(!GuardStrength.avoid(.9, false) && GuardStrength.avoid(.9, true), "do not alternate siege and pursuit");
        exchange();
        memory();
        risk();
        league();
        worth();
        returns();
        traps();
        corners();
        System.out.println("SiegeTest PASSED (" + checks + " checks)");
    }
}
