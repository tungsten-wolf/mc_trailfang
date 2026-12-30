package dev.trailfang;

import dev.trailfang.AtlasSearch.Pad;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** A short change of heading over a gap, keeping the original landing and the normal jump velocity. */
record AirTurn(double dx, double dz, int until) {
    // Leave a tick to turn before the feet clear the fire block on tick three.
    static final int ANTICIPATE = 2;
    static final int LOOK = 3;
    private enum Spread { NONE, BELOW, ABOVE }

    Vector heading() { return new Vector(dx, 0, dz); }

    static AirTurn choose(AtlasBody body, Location at, Vector v, Pad pad, int age, int ticks, AirTurn previous) {
        if (age < ANTICIPATE || ticks - age > 12 || ticks - age < 2 || pad.onRim() || pad.y() != AtlasBody.floor(pad.y())
                || !body.plain(AtlasBody.floor(pad.x()), AtlasBody.floor(pad.y()), AtlasBody.floor(pad.z()))) return null;
        if (previous != null && age < previous.until && clears(body, at, v, pad, age, ticks, previous, Spread.NONE)) return previous;
        if (age <= LOOK) {
            if (clears(body, at, v, pad, age, ticks, null, Spread.ABOVE)) return null;
            AirTurn high = turn(body, at, v, pad, age, ticks, Spread.ABOVE);
            if (high != null) return high;
        }
        // A raised flame is a possibility. If every line passes close to it,
        // still clear actual fire and the likely spread beneath the rear paws.
        Spread predict = age <= LOOK ? Spread.BELOW : Spread.NONE;
        if (clears(body, at, v, pad, age, ticks, null, predict)) return null;
        return turn(body, at, v, pad, age, ticks, predict);
    }

    private static AirTurn turn(AtlasBody body, Location at, Vector v, Pad pad, int age, int ticks, Spread predict) {
        double x = pad.x() - at.getX(), z = pad.z() - at.getZ(), length = Math.hypot(x, z);
        if (length < .5) return null;
        // Head thirty degrees off course for two to four ticks, then settle
        // back onto the original block. Apply the same steering limit throughout.
        double forward = Math.sqrt(.75), speed = Rules.gapSpeed(length, 1) / length;
        for (int span = 2; span <= 4 && age + span < ticks; span++) {
            for (int sign = -1; sign <= 1; sign += 2) {
                var turn = new AirTurn((x * forward - sign * .5 * z) * speed, (z * forward + sign * .5 * x) * speed, age + span);
                if (clears(body, at, v, pad, age, ticks, turn, predict)) return turn;
            }
        }
        // On a diagonal approach, the only way to clear a second flame
        // can be to cross square to the bank until the paws pass its lip.
        if (predict != Spread.NONE && ticks - age >= 8 && Math.max(Math.abs(x), Math.abs(z)) >= 2) {
            boolean east = Math.abs(x) >= Math.abs(z);
            double straight = Rules.gapSpeed(length, 1);
            var across = new AirTurn(east ? Math.copySign(straight, x) : 0,
                east ? 0 : Math.copySign(straight, z), age + 5);
            if (clears(body, at, v, pad, age, ticks, across, predict)) return across;
        }
        return null;
    }

    static Vector aim(double x, double z, int remaining) {
        Vector way = new Vector(x, 0, z);
        double d = way.length();
        return d > .01 ? way.multiply(Rules.gapSpeed(d, remaining) / d) : way;
    }

    private static boolean clears(AtlasBody body, Location at, Vector v, Pad pad, int age, int ticks, AirTurn turn, Spread predict) {
        int base = AtlasBody.floor(at.getY()) - (age >= LOOK ? 1 : 0);
        double x = at.getX(), y = at.getY(), z = at.getZ();
        var border = at.getWorld() == null ? null : at.getWorld().getWorldBorder();
        Location point = at.clone();
        for (int i = age; i < ticks; i++) {
            Vector desired = turn != null && i < turn.until ? turn.heading() : aim(pad.x() - x, pad.z() - z, ticks - i);
            v = Motion.steerAir(v, desired, Trek.airControl(i));
            double nx = x + v.getX(), ny = y + v.getY(), nz = z + v.getZ();
            if (i + 1 == ticks) {
                // A paw must already be over the dry block before the last vertical move.
                if (v.getY() >= 0 || ny > pad.y() + .001 || y < pad.y()
                        || Math.abs(x - pad.x()) > .62 || Math.abs(z - pad.z()) > .62) return false;
                ny = pad.y();
            }
            if (border != null) {
                point.setX(nx);
                point.setZ(nz);
                if (!border.isInside(point)) return false;
            }
            // Paper drops the body before moving it along each horizontal axis.
            // The rear paws can still be over a flame even if the end position is dry.
            if (predict != Spread.NONE && ny < y && AtlasBody.floor(y) != AtlasBody.floor(ny)
                    && spreadBelow(body, x, AtlasBody.floor(ny), z)) return false;
            boolean xFirst = Math.abs(v.getX()) >= Math.abs(v.getZ());
            if (predict == Spread.ABOVE && i < 8 && (sparks(body, nx, base, nz)
                    || sparks(body, xFirst ? nx : x, base, xFirst ? z : nz))) return false;
            if (!body.dryAir(x, z, Math.min(y, ny), Math.max(y, ny) + AtlasBody.TALL)
                    || !body.dryAir(xFirst ? nx : x, xFirst ? z : nz, ny, ny + AtlasBody.TALL)
                    || !body.dryAir(nx, nz, ny, ny + AtlasBody.TALL)) return false;
            x = nx;
            y = ny;
            z = nz;
            v.setX(v.getX() * .91).setZ(v.getZ() * .91).setY((v.getY() - .08) * .98);
        }
        return Math.abs(x - pad.x()) < .45 && Math.abs(z - pad.z()) < .45;
    }

    // Fire can start a block higher on the side of a nearby log or wall.
    private static boolean sparks(AtlasBody body, double x, int y, double z) {
        double half = AtlasBody.HALF + .025;
        int x0 = AtlasBody.floor(x - half), x1 = AtlasBody.floor(x + half);
        int z0 = AtlasBody.floor(z - half), z1 = AtlasBody.floor(z + half);
        for (int i = x0; i <= x1; i++) for (int j = z0; j <= z1; j++) {
            if (flame(body.at(i - 1, y, j)) || flame(body.at(i + 1, y, j))
                    || flame(body.at(i, y, j - 1)) || flame(body.at(i, y, j + 1))) return true;
        }
        return false;
    }

    private static boolean flame(AtlasCell c) {
        return c == AtlasCell.FIRE || c == AtlasCell.FLOW || c == AtlasCell.LAVA;
    }

    // Allow one block of fire spread before the paws drop below the flame.
    private static boolean spreadBelow(AtlasBody body, double x, int y, double z) {
        double margin = 1 + AtlasBody.HALF;
        for (int i = AtlasBody.floor(x - margin); i <= AtlasBody.floor(x + margin); i++)
            for (int j = AtlasBody.floor(z - margin); j <= AtlasBody.floor(z + margin); j++)
                if (body.at(i, y, j) == AtlasCell.FIRE) return true;
        return false;
    }
}
