package probe;

import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/** What a pack is for: keeping an attacker off the owner, or off a post, and then going back.
 * A bite makes the attacker turn to that wolf for a moment, as a player would. It is never
 * pushed, so the result shows arrival, not knockback. Bites themselves are not the score. */
public final class DefenseChecks extends DuelChecks {
    private static final double WALK = .2159, SPRINT = .2806;
    private static final int LEAVE = 120, GONE = 200;
    private int run, ownerHits, beforeBite, wolfHits, defended, firstBite, firstOwnerHit, swing, busy, seated;
    private double x;
    private Wolf biter;

    private boolean post() { return scene.startsWith("post"); }
    @Override boolean guarding() { return post(); }

    @Override void prepare() {
        resetScene();
        if (++run == 1) {
            fill(-31, 31, FLOOR, FLOOR + 4, -12, 12, Material.AIR);
            fill(-31, 31, FLOOR - 2, FLOOR - 1, -12, 12, Material.GRASS_BLOCK);
        }
        ownerHits = beforeBite = wolfHits = defended = swing = busy = 0;
        firstBite = firstOwnerHit = seated = -1;
        biter = null;
        boolean chase = scene.startsWith("chase");
        x = chase ? -16 : post() ? 14.5 : 18.5;
        owner.place(chase ? -12 : post() ? -28 : .5, FLOOR, .5, true);
        enemy.place(x, FLOOR, .5, true);
        int count = scene.endsWith("3") ? 3 : 1;
        for (int i = 0; i < count; i++) {
            double at = chase ? -23.5 : post() ? .5 : -9.5;
            var start = new Location(world, at - (post() ? 0 : i * 1.2), FLOOR, .5 + (post() ? new double[]{0, 2, -2}[i] : 0));
            pack.add(world.spawn(start, Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(post() ? Bukkit.getOfflinePlayer(guardOwner) : owner.bukkit);
                w.setSitting(post());
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                w.setHealth(400);
            }));
        }
    }

    @Override void play() throws Exception {
        double pace = scene.contains("Sprint") ? SPRINT : WALK;
        boolean chase = scene.startsWith("chase");
        // The owner walks away from a faster attacker, or stands still.
        double ox = chase ? Math.min(20, -12 + .8 * WALK * Math.max(0, t - 5)) : post() ? -28 : .5;
        owner.place(ox, FLOOR, .5, true);
        if (t == 5) hostile();
        double goal = post() ? 2.5 : ox + (chase ? -2 : 2);
        boolean leaving = post() && t >= LEAVE;
        if (leaving) x = t < GONE ? Math.min(26, x + pace) : 400;
        else if (t > 5 && busy <= 0 && Math.abs(goal - x) > .01) x += Math.clamp(goal - x, -pace, pace);
        enemy.place(x, FLOOR, .5, true);
        if (busy > 0) busy--;
        if (swing > 0) swing--;
        var me = enemy.bukkit.getLocation();
        Wolf near = biter;
        if (post() && !leaving) for (Wolf w : pack)
            if (near == null || w.getLocation().distanceSquared(me) < near.getLocation().distanceSquared(me)) near = w;
        if (leaving) enemy.look(enemy.bukkit.getEyeLocation().add(6, 0, 0));
        else if (near != null && (post() || busy > 0)) {
            enemy.look(near.getLocation().add(0, .42, 0));
            if (swing == 0 && near.getLocation().distance(me) < 3) { enemy.bukkit.attack(near); swing = 13; }
        } else {
            enemy.look(owner.bukkit.getEyeLocation());
            if (swing == 0 && Math.abs(ox - x) < 2.9) {
                if (firstOwnerHit < 0) firstOwnerHit = t;
                owner.bukkit.setNoDamageTicks(0);
                owner.bukkit.damage(1, enemy.bukkit);
                ownerHits++;
                if (firstBite < 0) beforeBite++;
                swing = 13;
            }
        }
        if (post() && t > GONE && seated < 0 && pack.stream().allMatch(Wolf::isSitting)) seated = t - GONE;
        if (Boolean.getBoolean("trace") && t % 10 == 0) for (Wolf w : pack) log(String.format(java.util.Locale.ROOT,
                "track %s %d wolf %.2f,%.2f target %s sit %s attacker %.2f owner %.2f", scene, t, w.getX(), w.getZ(),
                w.getTarget() == null ? "-" : w.getTarget().getName(), w.isSitting(), x, ox));
        if (t >= (post() ? 600 : 300)) {
            log("result " + String.join(",", scene, "" + run, "" + firstOwnerHit, "" + firstBite, "" + beforeBite,
                    "" + ownerHits, "" + wolfHits, "" + defended, "" + seated, "" + ports));
            cleanUp();
        }
    }

    private void hostile() throws Exception {
        for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            if (post()) {
                var home = c.getClass().getDeclaredMethod("setSitHome", Location.class);
                home.setAccessible(true);
                home.invoke(c, w.getLocation());
            }
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, enemy.bukkit.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageByEntityEvent e) {
        if (scene == null || e.getFinalDamage() <= 0) return;
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) wolfHits++;
        if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            defended++;
            if (firstBite < 0) firstBite = t;
            biter = (Wolf) e.getDamager();
            busy = 14;
        }
    }
}
