package dev.trailfang;

import io.papermc.paper.event.block.BlockBreakProgressUpdateEvent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.block.data.Openable;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/** A short, voluntary step out of an actual block interaction. No new movement goal. */
final class WorkSpace implements Listener {
    private static final Map<Player, Job> jobs = new WeakHashMap<>();
    private static final Map<Companion, Step> steps = new WeakHashMap<>();
    private record Stride(Location at,long tick) {}
    private static final Map<Player,Stride> strides=new WeakHashMap<>();
    private final TrailFang app;

    private WorkSpace(TrailFang app) { this.app = app; }

    static void install(TrailFang app) {
        AiTimer.listen(app, new WorkSpace(app));
        AiTimer.listen(app, new Enclosure(app));
        Yield yield = new Yield(app);
        AiTimer.listen(app, yield);
        AiTimer.listen(app, new Douse(app, yield));
        AiTimer.listen(app, new Station(app));
    }

    static final class Job {
        final UUID world;
        final Vector block;
        long time,cracked=-1;
        boolean open, tunnel, mining, dug, built, aim, aborted, passage, cliff;
        Job(UUID world, Vector block, long time) {
            this.world = world;
            this.block = block;
            this.time = time;
        }

        boolean matches(Block b) {
            return world.equals(b.getWorld().getUID()) && b.getX() == block.getBlockX()
                    && b.getY() == block.getBlockY() && b.getZ() == block.getBlockZ();
        }

        boolean active(long now, Location eye) {
            if (aborted || now < time || now - time >= 24) return false;
            Vector ray = block.clone().subtract(eye.toVector());
            double length = ray.length();
            return length > .01 && length <= 6.5 && eye.getDirection().dot(ray) >= .80 * length;
        }

        /** In the very place of the block. That is in the way even behind blocks that hide the wolf. */
        boolean covers(BoundingBox body) {
            return body.overlaps(BoundingBox.of(block, .5, .5, .5));
        }

        boolean blocks(Vector eye, BoundingBox body) {
            if (covers(body)) return true;
            if (passage && body.overlaps(BoundingBox.of(block,.51,1.5,.51))) return true;
            if (passage) {
                Vector lane=block.clone().subtract(eye).setY(0);
                double distance=lane.length();
                if(distance>.01 && body.clone().expand(.34,.1,.34).rayTrace(
                        eye.clone().setY(body.getCenterY()),lane,distance+1.15)!=null)return true;
            }
            Vector ray = block.clone().subtract(eye);
            double length = ray.length();
            if (length < .01) return false;
            BoundingBox box = body.clone().expand(.18, .12, .18);
            return box.contains(eye) || box.rayTrace(eye, ray, length) != null;
        }
    }

    private void record(Player p, Block b, boolean mining) {
        if (p == null || app.pets.isEmpty() || b.getWorld() != p.getWorld()) return;
        Vector center = new Vector(b.getX() + .5, b.getY() + .5, b.getZ() + .5);
        Job job = new Job(b.getWorld().getUID(), center, app.time);
        job.mining = job.dug = mining;
        jobs.put(p, job);
    }

    private void build(Player p, Block b) {
        record(p, b, false);
        Job job = jobs.get(p);
        if (job != null && job.matches(b)) job.built = true;
    }

    private record Aim(Block cell, long since) {}
    private static final Map<Player, Aim> aims = new WeakHashMap<>();
    /** How long the owner looks at one free place with a block in hand before a wolf there makes room. */
    private static final long AIM = 8;

    /** The next block, before the first click. Only when a wolf of the owner is in the way of it. */
    private static Job aiming(Player owner, List<Companion> pack, long now) {
        if (now % 4 != 0 || pack.isEmpty()) return null;
        ItemStack held = owner.getInventory().getItemInMainHand();
        Block cell = null;
        if (block(held) && !owner.isFlying() && !owner.isInsideVehicle()) {
            RayTraceResult hit = owner.rayTraceBlocks(5);
            if (hit != null && hit.getHitBlock() != null && hit.getHitBlockFace() != null) cell = hit.getHitBlock().getRelative(hit.getHitBlockFace());
        }
        Aim aim = aims.get(owner);
        if (cell == null) {
            if (aim != null) aims.remove(owner);
            return null;
        }
        if (aim == null || !aim.cell.equals(cell)) {
            aims.put(owner, new Aim(cell, now));
            return null;
        }
        if (now - aim.since < AIM) return null;
        Job job = new Job(cell.getWorld().getUID(), cell.getLocation().toVector().add(new Vector(.5, .5, .5)), now);
        job.built = job.aim = true;
        Vector eye = owner.getEyeLocation().toVector();
        for (Companion c : pack) {
            if (!c.wolf.isSitting() && c.wolf.getLocation().distanceSquared(owner.getLocation()) < 36 && job.blocks(eye, c.wolf.getBoundingBox())) {
                jobs.put(owner, job);
                return job;
            }
        }
        return null;
    }

    private static boolean block(ItemStack held) {
        return !InteractionGuard.isAir(held) && held.getType().isBlock() && held.getType().isSolid();
    }

    /** A block in hand and a place for it in reach: the owner looks at that place, and does not call the wolf in front of it. */
    static boolean placing(Player owner) {
        return aims.containsKey(owner) && block(owner.getInventory().getItemInMainHand());
    }

    static boolean doorway(Material m) {
        String name=m.name();
        return name.endsWith("_DOOR") || name.endsWith("_FENCE_GATE");
    }

    static boolean task(Material m) {
        String n=m.name();
        return n.endsWith("_SHULKER_BOX") || n.endsWith("_ANVIL") || n.endsWith("_TRAPDOOR") ||
                n.endsWith("_CHEST") || n.endsWith("_CANDLE_CAKE") || switch (m) {
            case CHEST, ENDER_CHEST, BARREL, SHULKER_BOX, CRAFTING_TABLE, FURNACE, SMOKER, BLAST_FURNACE,
                 HOPPER, DISPENSER, DROPPER, ANVIL, GRINDSTONE, STONECUTTER, ENCHANTING_TABLE, BREWING_STAND,
                 SMITHING_TABLE, LOOM, CARTOGRAPHY_TABLE, LECTERN, BEACON, COMPOSTER, CRAFTER, FARMLAND,
                 WHEAT, CARROTS, POTATOES, BEETROOTS, SWEET_BERRY_BUSH, NETHER_WART, COCOA, PUMPKIN_STEM,
                 MELON_STEM, TORCHFLOWER_CROP, PITCHER_CROP, CAVE_VINES, CAVE_VINES_PLANT -> true;
            default -> false;
        };
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void using(PlayerInteractEvent event) {
        Block b=event.getClickedBlock();
        if(event.getAction()!=Action.RIGHT_CLICK_BLOCK || b==null ||
                event.useInteractedBlock()==Event.Result.DENY || app.pets.isEmpty())return;
        boolean door=doorway(b.getType());
        if(!door && !task(b.getType()))return;
        Player p=event.getPlayer();
        record(p,b,false);
        Job job=jobs.get(p);
        if(job!=null && job.matches(b)) job.passage=door;
    }

    // A naturally open door need not produce an interaction event. Only
    // check for one immediately ahead while the player actually walks there.
    private static Job crossing(Player owner,List<Companion> pack,long now) {
        if(pack.isEmpty() || now%3!=0 || owner.isSneaking() || owner.isFlying() ||
                owner.isInWater() || owner.isInsideVehicle()) return null;
        Location at=owner.getLocation();
        Stride before=strides.put(owner,new Stride(at,now));
        Vector motion=owner.getVelocity().setY(0);
        if(before!=null && before.at.getWorld()==at.getWorld() && now-before.tick==3){
            Vector shift=at.toVector().subtract(before.at.toVector()).setY(0);
            if(shift.lengthSquared()<.0225 || shift.lengthSquared()>4)return null;
            motion=shift;
        }
        if(motion.lengthSquared()<.006)return null;
        Vector look=at.getDirection().setY(0);
        if(look.lengthSquared()<.04 || look.normalize().dot(motion.normalize())<.46)return null;
        for(double distance:new double[]{.8,1.65}) {
            Location ahead=at.clone().add(motion.clone().multiply(distance));
            if(!Traversal.loaded(ahead))continue;
            Block b=ahead.getBlock();
            if(!doorway(b.getType()) || !(b.getBlockData() instanceof Openable open) || !open.isOpen())continue;
            Job j=new Job(owner.getWorld().getUID(),b.getLocation().add(.5,1.2,.5).toVector(),now);
            j.passage=true;
            jobs.put(owner,j);
            return j;
        }
        return null;
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void placed(BlockPlaceEvent event) {
        if (!event.canBuild()) return;
        build(event.getPlayer(), event.getBlockPlaced());
        if (event.getBlockPlaced().isSolid()) BuildSite.placed(event.getPlayer(), event.getBlockPlaced(), app.time);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void obstructed(BlockCanBuildEvent event) {
        // An occupied cell can prevent BlockPlaceEvent altogether. Never override permission.
        if (!event.isBuildable()) build(event.getPlayer(), event.getBlock());
    }
    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void mining(BlockDamageEvent event) { record(event.getPlayer(), event.getBlock(), true); }

    @EventHandler(priority=EventPriority.MONITOR)
    public void progress(BlockBreakProgressUpdateEvent event) {
        if (!(event.getEntity() instanceof Player p) || !(event.getProgress() > 0)) return;
        Job job = jobs.get(p);
        if (job != null && job.mining && !job.aborted && job.matches(event.getBlock())) {
            if(job.cracked<0)job.cracked=app.time;
            job.time = app.time;
        }
    }

    /** Digging, building or using a chest right now, with eyes and hands on that. */
    static boolean busy(Player p, long now) {
        Job job = jobs.get(p);
        return job != null && !job.passage && !job.aim && job.world.equals(p.getWorld().getUID()) && now - job.time < (job.mining ? 5 : 12)
                && job.active(now, p.getEyeLocation());
    }

    // A visible crack in the supporting block is also a cue for a sentry.
    // Starting a swing or holding a tool never produces one by itself.
    static boolean cracking(Player p,Location at,long t) {
        Job job=jobs.get(p);
        return job!=null && job.mining && !job.aborted && job.cracked>=0 && job.cracked<t &&
                t-job.time<=3 && job.world.equals(at.getWorld().getUID()) &&
                job.block.getBlockX()==at.getBlockX() && job.block.getBlockZ()==at.getBlockZ() &&
                job.block.getBlockY()==at.getBlockY()-1 && job.active(t,p.getEyeLocation());
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void aborted(BlockDamageAbortEvent event) {
        Job job = jobs.get(event.getPlayer());
        if (job != null && job.mining && job.matches(event.getBlock())) job.aborted = true;
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void broken(BlockBreakEvent event) {
        record(event.getPlayer(), event.getBlock(), false);
        Job job = jobs.get(event.getPlayer());
        if (job != null && job.matches(event.getBlock())) job.dug = true;
    }
    @EventHandler public void quit(PlayerQuitEvent event) { jobs.remove(event.getPlayer()); strides.remove(event.getPlayer()); aims.remove(event.getPlayer()); Campaign.clear(event.getPlayer()); Quiet.clear(event.getPlayer()); }
    @EventHandler public void changed(PlayerChangedWorldEvent event) { jobs.remove(event.getPlayer()); strides.remove(event.getPlayer()); aims.remove(event.getPlayer()); Campaign.clear(event.getPlayer()); Quiet.clear(event.getPlayer()); }

    static final class Step {
        Location spot;
        Job work;
        long until, next, last;
        void cancel() { spot = null; }
        void assign(Companion c, long now) {
            last = now;
            c.rest.spot = spot;
        }
    }

    // Called before Rest.tick. Never retain a ground destination as a water/shore goal.
    static void clear(Companion c) {
        if (c.aside != null) c.aside.release(c);
        Quiet.release(c);
        Station.release(c);
        if (steps.isEmpty()) return;
        Step step = steps.get(c);
        if (step == null) return;
        if (c.rest.spot == step.spot) c.rest.spot = null;
        else step.cancel(); // another goal already took over
        if (c.app.time >= step.next) steps.remove(c);
    }

    // In the open, a single mining action used to send every nearby wolf behind the
    // owner for 48 ticks. Leave real tunnel and shaft handling to the existing code.
    static Vector direction(Vector original, Player p, TrailFang app) {
        Job job = jobs.get(p);
        return job != null && (job.open && !job.tunnel || job.aborted) && app.time - job.time < 48
                && job.world.equals(p.getWorld().getUID()) ? null : original;
    }

    static boolean working(Player owner,long now) {
        Job job=jobs.get(owner);
        return job!=null && !job.passage && !job.aim && job.world.equals(owner.getWorld().getUID()) && job.active(now,owner.getEyeLocation());
    }

    /** Breaking blocks now or a moment ago, whichever way they look by now. */
    static boolean digging(Player owner, long now) {
        Job job = jobs.get(owner);
        return job != null && job.dug && !job.aborted && now - job.time < 40 && job.world.equals(owner.getWorld().getUID());
    }

    /** Breaking or placing blocks. The place the owner looks at is where the next one goes. */
    static boolean handsOn(Player owner, long now) {
        Job job = jobs.get(owner);
        return digging(owner, now) || job != null && job.built && now - job.time < 40 && job.world.equals(owner.getWorld().getUID());
    }

    static boolean available(Companion c, long now) {
        return Decision.optional(c,now) && !Offer.holds(c,now);
    }

    static void check(Player owner, List<Companion> pack, long now) {
        Passage.notice(owner, pack, now);
        for (Companion c : pack)
            if (c.aside != null && !c.aside.walk(c, owner, pack, now)) c.aside = null;
        // Food in hand ends the work: what the owner aims at now is a wolf.
        if (Offer.check(owner, pack, now)) jobs.remove(owner);
        Job job = jobs.get(owner);
        if (job == null || now - job.time >= 48 || !job.world.equals(owner.getWorld().getUID())) {
            if (job != null) jobs.remove(owner);
            job=crossing(owner,pack,now);
            if(job==null) job=aiming(owner,pack,now);
            if(job==null) {
                Call.check(owner, pack, now);
                Manners.rest(owner,pack,now);
                Quiet.rest(owner,pack,now);
                return;
            }
        }
        Location eye = owner.getEyeLocation();
        // The 48-tick mining history outlives the actual task. A stale job
        // must not hide the owner's next approach to an already open door.
        if(!job.active(now,eye)) {
            Job door=crossing(owner,pack,now);
            if(door!=null)job=door;
            else if((door=aiming(owner,pack,now))!=null)job=door;
        }
        if (pack.isEmpty() || !job.active(now, eye) || owner.isInWater()
                || owner.isFlying() || owner.isGliding() || owner.isInsideVehicle()) {
            Call.check(owner, pack, now);
            Manners.rest(owner, pack, now);
            return;
        }
        TrailFang app = pack.getFirst().app;
        Location origin = owner.getLocation();
        // Low rooms count as tunnels too. A block that is being placed still needs its room there.
        job.tunnel = !job.passage && Terrain.inTunnel(origin);
        job.open = app.activeShaft(owner) == null && (job.built || !job.tunnel);
        job.cliff=job.open && !job.passage && (edge(origin) ||
                edge(new Location(origin.getWorld(),job.block.getX(),origin.getY(),job.block.getZ())));
        Vector from = eye.toVector();
        boolean obstructed = false;
        boolean planned = false;
        // Stagger the search budget fairly, even when the same first wolves stay blocked.
        int count = pack.size(), first = Math.floorMod(now, count);
        for (int i = 0; i < count; i++) {
            Companion c = pack.get((first + i) % count);
            Wolf w = c.wolf;
            if (w.getWorld() != owner.getWorld()) continue;
            Location at = w.getLocation();
            if (at.distanceSquared(origin) > 36) continue;
            boolean blocking = job.blocks(from, w.getBoundingBox()) ||
                    job.cliff && at.distanceSquared(origin)<2.89 && edge(at);
            obstructed |= blocking;
            if (!job.open) continue;
            Step step = steps.get(c);
            if(step!=null && step.work!=job && (step.work==null ||
                    !step.work.world.equals(job.world) || step.work.passage!=job.passage ||
                    !step.work.block.equals(job.block))) {
                // Don't inherit a different job's cooldown or its destination.
                step.cancel();
                step.next=now;
            }
            if (step != null && step.spot != null && step.last != now-1) step.cancel();
            if (!blocking && (step == null || step.spot == null)) continue;
            if (!available(c, now)) {
                if (step != null) step.cancel();
                continue;
            }
            if (step != null && step.spot != null) {
                Location to = step.spot;
                if (now >= step.until || to.getWorld() != w.getWorld() || at.distanceSquared(to) < .28
                        || at.distanceSquared(to) > 5 || obstructs(w, job, from, at, to)
                        || job.cliff && (edge(to) || to.distanceSquared(origin)<3.24 || Traversal.walk(c,at,to,true)==null)
                        || !safe(c, at, to, origin) || occupied(w, to)) step.cancel();
                else step.assign(c, now);
                continue;
            }
            if (step != null && now < step.next && job.built && lean(w, job, from, at)) continue;
            if (planned || step != null && now < step.next || !job.covers(w.getBoundingBox()) && !owner.hasLineOfSight(w)) continue;
            planned = true; // at most one new search per owner per tick
            step = steps.computeIfAbsent(c, ignored -> new Step());
            step.work=job;
            step.spot = choose(c, job, from, at, origin, pack);
            step.next = now + (step.spot == null ? 10 : job.built ? 20 : 32) + Math.floorMod(w.getEntityId(), 5);
            if (step.spot != null) {
                step.until = now + 16;
                step.assign(c, now);
            }
        }
        // A short gap resets Call.fixed. A normal uninterrupted gaze still takes 40 ticks.
        if (!obstructed || owner.getTargetEntity(18, false) instanceof Wolf target
                && !job.blocks(from, target.getBoundingBox())) Call.check(owner, pack, now);
        // Hours of work are no reason to leave the others in a corner.
        Manners.rest(owner, pack, now);
    }

    /** No free place beside it, for example at the end of a wall with another wolf behind. A paw over the edge of the
     * owner's block still has room in the middle of the wolf's own block. Too short a way for a path. */
    private static boolean lean(Wolf w, Job job, Vector eye, Location at) {
        Location middle = at.toBlockLocation().add(.5, 0, .5);
        middle.setY(at.getY());
        return at.distanceSquared(middle) > .0025 && !obstructs(w, job, eye, at, middle) && !w.collidesAt(middle)
                && !w.getPathfinder().hasPath() && Precision.steer(w, middle, Pace.WALK);
    }

    private static boolean obstructs(Wolf wolf, Job job, Vector eye, Location at, Location to) {
        BoundingBox body = wolf.getBoundingBox().clone().shift(to.toVector().subtract(at.toVector()));
        return job.blocks(eye, body.expand(.18));
    }

    private static boolean occupied(Wolf w, Location to) {
        return !to.getWorld().getNearbyLivingEntities(to, .85, .8, e -> e != w).isEmpty();
    }

    private static boolean safe(Companion c, Location at, Location to, Location owner) {
        double follow = Math.min(5, c.app.cfg.followDistance);
        double gap = owner.distanceSquared(to);
        if (gap < 1.44 || gap >= follow*follow || Math.abs(at.getY() - to.getY()) > .51) return false;
        // No corner-cutting over a newly mined hole, even if the far block is solid.
        if (at.getBlockX() != to.getBlockX() && at.getBlockZ() != to.getBlockZ()) {
            Location x = to.clone(), z = to.clone();
            x.setX(at.getX());
            z.setZ(at.getZ());
            if (!Landing.platform(x) || !Landing.platform(z)) return false;
        }
        return Pack.safe(c, to) && !Landing.touchesSculk(to)
                && (!(Traversal.special(at)||Traversal.special(to)) || Traversal.walk(c,at,to,true)!=null)
                && Footing.clear(at, to) && c.motion.safePath(at, to) && !c.wolf.collidesAt(to);
    }

    private static final int[][] NEIGHBORS = {{1,0},{0,1},{-1,0},{0,-1},{1,1},{-1,1},{-1,-1},{1,-1}};

    // A gap in the surface is not a cliff unless the column stays open.
    private static boolean edge(Location at) {
        if(!Traversal.loaded(at) || at.getBlockY()<at.getWorld().getMinHeight()+4)return false;
        for(int i=0;i<4;i++) {
            Location p=at.clone().add(NEIGHBORS[i][0],0,NEIGHBORS[i][1]);
            if(!Traversal.loaded(p))return true;
            int gap=0;
            while(gap<4 && p.subtract(0,1,0).getBlock().isPassable())gap++;
            if(gap==4)return true;
        }
        return false;
    }

    private static Location choose(Companion c, Job job, Vector eye, Location at,
                                   Location origin, List<Companion> pack) {
        Wolf w = c.wolf;
        Location best = null;
        double cost = Double.POSITIVE_INFINITY;
        double dx = job.block.getX() - eye.getX(), dz = job.block.getZ() - eye.getZ();
        double length = Math.hypot(dx, dz);
        int seed = Math.floorMod(w.getEntityId(), 4);
        // A wolf in the owner's block may have no adjacent centre at 1.8m.
        // Only after all eight fail, try four more centres on the same floor.
        for (int n = 0; n < NEIGHBORS.length + (job.cliff ? 4 : 0); n++) {
            if(n==8 && best!=null)break;
            int radius=n<8?1:2;
            int[] d = NEIGHBORS[(n & 4) + ((n + seed) & 3)];
            Location to = at.toBlockLocation().add(.5 + radius*d[0], 0, .5 + radius*d[1]);
            double distance = at.distanceSquared(to);
            // Favor the side of the work line instead of walking farther down it.
            double along = length < .01 ? 0 : Math.abs((to.getX()-at.getX())*dx + (to.getZ()-at.getZ())*dz)/length;
            double score = distance + .85*along + (Manners.poor(to) ? 1 : 0);
            if (distance > (radius==1?4:5) || distance < .36 || score >= cost) continue;
            if (job.cliff && (edge(to) || to.distanceSquared(origin)<3.24 || Traversal.walk(c,at,to,true)==null))continue;
            if (obstructs(w, job, eye, at, to) || !safe(c, at, to, origin)) continue;
            if (!w.hasLineOfSight(to.clone().add(0, .5, 0)) || occupied(w, to)) continue;
            boolean reserved = false;
            for (Companion other : pack) {
                if (other == c) continue;
                Location spot = other.rest.spot;
                Step existing = steps.get(other);
                if (spot == null && existing != null && existing.last >= c.app.time-1) spot = existing.spot;
                if (spot != null && spot.getWorld() == to.getWorld() && spot.distanceSquared(to) < 1.21) {
                    reserved = true;
                    break;
                }
            }
            if (reserved) continue;
            cost = score;
            best = to;
        }
        return best;
    }
}
