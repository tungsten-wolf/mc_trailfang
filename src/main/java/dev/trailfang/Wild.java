package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Steerable;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Guards that look after themselves (personality.wild, off by default). A team whose bags run low sends some
 * of its wolves to hunt, and a team that lost wolves raises one pup for each of them. The pup takes over the
 * empty post when it is grown. Food that lies about nearby is picked up whether or not they are hungry.
 *
 * <p>Guarding comes first: nobody leaves while an enemy is about, and somebody always stays, except where a
 * wolf is all alone. Wolves that follow their owner are left to the owner. See {@link WildChunks} for the
 * chunks this keeps loaded.
 */
final class Wild implements Listener {
    /** Pieces of food in the bag of each wolf, on average: below the first they hunt, until the second. */
    static final int LOW = 4, ENOUGH = 8;
    private static final Set<EntityType> PREY = Set.of(EntityType.COW, EntityType.PIG, EntityType.SHEEP, EntityType.CHICKEN, EntityType.RABBIT);
    private static final int EVERY = 100;
    /** After the last trouble, before anybody leaves. */
    private static final int CALM = 600;
    /** How long a camp may keep chunks loaded after the last fight, and how long it waits then. */
    static final int AWAKE = 6000, REST = 24000;
    /** A hunt, one attempt to find a partner, and the time that partners spend together. */
    private static final int HUNT = 1200, COURT = 400, TOGETHER = 60, GATHER = 400;
    /** How far they go for food on the ground, and how close it has to be to a player to be that player's. */
    private static final double SCENT = 32, DROPPED = 6, MOUTH = 1.5;
    private static final int REFUSED = 2400;
    private static final double ENEMY = 64, STRANGER = 48, HOUSEHOLD = 32, HANDLED = 8;
    private static final double FIT = 0.6, WELL = 0.9;
    /** Animals looked at in one search, and how far up and down. */
    private static final int LOOK = 24, HEIGHT = 16;

    /** A team as long as it needs something. */
    static final class Camp {
        boolean hungry;
        long calm, until = -1, rest, courted;
        /** Chunks of the spiral that were asked for. */
        int asked;
        List<Companion> team = List.of();
    }

    private final TrailFang app;
    final Losses losses;
    final WildChunks chunks;
    final Exile exile;
    final Vendetta vendetta;
    private final NamespacedKey heirKey;
    private final Map<UUID, Camp> camps = new HashMap<>();
    /** Animals that could not be reached, or that something protects. */
    private final Map<Entity, Long> refused = new WeakHashMap<>();
    private Companion hunter;
    private LivingEntity quarry;
    private Wolf mother;
    private Losses.Post inherited;
    private Exile.Row brood;
    private Wolf born;
    private boolean running;

    Wild(TrailFang app) {
        this.app = app;
        this.heirKey = new NamespacedKey(app, "heir");
        this.losses = new Losses(app.getDataFolder().toPath().resolve("wild.txt"), app.getLogger());
        this.chunks = new WildChunks(app);
        this.exile = new Exile(app, this.chunks, this.losses);
        this.vendetta = new Vendetta(app, app.getDataFolder().toPath().resolve("vendetta.txt"));
    }

    // -------------------------------------------------------------- every tick

    /** Before the wolves decide. */
    void tick(long now) {
        if (!this.app.cfg.wild) {
            if (this.running) this.stop();
            return;
        }
        this.running = true;
        this.exile.tick(now);
        this.vendetta.tick(now);
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (c.errand != null) this.step(c, now);
            // The server hardly moves animals without a player around. Seated ones do not mind.
            if (c.sitHome != null && !c.wolf.isSitting()) PlatformBridge.wake(c.wolf);
        }
        if (now % 20 == 0) this.chunks.renew();
        if (now % EVERY == 0) {
            this.heirs();
            this.plan(now);
            this.refused.values().removeIf(until -> until <= now);
            this.losses.save();
        }
    }

    private void stop() {
        this.running = false;
        this.vendetta.stop();
        this.exile.stop();
        for (Companion c : this.app.pets.values()) if (c.errand != null) this.finish(c);
        for (Camp camp : new HashSet<>(this.camps.values())) this.chunks.release(camp);
        this.camps.clear();
        this.losses.save();
        this.vendetta.save();
    }

    void close() {
        this.chunks.close();
        this.losses.save();
        this.vendetta.save();
    }

    /** The goal for home takes over. */
    void finish(Companion c) {
        c.errand = null;
        c.sitAlertUntil = Math.min(c.sitAlertUntil, this.app.time);
    }

    private void refuse(Entity e, long now) {
        this.refused.put(e, now + REFUSED);
    }

    boolean refuses(Entity e) {
        return this.refused.getOrDefault(e, 0L) > this.app.time;
    }

    private boolean fitForErrand(Companion c) {
        return c.sitHome != null && c.free() && c.focus == null && c.wolf.getTarget() == null && !c.retreating && c.app.time >= c.recallUntil
            && c.wolf.getHealth() / c.maxHP() > c.app.cfg.retreat;
    }

    private void step(Companion c, long now) {
        Errand e = c.errand;
        if (e.raid != null) {
            if (!c.free() || c.sitHome == null) c.errand = null;
            else c.sitAlertUntil = now + 5;
            return;
        }
        if (e.place != null) {
            if (!c.free() || c.sitHome == null) c.errand = null;
            else this.exile.run(c, now);
            if (c.errand != null) c.sitAlertUntil = now + 5;
            return;
        }
        if (!this.fitForErrand(c) || now < e.camp.calm || now - e.since > (e.hunt ? HUNT : e.meal != null ? GATHER : COURT)) {
            this.finish(c);
            return;
        }
        if (e.meal != null) {
            this.gather(c, e, now);
            if (c.errand != null) c.sitAlertUntil = now + 5;
            return;
        }
        if (e.hunt) this.hunt(c, e, now);
        else this.court(c, e, now);
        if (c.errand != null) {
            c.sitAlertUntil = now + 5;
            PlatformBridge.wake(e.to);
        }
    }

    // -------------------------------------------------------------- hunting

    private void hunt(Companion c, Errand e, long now) {
        double range = this.app.cfg.wildRange + 8;
        boolean gone = !e.to.isValid() || e.to.isDead() || this.refused.containsKey(e.to) || !huntable(e.to)
            || e.to.getWorld() != c.wolf.getWorld() || e.to.getLocation().distanceSquared(c.sitHome) > range * range;
        if (!gone && e.stuck(c.wolf.getLocation().distance(e.to.getLocation()), now)) {
            this.refuse(e.to, now);
            gone = true;
        }
        if (!gone) return;
        Animals next = this.room(c) && hungry(e.camp.hungry, food(e.camp.team), e.camp.team.size(), this.app.cfg.capacity) ? this.prey(c.sitHome, now) : null;
        if (next == null) this.finish(c);
        else e.turn(next, now);
    }

    // -------------------------------------------------------------- food on the ground

    /** Food that nobody is about to pick up. Every kind that heals a wolf counts, not only what followers take. */
    private boolean edible(Companion c, Item item) {
        if (!item.isValid() || item.isDead() || item.getPickupDelay() > 0 || !item.canMobPickup() || this.refuses(item)
            || item.getOwner() != null && !item.getOwner().equals(c.ownerId)) return false;
        return c.bag.accepts(item.getItemStack(), false) > 0;
    }

    private boolean someones(Companion c, Item item) {
        for (Player p : item.getWorld().getNearbyPlayers(item.getLocation(), DROPPED))
            if (!p.getUniqueId().equals(c.ownerId) && p.getGameMode() != GameMode.SPECTATOR && !p.isDead()) return true;
        return false;
    }

    private Item meal(Companion c, Location from, Set<Item> taken) {
        if (!this.room(c)) return null;
        Item best = null;
        double least = Double.MAX_VALUE;
        for (Item item : Reputation.station(c).getWorld().getNearbyEntitiesByType(Item.class, Reputation.station(c), SCENT, HEIGHT / 2.0, SCENT)) {
            if (taken.contains(item) || !item.isTicking() || !this.edible(c, item)) continue;
            Location at = item.getLocation();
            // More food is worth a longer way.
            double cost = at.distance(from) - 2 * Math.min(6, item.getItemStack().getAmount());
            if (cost >= least || !Landing.safeStep(at) || this.someones(c, item)) continue;
            least = cost;
            best = item;
        }
        return best;
    }

    private Set<Item> claimed() {
        Set<Item> all = new HashSet<>();
        for (Companion c : this.app.pets.values()) if (c.errand != null && c.errand.meal != null) all.add(c.errand.meal);
        return all;
    }

    private void gather(Companion c, Errand e, long now) {
        Location here = c.wolf.getLocation();
        boolean over = !this.edible(c, e.meal);
        if (!over) {
            Location at = e.meal.getLocation();
            if (Math.abs(at.getY() - here.getY()) <= MOUTH && OwnerIntent.horizontalSquared(at, here) <= MOUTH * MOUTH && c.wolf.hasLineOfSight(e.meal)) {
                if (!this.swallow(c, e.meal)) this.refuse(e.meal, now);
                over = true;
            } else if (e.stuck(here.distance(at), now)) {
                this.refuse(e.meal, now);
                over = true;
            }
        }
        if (!over) return;
        Item next = this.meal(c, here, this.claimed());
        if (next == null) this.finish(c);
        else c.errand = new Errand(e.camp, next, now);
    }

    private boolean swallow(Companion c, Item item) {
        ItemStack stack = item.getItemStack();
        int part = c.bag.accepts(stack, false);
        if (part <= 0 || !new EntityPickupItemEvent(c.wolf, item, stack.getAmount() - part).callEvent() || !item.isValid()) return false;
        // Whoever listened may have changed it.
        stack = item.getItemStack();
        part = Math.min(part, c.bag.accepts(stack, false));
        if (part <= 0) return false;
        c.bag.accept(stack.asQuantity(part), false);
        c.wolf.playPickupItemAnimation(item, part);
        c.wolf.getWorld().playSound(c.wolf.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.45F, 1.2F);
        if (part >= stack.getAmount()) item.remove();
        else item.setItemStack(stack.asQuantity(stack.getAmount() - part));
        return true;
    }

    /** Half of a team at most. */
    static int gatherers(int wolves) {
        return Math.max(1, wolves / 2);
    }

    private void sendGatherers(Camp camp, Location home, long now) {
        int out = 0;
        for (Companion c : camp.team) if (!c.wolf.isSitting()) out++;
        int most = gatherers(camp.team.size());
        if (out >= most || camp.team.size() == 1 && this.stranger(camp.team.getFirst(), home)) return;
        Set<Item> taken = this.claimed();
        for (Companion c : camp.team) {
            if (out >= most) return;
            if (c.errand != null || !c.wolf.isSitting() || !Reputation.ready(c) || c.wolf.getHealth() / c.maxHP() < FIT || !c.wolf.isTicking()) continue;
            Item item = this.meal(c, c.wolf.getLocation(), taken);
            if (item == null) continue;
            this.send(c, new Errand(camp, item, now), now);
            if (c.errand == null) continue;
            taken.add(item);
            out++;
        }
    }

    /** Bags that hold less than that are never expected to be fuller than full. */
    static boolean hungry(boolean already, int food, int wolves, int capacity) {
        return food < wolves * Math.min(already ? ENOUGH : LOW, already ? capacity : (capacity + 1) / 2);
    }

    private boolean room(Companion c) {
        return !c.bag.locked() && c.bag.count() < this.app.cfg.capacity;
    }

    private static int food(List<Companion> team) {
        int total = 0;
        for (Companion c : team) if (c.bag.hasFood()) total += c.bag.count();
        return total;
    }

    /** How many of a team may leave. */
    static int hunters(int wolves) {
        return wolves < 4 ? 1 : 2;
    }

    /** Animals that show no sign of belonging to anybody. Whether they are fenced in takes longer to find out. */
    static boolean huntable(Animals a) {
        // Paper can still return a ticking animal during its death animation.
        // Counting it here would let the pack eat into the last two survivors.
        return !a.isDead() && a.isValid() && PREY.contains(a.getType()) && a.isAdult()
            && a.customName() == null && !a.isLeashed() && !a.isInsideVehicle() && a.getPassengers().isEmpty()
            && !a.isInvulnerable() && !a.isLoveMode() && a.hasAI() && a.getScoreboardTags().isEmpty()
            && !(a instanceof Steerable s && s.hasSaddle())
            && !(a instanceof Sheep s && (s.isSheared() || !NATURAL.contains(s.getColor())));
    }

    /** Colours of sheep that nobody has dyed. */
    private static final Set<DyeColor> NATURAL = Set.of(DyeColor.WHITE, DyeColor.BLACK, DyeColor.GRAY, DyeColor.LIGHT_GRAY, DyeColor.BROWN, DyeColor.PINK);

    /** The closest animal that may be hunted, or null. */
    private Animals prey(Location home, long now) {
        double range = this.app.cfg.wildRange;
        List<Animals> seen = new ArrayList<>(home.getWorld().getNearbyEntitiesByType(Animals.class, home, range, HEIGHT, range,
            a -> huntable(a) && a.isTicking() && a.getLocation().distanceSquared(home) <= range * range));
        seen.sort(Comparator.comparingDouble(a -> a.getLocation().distanceSquared(home)));
        Pen pen = Pen.in(home.getWorld());
        Map<EntityType, List<Animals>> free = new HashMap<>();
        for (Animals a : seen.subList(0, Math.min(LOOK, seen.size()))) {
            Location at = a.getLocation();
            if (!pen.keeps(at.getBlockX(), at.getBlockY(), at.getBlockZ())) free.computeIfAbsent(a.getType(), k -> new ArrayList<>()).add(a);
        }
        return free.values().stream().filter(kind -> kind.size() > this.app.cfg.wildSpare).flatMap(kind -> {
                // Others may be after some of these already. Hunting the same one together is fine.
                List<Animals> chased = kind.stream().filter(this::chased).toList();
                return (kind.size() - chased.size() > this.app.cfg.wildSpare ? kind : chased).stream();
            }).filter(a -> !this.refused.containsKey(a) && !handled(a))
            .min(Comparator.comparingDouble(a -> a.getLocation().distanceSquared(home))).orElse(null);
    }

    private boolean chased(Animals a) {
        for (Companion c : this.app.pets.values()) if (c.errand != null && c.errand.hunt && c.errand.to == a) return true;
        return false;
    }

    /** Somebody is feeding or leading it, or at least would not like to see it die. */
    private static boolean handled(Animals a) {
        for (Player p : a.getWorld().getNearbyPlayers(a.getLocation(), HANDLED)) if (p.getGameMode() != GameMode.SPECTATOR) return true;
        return false;
    }

    void bite(Companion c, LivingEntity prey) {
        this.hunter = c;
        this.quarry = prey;
        double before = prey.getHealth();
        try {
            c.wolf.attack(prey);
        } finally {
            this.hunter = null;
            this.quarry = null;
        }
        this.vendetta.bitten(c, prey);
        // Another plugin protects it.
        if (!prey.isDead() && prey.getHealth() >= before && prey.getNoDamageTicks() == 0) this.refuse(prey, this.app.time);
    }

    /** Whether this is the bite of a hunter, which nothing else here allows. */
    boolean permits(Companion c, LivingEntity victim) {
        return this.hunter == c && this.quarry == victim;
    }

    /** The meat goes into the bag of the hunter. Everything else, and what does not fit, stays where it fell. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void killed(EntityDeathEvent event) {
        Companion c = this.hunter;
        if (c == null || event.getEntity() != this.quarry) return;
        for (Iterator<ItemStack> it = event.getDrops().iterator(); it.hasNext(); ) {
            ItemStack stack = it.next();
            int part = stack == null || stack.isEmpty() ? 0 : c.bag.accepts(stack, false);
            if (part == 0) continue;
            c.bag.accept(stack.asQuantity(part), false);
            Location mouth = c.wolf.getEyeLocation();
            c.wolf.getWorld().spawnParticle(Particle.ITEM, mouth, 6, 0.1, 0.06, 0.1, 0.03, stack.asQuantity(1));
            c.wolf.getWorld().playSound(mouth, Sound.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.3F, 1.4F);
            if (part == stack.getAmount()) it.remove();
            else stack.setAmount(stack.getAmount() - part);
        }
    }

    // -------------------------------------------------------------- losses and pups

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void lost(EntityDeathEvent event) {
        if (!this.app.cfg.wild || !(event.getEntity() instanceof Wolf w)) return;
        Companion c = this.app.pet(w);
        if (c == null || this.app.dummies.isDummy(c.ownerId)) return;
        if (event.getDamageSource().getCausingEntity() instanceof Player p && p.getUniqueId().equals(c.ownerId)) return;
        EntityDamageEvent last = w.getLastDamageCause();
        if (last != null && last.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (event.getDamageSource().getCausingEntity() instanceof Player p) this.vendetta.owe(c.ownerId, p.getUniqueId(), Vendetta.LIFE);
        Camp camp = this.camps.get(w.getUniqueId());
        if (camp != null) camp.calm = Math.max(camp.calm, this.app.time + CALM);
        this.exile.fell(c);
        // One in hiding leaves the post that it would have gone back to.
        if (c.exile != null) {
            if (!c.exile.extra()) this.losses.add(c.exile.post());
            return;
        }
        // A pup leaves the post that it would have taken.
        Losses.Post heir = this.heir(w);
        Location post = Reputation.station(c);
        if (heir != null) {
            if (heir.owner().equals(c.ownerId)) this.losses.add(heir);
        } else if (post != null && w.isAdult()) this.losses.add(Losses.Post.at(c.ownerId, post));
    }

    /** A death settles everything. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fallen(PlayerDeathEvent event) {
        if (!this.app.cfg.wild || !(event.getDamageSource().getCausingEntity() instanceof Wolf w)) return;
        Companion c = this.app.pet(w);
        if (c != null) this.vendetta.settle(c.ownerId, event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageByEntityEvent event) {
        if (!this.app.cfg.wild || !(event.getEntity() instanceof Wolf w) || this.app.pet(w) == null) return;
        if (CombatRules.source(event.getDamager()) instanceof Player p) this.exile.struck(p, event.getDamage(), event.getCause() == EntityDamageEvent.DamageCause.PROJECTILE);
    }

    /** The post that a pup was to take over. In hiding it is kept with everything else. */
    Losses.Post inheritance(Wolf w) {
        Losses.Post post = this.heir(w);
        w.getPersistentDataContainer().remove(this.heirKey);
        return post;
    }

    private Losses.Post heir(Wolf w) {
        String row = w.getPersistentDataContainer().get(this.heirKey, PersistentDataType.STRING);
        if (row == null) return null;
        try {
            return Losses.Post.decode(row);
        } catch (IllegalArgumentException ex) {
            w.getPersistentDataContainer().remove(this.heirKey);
            return null;
        }
    }

    private static boolean parent(Companion c) {
        return c.wolf.isAdult() && c.wolf.canBreed() && c.bag.hasFood() && c.wolf.getHealth() / c.maxHP() >= WELL;
    }

    private void court(Companion c, Errand e, long now) {
        Companion mate = e.to instanceof Wolf w ? this.app.pet(w) : null;
        if (mate == null || mate.errand == null || mate.errand.to != c.wolf) {
            this.finish(c);
            return;
        }
        if (e.together < 0 && c.wolf.getLocation().distanceSquared(mate.wolf.getLocation()) <= Errand.CLOSE * Errand.CLOSE) e.together = now;
        if (e.together >= 0 && (now - e.together) % 20 == 0) Cue.hearts(c.wolf, 1);
        if (e.together < 0 || now - e.together < TOGETHER) return;
        this.finish(c);
        this.finish(mate);
        this.birth(c, mate);
    }

    private void birth(Companion c, Companion mate) {
        if (!parent(c) || !parent(mate)) return;
        this.brood = this.exile.growing(c) ? c.exile.child() : null;
        List<Losses.Post> empty = this.brood != null ? List.of() : this.empty(c.ownerId, c.sitHome);
        if (this.brood == null && empty.isEmpty()) return;
        this.mother = c.wolf;
        this.inherited = this.brood != null ? null : empty.getFirst();
        this.born = null;
        try {
            if (!PlatformBridge.breed(c.wolf, mate.wolf) || this.born == null) return;
        } finally {
            this.mother = null;
        }
        Wolf pup = this.born;
        if (this.inherited != null) this.losses.remove(this.inherited);
        c.bag.spend();
        mate.bag.spend();
        // Seated, it waits here. Otherwise it would run after its owner and never see the post.
        AiTimer.later(this.app, 2, () -> {
            if (pup.isValid()) this.sit(pup, true);
        });
    }

    /** The last word about a pup: it is certain to be born now. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void breed(EntityBreedEvent event) {
        if (this.mother == null || event.getMother() != this.mother && event.getFather() != this.mother || !(event.getEntity() instanceof Wolf pup)) return;
        if (this.brood != null) this.exile.write(pup, this.brood);
        else pup.getPersistentDataContainer().set(this.heirKey, PersistentDataType.STRING, this.inherited.encode());
        this.born = pup;
    }

    void sit(Wolf w, boolean seated) {
        this.app.syncingPack = true;
        try {
            w.setSitting(seated);
        } finally {
            this.app.syncingPack = false;
        }
    }

    private boolean taken(Losses.Post post) {
        for (Companion c : this.app.pets.values()) {
            Location at = c.ownerId.equals(post.owner()) && c.wolf.isValid() ? Reputation.station(c) : null;
            if (at != null && c.wolf.isAdult() && post.near(at, 1)) return true;
        }
        return false;
    }

    /** Posts of this household that nobody has filled in the meantime. */
    private List<Losses.Post> empty(UUID owner, Location at) {
        List<Losses.Post> posts = new ArrayList<>(this.losses.near(owner, at, HOUSEHOLD));
        posts.removeIf(p -> this.taken(p) && this.losses.remove(p));
        return posts;
    }

    /** Grown pups go to their post. */
    private void heirs() {
        for (Companion c : List.copyOf(this.app.pets.values())) {
            Wolf w = c.wolf;
            if (!w.isAdult() || !w.isTicking() || !w.getPersistentDataContainer().has(this.heirKey, PersistentDataType.STRING)) continue;
            Losses.Post post = this.heir(w);
            boolean waits = post != null && w.isSitting() && post.owner().equals(c.ownerId) && post.near(w.getLocation(), HOUSEHOLD * 2);
            if (waits && !Reputation.ready(c)) continue;
            // An owner who made it stand up or took it along has other plans.
            w.getPersistentDataContainer().remove(this.heirKey);
            if (!waits || this.taken(post)) continue;
            this.sit(w, false);
            if (w.isSitting()) continue;
            c.setSitHome(post.in(w.getWorld()));
        }
    }

    // -------------------------------------------------------------- who needs what

    private void plan(long now) {
        Set<Squad> seen = new HashSet<>();
        Set<Camp> alive = new LinkedHashSet<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (!c.wolf.isValid() || !c.wolf.isAdult() || Reputation.station(c) == null || this.app.dummies.isDummy(c.ownerId)) continue;
            Squad squad = Squad.of(c);
            if (!seen.add(squad) || squad.members.isEmpty()) continue;
            Camp camp = null;
            for (Companion m : squad.members) if (camp == null) camp = this.camps.get(m.wolf.getUniqueId());
            if (camp == null || alive.contains(camp)) camp = new Camp();
            for (Companion m : squad.members) this.camps.put(m.wolf.getUniqueId(), camp);
            camp.team = List.copyOf(squad.members);
            alive.add(camp);
            this.plan(camp, now);
        }
        this.camps.values().removeIf(camp -> {
            if (alive.contains(camp)) return false;
            this.chunks.release(camp);
            return true;
        });
    }

    private void plan(Camp camp, long now) {
        List<Companion> team = camp.team;
        Location home = Reputation.station(team.getFirst());
        boolean danger = false, out = false;
        for (Companion c : team) {
            danger |= c.inCombat() || c.wolf.getTarget() != null || c.retreating || c.hasNearbyHostilePlayer(ENEMY) || this.exile.near(c, ENEMY) != null;
            out |= !c.wolf.isSitting();
        }
        if (danger) camp.calm = now + CALM;
        camp.hungry = hungry(camp.hungry, food(team), team.size(), this.app.cfg.capacity);
        // The food of a wolf that is all alone is no use for a pup.
        Companion first = team.getFirst();
        boolean hidden = first.exile != null;
        boolean bereaved = team.size() > 1 && (hidden ? this.exile.growing(first) : !this.empty(first.ownerId, home).isEmpty());
        this.keepAwake(camp, home, danger, camp.hungry || bereaved, out, now);
        if (danger || now < camp.calm) return;
        this.sendGatherers(camp, home, now);
        if (camp.hungry) this.sendHunters(camp, home, now);
        if (bereaved && now >= camp.courted) this.pair(camp, now);
    }

    private void keepAwake(Camp camp, Location home, boolean danger, boolean need, boolean out, long now) {
        if (camp.until < 0) {
            if (need && now >= camp.rest) {
                camp.until = now + AWAKE;
                camp.asked = 0;
            } else if (camp.team.getFirst().exile == null) return;
        }
        if (danger && camp.until >= 0) camp.until = Math.max(camp.until, now + AWAKE);
        // Whoever is still out finds the way home first.
        boolean hidden = camp.team.getFirst().exile != null;
        if (camp.until >= 0 && (!need || now >= camp.until) && !out) {
            if (need) camp.rest = now + REST;
            camp.until = -1;
            this.chunks.release(camp);
            // The hideout itself stays loaded, or the pups would never grow. Exile ends that after a while.
            if (!hidden) return;
        }
        for (Companion c : camp.team) {
            Location seat = Reputation.station(c);
            if (seat != null) this.chunks.hold(camp, WildChunks.region(seat));
        }
    }

    /** One more ring of chunks around the post, as long as there is nothing to hunt in those before. */
    private void widen(Camp camp, Location home) {
        if (camp.until < 0) return;
        int reach = (this.app.cfg.wildRange + 15) / 16, most = (2 * reach + 1) * (2 * reach + 1);
        Roster.Region centre = WildChunks.region(home);
        for (int n = 0; n < 4 && camp.asked < most; n++) {
            int[] d = WildChunks.spiral(camp.asked);
            if (!this.chunks.widen(camp, new Roster.Region(centre.world(), centre.x() + d[0], centre.z() + d[1]))) return;
            camp.asked++;
        }
    }

    private void sendHunters(Camp camp, Location home, long now) {
        int out = 0;
        for (Companion c : camp.team) if (!c.wolf.isSitting()) out++;
        int most = hunters(camp.team.size());
        if (out >= most) return;
        if (camp.team.size() == 1 && this.stranger(camp.team.getFirst(), home)) return;
        List<Companion> ready = new ArrayList<>();
        for (Companion c : camp.team)
            if (c.errand == null && c.wolf.isSitting() && Reputation.ready(c) && c.wolf.getHealth() / c.maxHP() >= FIT && this.room(c) && c.wolf.isTicking()) ready.add(c);
        if (ready.isEmpty()) return;
        Animals prey = this.prey(home, now);
        if (prey == null) {
            this.widen(camp, home);
            return;
        }
        // Those with the emptiest bags go, and among them the fittest.
        ready.sort(Comparator.comparingInt((Companion c) -> c.bag.count()).thenComparingDouble(c -> -c.wolf.getHealth() / c.maxHP()));
        for (Companion c : ready.subList(0, Math.min(most - out, ready.size()))) this.send(c, new Errand(camp, prey, true, now), now);
    }

    private boolean stranger(Companion c, Location home) {
        for (Player p : home.getWorld().getNearbyPlayers(home, STRANGER)) if (Reputation.guard(c, p)) return true;
        return false;
    }

    private void send(Companion c, Errand errand, long now) {
        c.leavePost(now);
        if (c.wolf.isSitting()) return;
        c.errand = errand;
    }

    private void pair(Camp camp, long now) {
        List<Companion> able = new ArrayList<>();
        for (Companion c : camp.team) if (c.errand == null && c.wolf.isSitting() && Reputation.ready(c) && parent(c)) able.add(c);
        if (able.size() < 2) return;
        Companion a = able.getFirst();
        Location at = a.wolf.getLocation();
        Companion b = able.stream().skip(1).min(Comparator.comparingDouble(c -> c.wolf.getLocation().distanceSquared(at))).orElseThrow();
        camp.courted = now + CALM;
        this.send(a, new Errand(camp, b.wolf, false, now), now);
        this.send(b, new Errand(camp, a.wolf, false, now), now);
    }
}
