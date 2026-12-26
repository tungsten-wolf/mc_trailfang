package lab;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Single opt-in practice opponent. No arena regeneration, block edits or player inventory edits. */
public final class TrailSpar extends JavaPlugin implements Listener {
    private static final String NAME = "TrailSparBot";
    private GuardLabRaider bot;
    private Player owner;
    private Location centre;
    private Random rng;
    private long seed;
    private int ticks, received, dealt, bites;
    private String done;

    @Override public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::play, 1, 1);
    }

    @Override public void onDisable() { stop("플러그인 종료"); }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 0 || args.length > 2) return false;
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "status" -> sender.sendMessage(bot == null ? "진행 중인 대련이 없습니다." : score());
            case "stop" -> {
                if (bot == null) sender.sendMessage("진행 중인 대련이 없습니다.");
                else if (sender == owner || sender.isOp()) stop("대련을 중지했습니다.");
                else sender.sendMessage("대련 당사자 또는 관리자가 중지할 수 있습니다.");
            }
            case "start" -> {
                if (!(sender instanceof Player p) || p.getGameMode() != GameMode.SURVIVAL || p.isDead()) {
                    sender.sendMessage("살아 있는 서바이벌 플레이어가 실행하세요.");
                    return true;
                }
                if (bot != null || Bukkit.getPlayerExact(NAME) != null) {
                    sender.sendMessage("이미 대련 중이거나 봇 이름이 사용 중입니다.");
                    return true;
                }
                if (!p.getWorld().getPVP()) {
                    sender.sendMessage("PvP가 허용된 연습 월드에서만 시작합니다.");
                    return true;
                }
                try { seed = args.length == 2 ? Long.parseLong(args[1]) : ThreadLocalRandom.current().nextLong(); }
                catch (NumberFormatException invalid) { return false; }
                start(p);
            }
            default -> { return false; }
        }
        return true;
    }

    private void start(Player p) {
        centre = p.getLocation();
        rng = new Random(seed);
        double yaw = Math.toRadians(centre.getYaw());
        Location at = null;
        for (double turn : new double[]{0, .60, -.60, 1.2, -1.2}) {
            at = ground(-Math.sin(yaw + turn) * 8, Math.cos(yaw + turn) * 8);
            if (at != null && GuardLabRoute.line(centre, at)) break;
            at = null;
        }
        if (at == null) {
            p.sendMessage("앞쪽 약 8칸에 안전한 자리가 없습니다. 탁 트인 연습장에서 다시 시도하세요.");
            centre = null;
            return;
        }
        ticks = received = dealt = bites = 0;
        done = null;
        owner = p;
        try {
            bot = new GuardLabRaider(NAME, at.setDirection(centre.toVector().subtract(at.toVector())),
                    p, rng, false, () -> ground(rng.nextInt(37) - 18, rng.nextInt(37) - 18));
            bot.player.addScoreboardTag("trailspar.bot");
            p.sendMessage("대련 시작 · " + bot.style.label + " · 번호 " + seed +
                    " · 실제 피해와 장비 소모가 있습니다. /trailspar stop 으로 종료하세요.");
        } catch (ReflectiveOperationException | RuntimeException failure) {
            getLogger().log(Level.WARNING, "Could not create practice opponent", failure);
            stop("봇 초기화 실패");
            p.sendMessage("봇을 부르지 못했습니다. Paper 26.4 호환성을 확인하세요.");
        }
    }

    private Location ground(double dx, double dz) {
        var w = centre.getWorld();
        int x = Location.locToBlock(centre.getX() + dx), z = Location.locToBlock(centre.getZ() + dz);
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return null;
        for (int dy : new int[]{0, 1, -1, -2}) {
            int y = centre.getBlockY() + dy;
            if (y <= w.getMinHeight() || y + 1 >= w.getMaxHeight() || !GuardLabRoute.stands(w, x, y, z)) continue;
            Location spot = new Location(w, x + .5, y, z + .5);
            if (w.getWorldBorder().isInside(spot) && w.getNearbyLivingEntities(spot, .7, 1.5, .7).isEmpty())
                return spot;
        }
        return null;
    }

    private boolean withOwner(Entity e) {
        return e == owner || e instanceof Wolf w && owner.getUniqueId().equals(w.getOwnerUniqueId()) && !w.isSitting();
    }

    private boolean outside(Player p) {
        return !p.isOnline() || p.isDead() || p.getWorld() != centre.getWorld() ||
                p.getLocation().distanceSquared(centre) > 32 * 32;
    }

    private void play() {
        if (bot == null) return;
        if (done != null || ++ticks > 1800 || outside(owner) || outside(bot.player) ||
                owner.getGameMode() != GameMode.SURVIVAL || !owner.getWorld().getPVP()) {
            stop(done == null ? "대련 시간 또는 범위 종료" : done);
            return;
        }
        List<Wolf> pack = owner.getWorld().getNearbyEntitiesByType(Wolf.class, owner.getLocation(), 24).stream()
                .filter(w -> w.isValid() && withOwner(w)).toList();
        try { bot.tick(pack); }
        catch (ReflectiveOperationException | RuntimeException failure) {
            getLogger().log(Level.WARNING, "Practice opponent stopped", failure);
            stop("대련 종료");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protect(EntityDamageByEntityEvent e) {
        if (bot == null) return;
        Entity victim = e.getEntity(), source = e.getDamageSource().getCausingEntity();
        if (source != bot.player && victim != bot.player) return;
        if (done != null || !withOwner(source == bot.player ? victim : source)) {
            e.setCancelled(true);
            return;
        }
        // Stop the bout on a would-be lethal exchange. Environmental hazards remain real.
        if (victim instanceof LivingEntity living && e.getFinalDamage() >= living.getHealth()) {
            e.setCancelled(true);
            done = victim == bot.player ? "연습 상대가 항복했습니다." : "치명타 직전에 중지했습니다.";
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void scoreHit(EntityDamageByEntityEvent e) {
        if (bot == null || e.getFinalDamage() <= 0) return;
        if (e.getDamager() == bot.player && e.getEntity() == owner) {
            received++;
            bot.landed();
        } else if (e.getEntity() == bot.player) {
            if (e.getDamager() instanceof Wolf w && withOwner(w)) {
                bites++;
                bot.bitten(w);
            } else if (e.getDamageSource().getCausingEntity() == owner) dealt++;
        }
    }

    @EventHandler public void death(PlayerDeathEvent e) {
        if (bot != null && e.getEntity() == bot.player) {
            e.getDrops().clear();
            e.setDroppedExp(0);
            done = "연습 상대 사망";
        }
    }
    @EventHandler public void leave(PlayerQuitEvent e) {
        if (e.getPlayer() == owner) stop("접속 종료");
        else if (bot != null && e.getPlayer() == bot.player) done = "봇 연결 종료";
    }
    @EventHandler public void change(PlayerChangedWorldEvent e) {
        if (e.getPlayer() == owner) stop("월드 이동");
    }

    private String score() {
        return "번호 " + seed + " · " + bot.style.label + " · " + ticks / 20 + "초 · 내 피격 " + received +
                " · 내 타격 " + dealt + " · 늑대 물기 " + bites;
    }

    private void stop(String message) {
        GuardLabRaider last = bot;
        Player p = owner;
        String stats = last == null ? "" : score();
        bot = null;
        owner = null;
        centre = null;
        if (last == null) return;
        try { last.body.leave(); }
        catch (ReflectiveOperationException | RuntimeException ex) {
            getLogger().log(Level.WARNING, "Could not remove practice opponent", ex);
            if (last.player.isOnline()) last.player.kick();
        }
        if (p.isOnline()) p.sendMessage(message + " · " + stats);
    }
}
