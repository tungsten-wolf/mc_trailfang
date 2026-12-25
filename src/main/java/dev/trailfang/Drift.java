package dev.trailfang;

import org.bukkit.Location;

/** How someone has been moving over the last few ticks, in blocks per tick. */
final class Drift {
    double x, z;
    /** The same with hardly any delay, to notice a sudden start. */
    double vx, vz;
    /** How fast it turns, in radians per tick. Positive is from east to south. */
    double turn;
    /** False when there was nothing to compare with, and the count started again. */
    boolean known;
    private Location last;

    void follow(Location at, long ticks) {
        this.known = this.last != null && this.last.getWorld() == at.getWorld() && ticks <= 10;
        if (this.known) {
            double keep = Math.pow(0.7, ticks);
            this.x = this.x * keep + (at.getX() - this.last.getX()) / ticks * (1 - keep);
            this.z = this.z * keep + (at.getZ() - this.last.getZ()) / ticks * (1 - keep);
            double quick = Math.pow(0.4, ticks);
            this.vx = this.vx * quick + (at.getX() - this.last.getX()) / ticks * (1 - quick);
            this.vz = this.vz * quick + (at.getZ() - this.last.getZ()) / ticks * (1 - quick);
            this.turn = this.turn * quick + Math.toRadians(Math.IEEEremainder(at.getYaw() - this.last.getYaw(), 360)) / ticks * (1 - quick);
        } else {
            this.x = this.z = this.vx = this.vz = this.turn = 0;
        }
        this.last = at.clone();
    }
}
