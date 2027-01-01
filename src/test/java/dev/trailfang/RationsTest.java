package dev.trailfang;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

/** When a short supply makes a wolf careful, which wolves an owner with food looks at, and the setting for food on the ground. */
public final class RationsTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static void supply() {
        check(Rations.shortage(0) == 1 && Rations.shortage(Rations.PLENTY) == 0 && Rations.shortage(500) == 0, "from empty to full");
        check(Math.abs(Rations.shortage(Rations.PLENTY / 2) - .5) < 1e-9, "half a supply is half a shortage");
        for (double retreat : new double[]{.1, .3, .5}) {
            check(!Rations.careful(.01, retreat, 0), "with plenty of food only the usual retreat counts");
            check(!Rations.careful(1, retreat, 1), "a healthy wolf fights on an empty bag");
            check(Rations.careful(retreat + .3, retreat, 1) && !Rations.careful(retreat + .3, retreat, .5), "less food, earlier care");
        }
        boolean before = true;
        for (double hp = 0; hp <= 1; hp += .01) {
            boolean now = Rations.careful(hp, .3, .8);
            check(before || !now, "care never returns as health rises");
            before = now;
        }
    }

    private static void offer() {
        Vector look = new Vector(0, 0, 1);
        check(Offer.inFront(look, new Vector(0, -1, 3)), "a wolf at the owner's feet is aimed at");
        check(Offer.inFront(look, new Vector(1, 0, 3)), "and so is the one beside it");
        check(!Offer.inFront(look, new Vector(3, 0, 3)), "one off to the side may move");
        check(!Offer.inFront(look, new Vector(0, 0, -2)), "so may one behind the owner");
        check(!Offer.inFront(look, new Vector(0, 0, 8)), "and one that is out of reach");
    }

    private static void setting() {
        YamlConfiguration c = new YamlConfiguration();
        check(new Settings(c).groundFood, "food on the ground is eaten unless the server says no");
        c.set("pickup.ground-food", false);
        check(!new Settings(c).groundFood, "off");
    }

    public static void main(String[] args) {
        supply();
        offer();
        setting();
        System.out.println("RATIONS CHECKS PASSED (" + checks + " assertions).");
    }
}
