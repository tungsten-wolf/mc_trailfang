package dev.trailfang;

import dev.trailfang.AtlasSearch.End;
import dev.trailfang.AtlasSearch.Mode;
import dev.trailfang.AtlasSearch.Pad;
import dev.trailfang.AtlasSearch.Request;
import dev.trailfang.AtlasSearch.Result;
import dev.trailfang.AtlasSearch.Way;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Ways through walls, floors, water and gaps, without a server. */
public final class AtlasTest {
    private static final AtlasCell STONE = AtlasCell.shape(0, 0, 0, 1, 1, 1);
    private static final AtlasCell SLAB = AtlasCell.shape(0, 0, 0, 1, .5, 1);
    private static int checks;

    private static final class Ground implements AtlasBody.Cells {
        final Map<Long, AtlasCell> cells = new HashMap<>();

        static long key(int x, int y, int z) {
            return (x + 500L) * 1_000_000 + (y + 100L) * 1000 + z + 500;
        }

        Ground fill(int x1, int x2, int y1, int y2, int z1, int z2, AtlasCell c) {
            for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) for (int z = z1; z <= z2; z++) this.cells.put(key(x, y, z), c);
            return this;
        }

        @Override
        public AtlasCell at(int x, int y, int z) {
            // Below everything there is only the void.
            return y < -40 ? AtlasCell.HOT : this.cells.getOrDefault(key(x, y, z), AtlasCell.AIR);
        }

        Result go(int gx, double gy, int gz) {
            return this.go(gx, gy, gz, true, true);
        }

        Result go(int gx, double gy, int gz, boolean jump, boolean climb) {
            return new AtlasSearch(new AtlasBody(this), new Request(0, 0, 0, gx, gz, gy, jump, climb, true, 2, 24000)).run();
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static boolean uses(Result r, Way way) {
        return r.pads().stream().anyMatch(p -> p.way() == way);
    }

    private static Ground start() {
        return new Ground().fill(-3, 3, -1, -1, -3, 3, STONE);
    }

    public static void main(String[] args) {
        retired();
        plain();
        steps();
        ladder();
        gaps();
        lastWayDown();
        risingEdges();
        fire();
        brokenStride();
        followDetour();
        movingBank();
        shortSearch();
        shareBank();
        airTurn();
        water();
        banks();
        riverTurns();
        closed();
        flight();
        random();
        System.out.println("AtlasTest passed: " + checks + " checks");
    }

    private static void shareBank() {
        var id = new java.util.UUID(1, 1);
        Request bank = new Request(0,0,63,1,-1,67,true,false,false,2,24000,4,false,true);
        Request noJump = new Request(0,0,63,1,-1,67,false,false,false,2,24000,4,false,true);
        Request normal = new Request(0,0,63,1,-1,67,true,false,false,2,24000,4,false,false);
        check(Atlas.stale(bank, 0, 0, 41), "the low shelf is near the new start");
        check(Atlas.stale(bank, -1, -1, 41), "check across negative chunk boundaries");
        check(!Atlas.stale(bank, 1, 0, 120), "do not replace a distant neighbour");
        check(!Atlas.stale(bank, 0, -1, 40), "allow the pack to reuse recent copies");
        check(!Atlas.stale(normal, 0, 0, 200), "normal requests still use the usual lifetime");
        check(Atlas.stale(normal, 0, 0, 201), "normal expiry");
        check(!Atlas.stale(noJump, 0, 0, 101), "no extra copies when jumps are off");
        Request shifted = new Request(29,-13,63,31,-14,67,true,false,false,2,24000,4,false,true);
        check(Atlas.stale(shifted, 2, -1, 42) && !Atlas.stale(shifted, 2, -2, 42),
                "include an exact positive boundary, stop at the negative one");
        Atlas.Job request = new Atlas.Job(id, null, bank, 42);
        check(!request.attach(new java.util.UUID(1,2),bank,42),"no sharing across worlds");
        check(!request.attach(id,noJump,42),"packmate may not jump");
        check(!request.attach(id,normal,42),"dry request has different clearance");
        check(!request.attach(id,bank,49),"no stale reader");
        check(request.attach(id,bank,48),"one shore search for two readers");
        request.release();
        check(!request.dropped,"another wolf is still waiting");
        request.release();
        check(request.dropped && !request.attach(id,bank,48),"the last cancellation is final");
        request = new Atlas.Job(id, null, normal, 42);
        check(!request.attach(id,normal,42),"ordinary trips stay independent");
        request = new Atlas.Job(id, null, bank, 42);
        request.result = new Result(End.CLOSED, java.util.List.of(), 0, 0);
        request.release();
        check(!request.dropped && !request.attach(id,bank,43),"finished job is never reused");
    }

    // A reader may leave while another wolf still needs this exact route.
    private static void retired() {
        Ground walk = new Ground().fill(-5,70,-1,-1,-4,4,STONE);
        var id = new java.util.UUID(1,1);
        var q = new Request(0,0,0,64,0,0,true,false,false,2,24000,4,false,true);
        var shared = new Atlas.Job(id,null,q,42);
        check(shared.attach(id,q,43),"second reader added");
        shared.release();
        Result found = new AtlasSearch(new AtlasBody(walk),q).run(() -> shared.dropped);
        check(found.end() == End.FOUND && found.expanded() > 32,"one reader still needs the answer");
        var solo = new Atlas.Job(id,null,q,42);
        int[] polls = {0};
        Result retired = new AtlasSearch(new AtlasBody(walk),q).run(() -> {
            if (++polls[0] == 2) solo.release();
            return solo.dropped;
        });
        check(retired.end() == End.LIMIT && retired.expanded() == 32 && polls[0] == 2,
                "stop an obsolete search while the worker is still expanding it");
        check(retired.pads().isEmpty(),"do not hand out an incomplete path");
    }

    /** A fall that hurts is for a wolf with no other way, and only as deep as it was told. */
    private static void lastWayDown() {
        Ground cliff = new Ground().fill(-4, 3, -1, -1, -3, 3, STONE).fill(4, 20, -6, -6, -3, 30, STONE);
        check(down(cliff, 0).end() != End.FOUND, "five blocks are no way for a calm wolf");
        check(down(cliff, 4).end() != End.FOUND, "and too deep for four");
        Result fall = down(cliff, 5);
        check(fall.end() == End.FOUND && AtlasSearch.hurtful(fall.pads()) == 1, "the last way down");
        check(fall.ticks() < AtlasSearch.HARM / 2, "the worth of a fall is no time of arrival");
        // A stair a good way off, and nothing to jump from on the way to it.
        for (int i = 0; i <= 5; i++) cliff.fill(-4, 3, -1 - i, -1 - i, 4 + i * 2, 5 + i * 2, STONE).fill(4, 4, -5, 3, 4 + i * 2, 5 + i * 2, STONE);
        cliff.fill(4, 4, -5, 3, 16, 17, AtlasCell.AIR);
        Result walk = down(cliff, 5);
        check(walk.end() == End.FOUND && AtlasSearch.hurtful(walk.pads()) == 0, "a detour comes first");
    }

    private static Result down(Ground g, int hard) {
        return new AtlasSearch(new AtlasBody(g), new Request(0, 0, 0, 12, 0, -5, true, true, true, 2, 24000, 0, false, false, hard)).run();
    }

    private static void plain() {
        Ground g = start().fill(4, 30, -1, -1, -3, 3, STONE).fill(10, 10, 0, 2, -3, 2, STONE);
        Result r = g.go(25, 0, 0);
        check(r.end() == End.FOUND, "round a wall");
        check(r.pads().stream().allMatch(p -> p.way() == Way.WALK && p.y() == 0), "on foot");
        check(r.pads().stream().anyMatch(p -> p.x() == 10.5 && p.z() == 3.5), "through the opening");
        for (int i = 1; i < r.pads().size(); i++) {
            Pad a = r.pads().get(i - 1), b = r.pads().get(i);
            check(Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.z() - b.z()) <= 1 && b.ticks() > a.ticks(), "one block after another");
        }
    }

    private static void steps() {
        Ground g = start();
        // Half a block at a time up to a height of three.
        for (int i = 0; i < 6; i++) {
            g.fill(4 + i, 4 + i, -1, i / 2 - 1, -1, 1, STONE);
            if (i % 2 == 0) g.fill(4 + i, 4 + i, i / 2, i / 2, -1, 1, SLAB);
            else g.fill(4 + i, 4 + i, i / 2, i / 2, -1, 1, STONE);
        }
        g.fill(10, 16, 2, 2, -1, 1, STONE);
        Result r = g.go(14, 3, 0);
        check(r.end() == End.FOUND && !uses(r, Way.HOP) && !uses(r, Way.LEAP), "slabs need no jump");
        g = start().fill(4, 12, 0, 0, -3, 3, STONE);
        check(uses(g.go(10, 1, 0), Way.HOP), "a whole block does");
        g = start().fill(4, 12, 0, 1, -3, 3, STONE);
        check(g.go(10, 2, 0).end() == End.CLOSED, "two are too high");
    }

    private static void ladder() {
        Ground g = start().fill(4, 12, -1, 7, -3, 3, STONE);
        check(g.go(8, 8, 0).end() == End.CLOSED, "a bare wall");
        AtlasCell rung = AtlasCell.LADDER;
        g.fill(3, 3, 0, 7, 1, 1, rung);
        Result r = g.go(8, 8, 0);
        check(r.end() == End.FOUND && uses(r, Way.CLIMB), "up the ladder");
        check(g.go(8, 8, 0, true, false).end() == End.CLOSED, "unless climbing is off");
        // The same way back down.
        Ground down = new Ground().fill(-3, 0, -9, -1, -3, 3, STONE).fill(1, 1, -8, -1, 1, 1, rung).fill(1, 12, -9, -9, -3, 3, STONE);
        r = down.go(8, -8, 0);
        check(r.end() == End.FOUND && uses(r, Way.CLIMB), "down the ladder");
        // Real rungs are three pixels thick, and a wolf just fits beside them.
        AtlasBody thin = new AtlasBody((x, y, z) -> x == 0 && z == 0 ? AtlasCell.shape(.8125, 0, 0, 1, 1, 1) : AtlasCell.AIR);
        check(thin.free(.5, .5, 0, .87), "room beside the rungs");
    }

    private static void gaps() {
        for (int gap = 1; gap <= 4; gap++) {
            Ground g = start().fill(4 + gap, 14 + gap, -1, -1, -3, 3, STONE);
            Result r = g.go(9 + gap, 0, 0);
            check((r.end() == End.FOUND) == (gap <= 3), "gap of " + gap);
            if (gap <= 3) check(uses(r, Way.LEAP), "leaps");
            check(g.go(9 + gap, 0, 0, false, true).end() == End.CLOSED, "gap-jump off");
        }
        // A low roof over the gap stops the jump.
        Ground low = start().fill(6, 16, -1, -1, -3, 3, STONE).fill(-3, 16, 1, 1, -3, 3, STONE);
        check(low.go(12, 0, 0).end() == End.CLOSED, "low roof");
        Ground drop = start().fill(7,17,-4,-4,-4,4,STONE);
        check(drop.go(13,-3,0).end()==End.CLOSED,"a jump three down costs health");
        drop.fill(7,10,-3,-3,2,4,STONE);
        Result safer=drop.go(13,-3,0);
        check(safer.end()==End.FOUND && safer.pads().stream().anyMatch(p->p.way()==Way.LEAP && p.y()==-2),
            "choose a raised shoulder before descending the last block");
    }

    private static void risingEdges() {
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) {
            if (Math.abs(dx)+Math.abs(dz)!=1) continue;
            for (int side=-1;side<=1;side++) {
                Ground g=new Ground();
                int ax=4*dx-side*dz,az=4*dz+side*dx;
                for (int i=0;i<=4;i++) {
                    g.fill(-i*dx,-i*dx,-1,-1,-i*dz,-i*dz,STONE);
                    g.fill(ax+i*dx,ax+i*dx,0,0,az+i*dz,az+i*dz,STONE);
                }
                int x=ax+3*dx,z=az+3*dz;
                Result r=g.go(x,1,z);
                check(r.end()==End.FOUND && uses(r,Way.LEAP),"rising gap from both sides of each axis");
                Pad a=r.pads().get(0),b=r.pads().get(1);
                int ticks=AtlasBody.flight(b.y()-a.y());
                check(a.onRim() && b.onRim() && ticks==9 && Math.hypot(b.x()-a.x(),b.z()-a.z())<=ticks*AtlasSearch.REACH,
                    "take off and land within ordinary reach");
                double lateral=dx==0 ? a.x()+2*(b.x()-a.x())/ticks : a.z()+2*(b.z()-a.z())/ticks;
                check(Math.abs(lateral-.5)+AtlasBody.HALF+.035<.5,
                    "stay clear of ignitable litter beside the launch for two strides");
                double px=b.x()-(b.x()-a.x())/ticks,pz=b.z()-(b.z()-a.z())/ticks;
                AtlasBody body=new AtlasBody(g);
                check(body.floorAt(px,pz,.99,1.01)==1 && body.arc(a.x(),0,a.z(),b.x(),1,b.z(),ticks),
                    "front paws already supported before the final horizontal stride");
                check(g.go(x,1,z,false,true).end()==End.CLOSED,"rising gap respects disabled jumps");
                g.fill(-2,2,-2,-2,-2,2,AtlasCell.LAVA);
                check(g.go(x,1,z).end()==End.CLOSED,"do not launch over a hot pit");
            }
        }
        Ground g=start().fill(7,15,0,0,-3,3,STONE);
        g.fill(4,6,2,2,-4,4,STONE);
        check(g.go(11,1,0).end()==End.CLOSED,"no rising leap into low roof");
        g.fill(4,6,2,2,-4,4,AtlasCell.AIR).fill(7,7,0,0,-3,3,AtlasCell.shape(.4,0,.4,.6,1,.6));
        check(g.go(11,1,0).end()==End.CLOSED,"a post cannot carry the leading paws");
    }

    private static void fire() {
        AtlasBody rim=new AtlasBody(new Ground().fill(5,5,0,0,4,4,AtlasCell.FIRE));
        check(rim.hotLip(6,0,3) && !rim.hotLip(6,0,3,3,0) && rim.hotLip(6,0,3,3,1)
            && rim.hotLip(6,0,4,3,0),"only a trailing corner opens the way");
        check(new AtlasBody(new Ground().fill(5,5,0,0,4,4,AtlasCell.LAVA)).hotLip(6,0,3,3,0),
            "lava is not a trailing flame");
        check(new AtlasBody(new Ground().fill(5,5,0,0,4,4,AtlasCell.HOT)).hotLip(6,0,3,3,0),
            "soul fire is not a trailing flame");
        Ground ledge=new Ground().fill(6,6,1,1,-4,-4,AtlasCell.LAVA);
        AtlasBody body=new AtlasBody(ledge);
        check(!body.hotLip(5,0,-2) && !body.hotLip(9,0,-3)
            && !body.arc(5.5,0,-1.5,9.5,0,-2.5,12),
            "a flow can meet a diagonal leap even with two dry ends");
        check(body.arc(5.5,0,-1.5,9.5,0,-1.5,12),"keep the parallel dry flight");
        ledge.fill(6,6,1,1,-4,-4,AtlasCell.FLOW);
        check(body.arc(5.5,0,-1.5,9.5,0,-2.5,12),"a draining column only occupies its own shaft");
        ledge.fill(6,6,0,0,-4,-4,STONE);
        check(!body.arc(5.5,0,-1.5,9.5,0,-2.5,12),"a flow can spread at the foot of the shaft");
        ledge.fill(6,6,1,1,-4,-4,AtlasCell.AIR).fill(7,7,3,3,-2,-2,AtlasCell.LAVA);
        check(!body.arc(5.5,0,-1.5,9.5,0,-1.5,12),"lava can fall onto the apex");
        Ground g = start().fill(6, 16, -1, -1, -3, 3, STONE).fill(4, 5, -4, -4, -9, 9, AtlasCell.HOT);
        check(g.go(12, 0, 0).end() == End.CLOSED, "nobody jumps over lava");
        g = start().fill(4, 16, -1, -1, -3, 3, STONE).fill(6, 9, 0, 0, -3, -1, AtlasCell.HOT).fill(6, 9, 0, 0, 1, 3, AtlasCell.HOT);
        check(g.go(12, 0, 0).end() == End.CLOSED, "nor walks between two fires");
        g = start().fill(4, 16, -1, -1, -3, 3, STONE).fill(6, 9, 0, 0, -3, 0, AtlasCell.HOT);
        Result r = g.go(12, 0, 0);
        check(r.end() == End.FOUND && r.pads().stream().noneMatch(p -> p.x() > 6 && p.x() < 10 && p.z() < 2), "but round one, with room");
    }

    private static void brokenStride() {
        var map = new Ground().fill(3, 10, -1, -1, -1, 1, STONE);
        var body = new AtlasBody(map);
        check(body.interruption(5.1, 0, .5, 8.5, .5) == null, "intact approach");
        map.fill(6, 7, -1, -1, 0, 0, AtlasCell.AIR);
        var gap = body.interruption(5.1, 0, .5, 8.5, .5);
        check(gap != null && gap.x() == 6 && gap.z() == 0, "stop before a broken step even with a valid goal");
        map.fill(6, 7, -1, -1, 0, 0, STONE).fill(6, 6, 0, 0, 0, 0, AtlasCell.FIRE);
        check(body.interruption(5.1, 0, .5, 8.5, .5) != null, "fire on the approach");
        map.fill(6, 6, 0, 0, 0, 0, SLAB);
        check(body.interruption(5.1, 0, .5, 8.5, .5) == null, "still walk onto a slab");
        var tree = new Ground().fill(6, 6, 4, 4, -5, -5, STONE).fill(6, 6, 2, 2, -4, -4, AtlasCell.FIRE);
        var bank = new AtlasBody(tree);
        check(bank.hotDiagonal(6.5, -4.5, 10.5, -2.5, 5), "a diagonal shoulder passes above a low flame");
        check(!bank.hotDiagonal(6.5, -4.5, 9.5, -4.5, 5), "straight across stays clear");
        tree.fill(6, 6, 3, 3, -4, -4, STONE);
        check(!bank.hotDiagonal(6.5, -4.5, 10.5, -2.5, 5), "covered fire below a floor");
    }

    private static void followDetour() {
        Ground map = new Ground().fill(0, 5, -1, -1, -3, 3, STONE).fill(8, 15, -1, -1, -3, 3, STONE);
        var body = new AtlasBody(map);
        var calm = new Request(0, 0, 0, 14, 0, 0, true, false, false, 2, 24000, FollowPace.LEAP_DETOUR);
        var forced = new AtlasSearch(body, calm).run();
        check(uses(forced, Way.LEAP) && Math.abs(forced.ticks()-map.go(14,0,0).ticks()) < .01,
            "unavoidable gap keeps its travel estimate");
        map.fill(6, 7, -1, -1, 3, 3, STONE);
        var around = new AtlasSearch(body, calm).run();
        check(around.end() == End.FOUND && !uses(around, Way.LEAP) && uses(map.go(14,0,0), Way.LEAP),
            "only an ordinary follow prefers the short bypass");
    }

    private static void movingBank() {
        var calm = new Request(0, 0, 0, 12, 0, 0, false, false, false, 2, 24000);
        var flow = new Request(0, 0, 0, 12, 0, 0, false, false, false, 2, 24000, 0, true);
        for (int sign : new int[]{1,-1}) for (AtlasCell hot : new AtlasCell[]{AtlasCell.LAVA,AtlasCell.FLOW}) {
            Ground map = new Ground().fill(0,12,-1,-1,-2,2,STONE).fill(6,6,0,0,2*sign,2*sign,hot);
            var still = new AtlasSearch(new AtlasBody(map),calm).run();
            var moving = new AtlasSearch(new AtlasBody(map),flow).run();
            check(still.end()==End.FOUND && still.pads().stream().allMatch(p->p.z()==.5),
                "stationary pool two rows away needs no detour");
            check(moving.end()==End.FOUND && moving.pads().stream().anyMatch(p->sign*(p.z()-.5)<0),
                "leave one more block for a fresh flow");
            map.fill(0,12,-1,-1,-2,2,AtlasCell.AIR).fill(0,12,-1,-1,0,0,STONE);
            var only = new AtlasSearch(new AtlasBody(map),flow).run();
            check(only.end()==End.FOUND && !uses(only, Way.LEAP),
                "keep the only safe dry path open");
        }
    }

    private static void shortSearch() {
        var near = new Request(0, 0, 0, 17, 0, 0, true, false, false, 2, 24000);
        var local = new java.util.HashSet<Long>();
        Atlas.area(local, near, Atlas.firstMargin(near));
        check(local.size() == 6 && local.contains(Atlas.key(-1, -1)) && local.contains(Atlas.key(1, 0)),
            "copy both banks including negative coordinates in one tick");
        var far = new Request(0, 0, 0, 0, -25, 0, true, false, false, 2, 24000);
        var walk = new Request(0, 0, 0, 17, 0, 0, false, false, false, 2, 24000);
        check(Atlas.firstMargin(far) == 20 && Atlas.firstMargin(walk) == 20, "ordinary full search");
        Atlas.area(local, near, Atlas.firstMargin(far));
        check(local.size() == 20 && local.contains(Atlas.key(2, -2)), "room for a wide detour on retry");
    }

    // A recorded leap across a wooded gully and its reflection. The trailing
    // paw descends through the corner at (7,0,3) before moving clear of it.
    private static void airTurn() {
        int age = 3, ticks = AtlasBody.flight(0);
        double y = 0, vy = .42;
        for (int i = 0; i < age; i++) {
            y += vy;
            vy = (vy - .08) * .98;
        }
        for (int side : new int[] {1, -1}) {
            // Recorded second tick at the lip of a wooded gully. A new fire
            // can appear one block higher on the neighbouring wall next tick.
            var lip = new Location(null, 6.078, .7532, .5 + side * 2.131);
            var velocity = new Vector(.342 * .91, (.3332 - .08) * .98, side * .087 * .91);
            var far = new Pad(9.5, 0, .5 + side * 3, Mode.GROUND, Way.LEAP, ticks, false);
            var forest = new Ground().fill(9, 9, -1, -1, side * 3, side * 3, STONE);
            var view = new AtlasBody(forest);
            check(AirTurn.choose(view, lip, velocity, far, 2, ticks, null) == null, "no turn without a source");
            for (var source : new AtlasCell[] {AtlasCell.FIRE, AtlasCell.LAVA, AtlasCell.FLOW}) {
                forest.fill(6, 6, 0, 0, side * 4, side * 4, source);
                var early = AirTurn.choose(view, lip, velocity, far, 2, ticks, null);
                check(early != null && early.dz() * side < 0, "anticipate raised fire on either side");
                var step = Motion.steerAir(velocity, early.heading(), Trek.airControl(2));
                check(Math.abs(step.getY() - velocity.getY()) < 1e-8, "do not change the jump height");
                forest.fill(6, 6, 1, 1, side * 3, side * 3, AtlasCell.FIRE);
                var next = lip.clone().add(step);
                var after = new Vector(step.getX() * .91, (step.getY() - .08) * .98, step.getZ() * .91);
                check(AirTurn.choose(view, next, after, far, 3, ticks, early) == early, "still clear after ignition");
                forest.fill(6, 6, 1, 1, side * 3, side * 3, AtlasCell.AIR);
            }
            double dx = (9.5 - 5.336) / ticks, dz = side * (3 - 1.874) / ticks;
            var at = new Location(null, 5.336 + age * dx, y, .5 + side * 1.874 + age * dz);
            var v = new Vector(dx * .91, vy, dz * .91);
            var pad = new Pad(9.5, 0, .5 + side * 3, Mode.GROUND, Way.LEAP, ticks, false);
            var g = new Ground().fill(9, 9, -1, -1, side * 3, side * 3, STONE);
            var body = new AtlasBody(g);
            check(AirTurn.choose(body, at, v, pad, age, ticks, null) == null, "keep a dry approach straight");
            g.fill(6, 6, 0, 0, side * 4, side * 4, AtlasCell.FIRE);
            var turn = AirTurn.choose(body, at, v, pad, age, ticks, null);
            check(turn != null && side * turn.dz() < 0 && turn.until() <= age + 4, "briefly turn away from the spreading flame");
            g.fill(6, 6, 0, 0, side * 3, side * 3, AtlasCell.FIRE);
            var square = AirTurn.choose(body, at, v, pad, age, ticks, null);
            check(square != null && square.dz() == 0 && square.until() == age + 5, "clear both neighbouring flames");
            g.fill(6, 6, 0, 0, side * 3, side * 3, AtlasCell.AIR);
            var moved = Motion.steerAir(v, turn.heading(), Trek.airControl(age));
            check(Math.abs(moved.getY() - vy) < 1e-8 && moved.distance(v) <= .100001 && turn.heading().length() <= .390001,
                "same gravity, maximum air steering and speed");
            g.fill(7, 7, 0, 0, side * 3, side * 3, AtlasCell.FIRE);
            check(AirTurn.choose(body, at, v, pad, age, ticks, turn) == turn, "still clear after the observed spread");
            check(AirTurn.choose(body, at, v, pad.atRim(9.2, pad.z()), age, ticks, turn) == null, "preserve rim targeting");
            g.fill(9, 9, -1, -1, side * 3, side * 3, AtlasCell.AIR);
            check(AirTurn.choose(body, at, v, pad, age, ticks, turn) == null, "do not commit when the pad disappears");
            g.fill(9, 9, -1, -1, side * 3, side * 3, STONE);
            for (var block : new AtlasCell[]{STONE, AtlasCell.CLOSED, AtlasCell.LAVA, AtlasCell.WATER}) {
                g.fill(7, 7, 1, 1, -5, 5, block);
                check(AirTurn.choose(body, at, v, pad, age, ticks, turn) == null, "a changed path cancels the turn");
            }
            g.fill(7, 7, 1, 1, -5, 5, AtlasCell.AIR).fill(7, 7, 2, 2, -5, 5, AtlasCell.FLOW);
            check(AirTurn.choose(body, at, v, pad, age, ticks, turn) == null, "a flow above the body can drop into the turn");
        }
    }

    private static void riverTurns() {
        for (int dx : new int[]{-1,1}) for (int dz : new int[]{-1,1}) for (int axis : new int[]{0,1}) {
            int u=dx*axis, v=dz*(1-axis), sx=dx-u, sz=dz-v;
            int x=2*u+sx, z=2*v+sz;
            Ground g=new Ground().fill(0,0,-1,-1,0,0,STONE)
                .fill(u,u,-1,-1,v,v,AtlasCell.WATER).fill(2*u,2*u,-1,-1,2*v,2*v,AtlasCell.WATER)
                .fill(sx,sx,-1,2,sz,sz,STONE)
                .fill(dx,dx,-1,1,dz,dz,STONE).fill(x,x,-1,0,z,z,STONE);
            AtlasBody body=new AtlasBody(g);
            var up=new Request(0,0,0,sx,sz,3,true,false,false,2,1200,4,false,true);
            var flat=new Request(0,0,0,sx,sz,3,true,false,false,2,1200,4);
            var noLeap=new Request(0,0,0,sx,sz,3,false,false,false,2,1200,4,false,true);
            Result r=new AtlasSearch(body,up).run();
            check(r.end()==End.FOUND && uses(r,Way.LEAP),"one dry turn around the cliff " + r);
            check(new AtlasSearch(body,flat).run().end()!=End.FOUND,"not requested outside a bank");
            check(new AtlasSearch(body,noLeap).run().end()!=End.FOUND,"jumping is disabled");
            int i=1;
            while (r.pads().get(i).way()!=Way.LEAP)i++;
            Pad start=r.pads().get(i-1), end=r.pads().get(i);
            check(start.onRim() && end.onRim() && !r.pads().get(i+1).onRim(),"rise and walk to centre");
            check(body.clearRisingTurn(start.x(),0,start.z(),end.x(),end.z()),"passing wall");
            check(!body.clearBankTurn(start.x(),0,start.z(),end.x(),end.z()),"straight would hit wall");
            double a=end.x()-start.x(), b=end.z()-start.z();
            int ticks=AtlasBody.flight(1);
            double ax=0,az=0,vx=0,vz=0;
            for(int t=1;t<=ticks;t++){
                double px=AtlasBody.bankStride(a,b,(double)t/ticks), pz=AtlasBody.bankStride(b,a,(double)t/ticks);
                double wx=px-ax,wz=pz-az;
                check(Math.hypot(wx,wz)<=AtlasSearch.REACH,"ordinary horizontal reach");
                if(t>1)check(Math.hypot(wx-vx*.91,wz-vz*.91)<=Trek.airControl(t-1),"ordinary air input");
                vx=wx;vz=wz;ax=px;az=pz;
            }
            check(Math.abs(ax-a)+Math.abs(az-b)<1e-8,"arc lands at target");
            g.fill(u,u,1,1,v,v,STONE);
            check(!body.clearRisingTurn(start.x(),0,start.z(),end.x(),end.z()),"low ceiling");
            g.fill(u,u,1,1,v,v,AtlasCell.AIR).fill(2*u,2*u,0,0,2*v,2*v,AtlasCell.WATER);
            g.fill(2*u,2*u,1,1,2*v,2*v,AtlasCell.WATER);
            check(!body.clearRisingTurn(start.x(),0,start.z(),end.x(),end.z()),"new current");
            g.fill(2*u,2*u,0,1,2*v,2*v,AtlasCell.AIR).fill(x,x,1,1,z,z,AtlasCell.FIRE);
            check(new AtlasSearch(body,up).run().end()!=End.FOUND,"burning bank");
            g.fill(x,x,1,1,z,z,AtlasCell.AIR).fill(u,u,-1,-1,v,v,AtlasCell.LAVA);
            check(new AtlasSearch(body,up).run().end()!=End.FOUND,"no turn over lava");
        }
    }

    private static void banks() {
        Location lip = new Location(null, .5, 73, .5), owner = new Location(null, 2.5, 74, .5);
        Pad step = new Pad(1.5,74,.5,Mode.GROUND,Way.HOP,0,false);
        check(Trek.lastStep(lip,owner,step),"finish a one-block step alongside the owner");
        check(!Trek.lastStep(lip,owner.clone().subtract(1,0,0),step),"do not end on the owner");
        check(!Trek.lastStep(lip,owner.clone().subtract(0,1,0),step),"never step above the owner");
        check(!Trek.lastStep(lip.clone().subtract(0,.2,0),owner,step),"ordinary step only");
        check(!Trek.lastStep(lip.clone().subtract(1,0,0),owner,step),"no extra parkour");
        check(!Trek.lastStep(lip,owner,step.atRim(1.4,.5)),"no extra edge takeoff");
        check(!Trek.lastStep(lip,owner,new Pad(1.5,74,.5,Mode.GROUND,Way.LEAP,0,false)),"no last leap");
        check(!Trek.lastStep(lip,owner,new Pad(1.5,74,.5,Mode.WATER,Way.HOP,0,false)),"no reentry");
        for (int dx : new int[]{-1,1}) for (int dz : new int[]{-1,1}) for (int axis : new int[]{0,1}) {
            int wx = axis * dx, wz = (1 - axis) * dz;  // water side
            int x = dx - wx, z = dz - wz;             // high side
            Ground g = new Ground().fill(0,0,-1,-1,0,0,STONE).fill(x,x,-1,1,z,z,STONE)
                .fill(wx,wx,-1,-1,wz,wz,AtlasCell.WATER).fill(-x,-x,-1,-1,-z,-z,AtlasCell.WATER)
                .fill(dx,dx,-1,0,dz,dz,STONE);
            AtlasBody b = new AtlasBody(g);
            check(AtlasSearch.bankTurn(b,0,0,0), "a dry continuation around the wall");
            Request q = new Request(-x, -z, -1, 2*dx, 2*dz, 1, true, false, false, 2, 1200, 8);
            Result r = new AtlasSearch(b, q).run();
            check(r.end() == End.FOUND && uses(r, Way.HOP) && uses(r, Way.LEAP), "swim first then climb " + r);
            int i = 1;
            while (r.pads().get(i).way() != Way.LEAP) i++;
            Pad start = r.pads().get(i-1), end = r.pads().get(i);
            check(start.onRim() && end.onRim() && start.way() == Way.WALK
                && r.pads().get(i+1).way() == Way.WALK && !r.pads().get(i+1).onRim(), "dry setup and recovery");
            int ticks = AtlasBody.flight(1);
            check(b.arc(start.x(),0,start.z(),end.x(),1,end.z(),ticks), "ordinary arc");
            check(b.clearBankTurn(start.x(),0,start.z(),end.x(),end.z()), "room to pass on both axes");
            g.fill(wx,wx,0,0,wz,wz,AtlasCell.WATER);
            check(!b.clearBankTurn(start.x(),0,start.z(),end.x(),end.z()), "water changed before launch");
            g.fill(wx,wx,0,0,wz,wz,AtlasCell.AIR);
            check(!b.arc(.5,0,.5,dx+.5,1,dz+.5,ticks), "the centre line would hit the wall");
            for (int j = 1; j < r.pads().size(); j++)
                check(r.pads().get(j).ticks() > r.pads().get(j-1).ticks(), "ordered arrival times");
            check(g.go(2*dx,1,2*dz,false,false).end() != End.FOUND, "obey disabled jump");
            g.fill(wx,wx,1,1,wz,wz,STONE);
            check(!AtlasSearch.bankTurn(b,0,0,0), "overhang over water");
            g.fill(wx,wx,1,1,wz,wz,AtlasCell.AIR).fill(dx,dx,1,1,dz,dz,AtlasCell.FIRE);
            check(!AtlasSearch.bankTurn(b,0,0,0), "burning landing");
            g.fill(dx,dx,1,1,dz,dz,AtlasCell.AIR).fill(wx,wx,-1,-1,wz,wz,AtlasCell.LAVA);
            check(!AtlasSearch.bankTurn(b,0,0,0), "lava is not a water shoulder");
        }
    }

    private static void water() {
        Ground cliff = start().fill(4, 10, -14, -14, -3, 3, STONE).fill(11, 20, -14, -11, -3, 3, STONE);
        check(cliff.go(15, -10, 0).end() == End.CLOSED, "ten blocks down");
        cliff.fill(4, 10, -13, -11, -3, 3, AtlasCell.WATER);
        Result r = cliff.go(15, -10, 0);
        check(r.end() == End.FOUND && r.pads().stream().anyMatch(p -> p.way() == Way.DROP && p.mode() == Mode.WATER), "into the pool");
        check(uses(r, Way.SWIM), "and across it");
        Ground fall = start().fill(4, 12, -1, 5, -3, 3, STONE).fill(4, 4, 0, 5, 0, 0, AtlasCell.WATER);
        check(fall.go(9, 6, 0).end() == End.FOUND, "up a waterfall");
        Ground river = start().fill(4,10,-3,-3,-3,3,STONE).fill(4,10,-2,-1,-3,3,AtlasCell.WATER)
            .fill(11,19,-1,-1,-3,3,STONE).fill(5,8,0,0,1,1,AtlasCell.HOT);
        Result swim = river.go(16,0,0);
        check(swim.end()==End.FOUND && uses(swim,Way.SWIM)
                && swim.pads().stream().noneMatch(p->p.y() < -1),"swim above a sunken river bed");
        check(swim.pads().stream().noneMatch(p->p.x()>4 && p.x()<10 && p.z()>0 && p.z()<3),
            "paddle clear of a burning bank");
        Ground shore = start().fill(4,6,-2,-2,-2,2,STONE).fill(4,6,-1,-1,-2,2,AtlasCell.WATER)
            .fill(6,6,-1,-1,-1,-1,STONE).fill(9,16,-1,-1,-2,2,STONE);
        Result leave = shore.go(14,0,0);
        check(leave.end()==End.FOUND && uses(leave,Way.LEAP),"leave the river before a gap");
        for(int i=1;i<leave.pads().size();i++) if(leave.pads().get(i).way()==Way.LEAP)
            check(leave.pads().get(i-1).y()==0,"prefer to jump from a dry lip");
    }

    private static void closed() {
        Ground g = start().fill(20, 25, -1, -1, -3, 3, STONE);
        Result r = g.go(22, 0, 0);
        check(r.end() == End.CLOSED && r.pads().isEmpty(), "no way");
        Ground wide = new Ground().fill(-150, 150, -1, -1, -150, 150, STONE);
        check(wide.go(100, 40, 100).end() == End.LIMIT, "gives up in time");
    }

    private static void flight() {
        check(AtlasBody.flight(0) == 12 && AtlasBody.flight(1) > 6 && AtlasBody.flight(1.3) == 0, "how long a jump lasts");
        AtlasBody b = new AtlasBody(start());
        check(b.sweep(.5, 0, .5, 2.5, 0, .5) == 0, "level");
        check(b.sweep(.5, 0, .5, 6.5, 0, .5) < 0, "over the edge");
    }

    /** Whatever ground there is, every place on the way holds a wolf and every leap is open. */
    private static void random() {
        Random random = new Random(7);
        int found = 0;
        for (int run = 0; run < 300; run++) {
            Ground g = start();
            for (int i = 0; i < 260; i++) {
                int x = random.nextInt(18) - 1, y = random.nextInt(5) - 3, z = random.nextInt(13) - 6;
                if (Math.abs(x) < 2 && Math.abs(z) < 2) continue;
                g.fill(x, x, y, y, z, z, random.nextInt(9) == 0 ? AtlasCell.HOT : random.nextInt(5) == 0 ? SLAB : STONE);
            }
            Result r = g.go(12 + random.nextInt(4), random.nextInt(3) - 1, random.nextInt(9) - 4);
            if (r.end() != End.FOUND) continue;
            found++;
            AtlasBody body = new AtlasBody(g);
            for (int i = 1; i < r.pads().size(); i++) {
                Pad a = r.pads().get(i - 1), b = r.pads().get(i);
                check(body.free(b.x(), b.z(), b.y(), b.y() + .85), "room at every place");
                check(!Double.isNaN(body.floorAt(b.x(), b.z(), b.y() - .1, b.y() + .1)), "ground at every place");
                if (b.way() == Way.LEAP)
                    check(body.arc(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), AtlasBody.flight(b.y() - a.y())),
                        "open leaps in terrain " + run + " from " + a + " to " + b);
                check(a.y() - b.y() <= 3.01, "no fall that hurts");
            }
        }
        check(found > 40, "enough ways to check: " + found);
    }
}
