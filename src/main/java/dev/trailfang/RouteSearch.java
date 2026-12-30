package dev.trailfang;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;

/** Bounded, resumable A* on dry footholds. Only a connected route to the goal is executable. */
final class RouteSearch {
    // y is the actual top of the supporting shape, in sixteenths of a block.
    record Pad(int x, int y, int z) {}
    record Step(Pad pad, boolean jump) {}
    enum Status { SEARCHING, FOUND, BLOCKED, LIMIT }
    interface Ground {
        Pad stand(int x, int height, int z);
        boolean walk(Pad a, Pad b);
        boolean gap(int x, int height, int z);
        boolean arc(Pad a, Pad b);
        default double turnCost(Pad a) { return .14; }
    }

    private static final int MAX_NODES = 384;
    private static final int[] DX = {1, 0, -1, 0, 1, -1, -1, 1};
    private static final int[] DZ = {0, 1, 0, -1, 1, 1, -1, -1};
    private record Node(Pad pad, Node parent, boolean jump, double cost, double score, int order) {}
    private final PriorityQueue<Node> open = new PriorityQueue<>(
        Comparator.comparingDouble(Node::score).thenComparingInt(Node::order));
    private final HashMap<Pad, Node> best = new HashMap<>();
    private final HashSet<Pad> settled = new HashSet<>();
    private final Ground ground;
    private final Pad start, goal;
    private final boolean jumps;
    private final int leapDetour;
    private final int radius;
    private int serial, expanded;
    private List<Step> path;
    private Status status = Status.SEARCHING;

    RouteSearch(Ground ground, Pad start, Pad goal, boolean jumps) {
        this(ground, start, goal, jumps, 0);
    }

    RouteSearch(Ground ground, Pad start, Pad goal, boolean jumps, int leapDetour) {
        this.leapDetour = leapDetour;
        this.ground = ground;
        this.start = start;
        this.goal = goal;
        this.jumps = jumps;
        radius = 9 + (int)Math.ceil(Math.hypot(goal.x-start.x, goal.z-start.z) * .5);
        visit(start, null, false, 0);
    }

    int expanded() { return expanded; }
    List<Step> path() { return path; }

    private boolean inside(int x, int z) {
        return Math.abs(2*x-start.x-goal.x) <= 2*radius && Math.abs(2*z-start.z-goal.z) <= 2*radius;
    }

    private void visit(Pad b, Node prev, boolean jump, double g) {
        if (settled.contains(b)) return;
        Node earlier = best.get(b);
        if (earlier != null && earlier.cost <= g + 1e-6) return;
        double h = Math.max(Math.hypot(goal.x-b.x, goal.z-b.z), Math.abs(goal.y-b.y)/16.0);
        // A small heuristic bias keeps the frontier narrow. Walking beats a gratuitous leap.
        Node node = new Node(b, prev, jump, g, g + 1.22*h, serial++);
        best.put(b, node);
        open.add(node);
    }

    Status advance(int allowance) {
        if (status != Status.SEARCHING) return status;
        // Replacing an open node leaves one stale heap entry. Bound heap work separately
        // so retiring duplicates does not spend the allowance for inspecting real footholds.
        int polls = 3 * Math.min(MAX_NODES, allowance);
        while (allowance > 0 && polls-- > 0) {
            Node n = open.poll();
            if (n == null) return status = Status.BLOCKED;
            if (best.get(n.pad) != n) continue;
            if (n.pad.equals(goal)) {
                List<Step> route = new ArrayList<>();
                for (Node p = n; p != null; p = p.parent) route.add(new Step(p.pad, p.jump));
                Collections.reverse(route);
                path = List.copyOf(route);
                return status = Status.FOUND;
            }
            if (expanded >= MAX_NODES) return status = Status.LIMIT;
            allowance--;
            expanded++;
            settled.add(n.pad);
            for (int i = 0; i < DX.length; i++) extend(n, DX[i], DZ[i]);
        }
        return status;
    }

    private void extend(Node n, int dx, int dz) {
        Pad a = n.pad;
        int x = a.x+dx, z = a.z+dz;
        if (!inside(x,z)) return;
        Pad b = ground.stand(x, a.y, z);
        boolean diagonal = dx*dz != 0;
        if (b != null) {
            if (!ground.walk(a,b)) return;
            double cost = diagonal ? Math.sqrt(2) : 1;
            if (b.y > a.y+9) cost += .9;
            if (b.y < a.y-9) cost += .35;
            if (n.parent != null && (a.x-n.parent.pad.x)*dz != (a.z-n.parent.pad.z)*dx)
                cost += ground.turnCost(a);
            visit(b, n, false, n.cost + cost);
            return;
        }
        if (!jumps || !ground.gap(x, a.y, z)) return;
        // The first missing block must be on the actual ray. A diagonal ray reaches (2,2).
        if (diagonal) {
            across(n, 2*dx, 2*dz);
        } else {
            for (int side = -1; side <= 1; side++) {
                across(n, 2*dx+side*dz, 2*dz+side*dx);
                // Never fly over the first usable lip to save a single step. The shorter
                // jump leaves time to turn back if the landing ignites at the apex.
                if (ground.gap(a.x+2*dx+side*dz, a.y, a.z+2*dz+side*dx))
                    across(n, 3*dx+side*dz, 3*dz+side*dx);
            }
        }
    }

    private void across(Node n, int dx, int dz) {
        Pad a = n.pad;
        int x = a.x+dx, z = a.z+dz;
        if (!inside(x,z)) return;
        Pad b = ground.stand(x, a.y, z);
        if (b == null) return;
        double distance = Math.hypot(dx, dz);
        if (distance > .36 * Crossing.flight((b.y-a.y)/16.0)) return;
        double cost = n.cost + distance + 1.55 + leapDetour + (dx*dz == 0 ? 0 : .35);
        Node earlier = best.get(b);
        if (earlier != null && cost >= earlier.cost) return;
        if (ground.arc(a,b)) visit(b, n, true, cost);
    }
}
