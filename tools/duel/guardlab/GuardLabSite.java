package lab;

import org.bukkit.Location;

/** A square piece of the practice world where a round takes place. Coordinates of columns are from its middle. */
interface GuardLabSite {
    int x();
    int z();
    /** The lowest layer. Whoever is below it has fallen out. */
    int base();
    /** Columns from the middle to the outermost one, and the top of the glass there. */
    int rim();
    int glass();
    int ground(int x,int z);
    boolean dry(int x,int z);
    Location stand(int x,int z);
}
