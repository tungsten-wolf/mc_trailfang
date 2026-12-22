package com.destroystokyo.paper.entity;

import java.util.List;
import org.bukkit.Location;

/** Stands in for the server's class of this name, whose paths name the corner of each block instead of its centre. */
public final class PaperPathfinder {
    private PaperPathfinder() {
    }

    /** steps: where the wolf really walks. */
    public record PaperPathResult(List<Location> steps, int index, boolean arrives) implements Pathfinder.PathResult {
        private static Location corner(Location step) {
            return new Location(step.getWorld(), step.getBlockX(), step.getY(), step.getBlockZ());
        }

        @Override
        public List<Location> getPoints() {
            return this.steps.stream().map(PaperPathResult::corner).toList();
        }

        @Override
        public int getNextPointIndex() {
            return this.index;
        }

        @Override
        public Location getNextPoint() {
            return corner(this.steps.get(this.index));
        }

        @Override
        public Location getFinalPoint() {
            return corner(this.steps.getLast());
        }

        @Override
        public boolean canReachFinalPoint() {
            return this.arrives;
        }
    }
}
