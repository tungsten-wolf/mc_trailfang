package dev.trailfang;

import dev.trailfang.RouteSearch.Pad;
import dev.trailfang.RouteSearch.Status;
import java.util.HashSet;
import java.util.Set;

/** The solver has no Bukkit world access. Real collision shapes and flight are exercised on Paper. */
final class RouteSearchTest {
    private RouteSearchTest() {}

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static final class Board implements RouteSearch.Ground {
        final Set<Pad> pads = new HashSet<>();
        boolean roof, straight;

        void floor(int x, int z) { pads.add(new Pad(x,0,z)); }

        @Override public Pad stand(int x, int y, int z) {
            return pads.stream().filter(p -> p.x()==x && p.z()==z && Math.abs(p.y()-y)<=16)
                .findFirst().orElse(null);
        }

        @Override public boolean walk(Pad a, Pad b) {
            return a.x()==b.x() || a.z()==b.z() || a.y()==b.y() && stand(a.x(),a.y(),b.z()) != null && stand(b.x(),a.y(),a.z()) != null;
        }

        @Override public boolean gap(int x, int y, int z) {
            return stand(x,y,z) == null;
        }

        @Override public boolean arc(Pad a, Pad b) {
            return !roof && (!straight || a.x()==b.x() || a.z()==b.z());
        }
    }

    private static RouteSearch find(Board board, Pad start, Pad end, int slice, boolean jumps, Status expect) {
        var search = new RouteSearch(board,start,end,jumps);
        check(search.advance(0)==Status.SEARCHING && search.expanded()==0, "no quota means no expansion");
        int count = 0;
        while (true) {
            int before = search.expanded();
            Status state = search.advance(slice);
            check(search.expanded()-before<=slice, "slice overflow");
            if (state != Status.SEARCHING) {
                check(state==expect && state==search.advance(10), "unstable result "+state+" expected "+expect);
                return search;
            }
            check(search.path()==null, "a partial route was published");
            check(++count<1000, "unbounded search");
        }
    }

    // On a level 4 by 3 board, a diagonal walk is legal only when both adjacent
    // cardinal steps exist. With oblique jumps disabled, flooding rows and columns
    // is therefore an independent reachability oracle. Enumerate every layout with
    // fixed start and finish, including isolated corners and two consecutive gaps.
    private static boolean reachable(int mask, boolean jumping) {
        int seen = 1;
        for (;;) {
            int before = seen;
            for (int p = 0; p < 12; p++) if ((seen & (1 << p)) != 0) {
                for (int q = 0; q < 12; q++) if ((mask & (1 << q)) != 0) {
                    int dx = Math.abs((p % 4) - (q % 4)), dz = Math.abs((p / 4) - (q / 4));
                    if (dx*dz == 0 && dx + dz <= (jumping ? 3 : 1)) seen |= 1 << q;
                }
            }
            if (seen == before) return (seen & (1 << 11)) != 0;
        }
    }

    private static void enumerate() {
        Pad start = new Pad(-2,0,-1), finish = new Pad(1,0,1);
        for (int pattern = 0; pattern < 1024; pattern++) {
            int mask = (pattern << 1) | 1 | (1 << 11);
            Board board = new Board();
            board.straight = true;
            for (int i = 0; i < 12; i++) if ((mask & (1 << i)) != 0) board.floor(i % 4 - 2,i / 4 - 1);
            for (boolean jumping : new boolean[]{false,true}) {
                Status want = reachable(mask,jumping) ? Status.FOUND : Status.BLOCKED;
                var sliced = find(board,start,finish,1,jumping,want);
                var whole = find(board,start,finish,48,jumping,want);
                check(java.util.Objects.equals(sliced.path(),whole.path()), "restarted search on board "+mask);
                if (want == Status.BLOCKED) continue;
                var path = sliced.path();
                check(path.getFirst().pad().equals(start) && path.getLast().pad().equals(finish),
                    "disconnected path on board "+mask);
                Set<Pad> occupied = new HashSet<>();
                for (int i = 0; i < path.size(); i++) {
                    var step = path.get(i);
                    Pad p = step.pad();
                    check(board.pads.contains(p) && occupied.add(p), "empty or repeated pad on board "+mask);
                    if (i == 0) continue;
                    Pad a = path.get(i-1).pad();
                    int dx = p.x()-a.x(), dz = p.z()-a.z(), span = Math.abs(dx)+Math.abs(dz);
                    if (step.jump()) {
                        check(jumping && dx*dz==0 && span>=2 && span<=3, "impossible jump on board "+mask);
                        for (int j=1; j<span; j++)
                            check(!board.pads.contains(new Pad(a.x()+j*dx/span,0,a.z()+j*dz/span)), "skipped lip on board "+mask);
                    } else {
                        check(Math.abs(dx)<=1 && Math.abs(dz)<=1 && board.pads.contains(new Pad(p.x(),0,a.z()))
                            && board.pads.contains(new Pad(a.x(),0,p.z())), "cut a corner on board "+mask);
                    }
                }
            }
        }
    }

    static void verify() {
        enumerate();
        Board fork = new Board();
        for (int x=0; x<=14; x++) for (int z=-3; z<=3; z++) if (x<6 || x>7 || z==3) fork.floor(x,z);
        var calm = new RouteSearch(fork, new Pad(0,0,0), new Pad(14,0,0), true, FollowPace.LEAP_DETOUR);
        check(calm.advance(512)==Status.FOUND && calm.path().stream().noneMatch(RouteSearch.Step::jump),
            "walk the short fork while following");
        var urgent = find(fork, new Pad(0,0,0), new Pad(14,0,0), 64, true, Status.FOUND);
        check(urgent.path().stream().anyMatch(RouteSearch.Step::jump), "retain the quicker crossing on a call");
        Board b = new Board();
        Pad first = new Pad(-3,0,0), last = new Pad(5,0,0);
        for (int x=-3; x<=-1; x++) for (int z=0; z<=4; z++) b.floor(x,z);
        b.floor(1,0); // nearest landing cannot reach the far shore or the second jump
        for (int x=1; x<=2; x++) b.floor(x,4);
        for (int z=0; z<=4; z++) b.floor(5,z);
        RouteSearch slow = find(b,first,last,1,true,Status.FOUND);
        RouteSearch fast = find(b,first,last,64,true,Status.FOUND);
        check(slow.path().equals(fast.path()), "splitting the frontier changed the route");
        check(slow.path().stream().filter(RouteSearch.Step::jump).count()==2, "expected two gaps");
        check(slow.path().stream().noneMatch(s -> s.pad().equals(new Pad(1,0,0))), "chose dead end");
        check(slow.path().getLast().pad().equals(last), "wrong endpoint");
        check(find(b,first,last,3,false,Status.BLOCKED).path()==null, "ignored disabled gap jumps");
        b.roof = true;
        find(b,first,last,6,true,Status.BLOCKED);
        b.floor(0,4);
        b.floor(3,4);
        b.floor(4,4);
        check(find(b,first,last,3,false,Status.FOUND).path().stream().noneMatch(RouteSearch.Step::jump),
            "a walkable route must work with jumps disabled");
        Board lip = new Board();
        lip.floor(0,0);
        lip.floor(2,0);
        lip.floor(3,0);
        var near = find(lip,new Pad(0,0,0),new Pad(3,0,0),2,true,Status.FOUND);
        check(near.path().get(1).pad().x()==2 && !near.path().getLast().jump(), "overflew the short landing");
        Board island = new Board();
        island.pads.add(new Pad(-2,-1000,0));
        island.pads.add(new Pad(0,-992,0));
        island.pads.add(new Pad(2,-1008,1));
        var raised = find(island,new Pad(-2,-1000,0),new Pad(2,-1008,1),1,true,Status.FOUND);
        check(raised.path().get(1).pad().y()==-992, "partial height below sea level");
        Board cut = new Board();
        cut.floor(0,0);
        cut.floor(1,1);
        find(cut,new Pad(0,0,0),new Pad(1,0,1),3,false,Status.BLOCKED);
        // The exit is above the entrance. Both must remain in the frontier, even at identical X/Z.
        Board balcony = new Board();
        Pad bottom = new Pad(0,0,0), top = new Pad(0,48,0);
        balcony.pads.addAll(Set.of(bottom,new Pad(1,16,0),new Pad(1,32,1),new Pad(0,48,1),top));
        var route = find(balcony,bottom,top,1,false,Status.FOUND);
        check(route.path().size()==5 && route.path().getFirst().pad().equals(bottom)
            && route.path().getLast().pad().equals(top),"lost one of two levels in the same column");
        Board plain = new Board();
        for (int x=-12; x<=35; x++) for (int z=-24; z<=24; z++) plain.floor(x,z);
        var limited = find(plain,bottom,new Pad(22,80,0),17,false,Status.LIMIT);
        check(limited.expanded()==384 && limited.path()==null,"unreachable elevated goal exhausted the budget");
        System.out.println("RouteSearch passed: 1024 board layouts in both modes, slices, blocked exits, walk-only, corners, roofs, gap length and raised pads");
    }
}
