package dev.trailfang;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

final class DummyCommand implements BasicCommand {
    private static final List<String> PLAYER_SUBS = List.of("wolves", "trust", "transfer");
    private static final List<String> ADMIN_SUBS = List.of("wolves", "trust", "transfer", "status", "reload", "diagnostics", "cleanup", "dummy");
    private static final List<String> TRUST_SUBS = List.of("add", "remove", "list");
    private static final List<String> CLEANUP_MODES = List.of("all", "attributes", "standing");
    private static final List<String> SUBS = List.of("spawn", "wolf", "armor", "sit", "stand", "hostile", "wary", "clear");
    private static final List<String> ARMORS = List.of("none", "vanilla", "leather", "copper", "gold", "chainmail", "turtle", "iron", "diamond", "netherite");

    private record PendingTransfer(UUID wolfId, UUID targetId, long expiresAt) {}

    private final TrailFang app;
    private final Map<UUID, PendingTransfer> pendingTransfers = new HashMap<>();
    /** Sender name and mode of a reputation wipe that was announced, with the tick at which the offer ends. */
    private final Map<String, Long> pendingWipes = new HashMap<>();

    DummyCommand(TrailFang app) {
        this.app = app;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        // Regular players can use /tf wolves, /tf trust, /tf transfer; admin subcommands check isAdmin(sender).
        return true;
    }

    /** /wolves, which is /tf wolves by a shorter name. */
    BasicCommand wolves() {
        return new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                DummyCommand.this.execute(source, under(args));
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                return DummyCommand.this.suggest(source, under(args.length == 0 ? new String[]{""} : args));
            }
        };
    }

    private static String[] under(String[] args) {
        String[] all = new String[args.length + 1];
        all[0] = "wolves";
        System.arraycopy(args, 0, all, 1, args.length);
        return all;
    }

    private static boolean isAdmin(CommandSender sender) {
        return sender.isOp() || sender.hasPermission("trailfang.admin");
    }

    static int parseCount(String raw, int def, int min, int max) {
        if (raw != null && !raw.isEmpty()) {
            try {
                return Math.clamp((long) Integer.parseInt(raw), min, max);
            } catch (NumberFormatException ex) {
                return def;
            }
        } else {
            return def;
        }
    }

    static double parseRadius(String raw) {
        if (raw != null && !raw.isEmpty()) {
            try {
                double v = Double.parseDouble(raw);
                return Double.isFinite(v) && v > 0.0 ? Math.min(256.0, v) : 0.0;
            } catch (NumberFormatException ex) {
                return 0.0;
            }
        } else {
            return 0.0;
        }
    }

    static String parseArmor(String raw) {
        if (raw != null && !raw.isEmpty()) {
            String normalized = raw.toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "none", "off", "bare", "없음", "해제" -> "none";
                case "vanilla", "wolf", "scute", "바닐라", "아르마딜로" -> "vanilla";
                case "leather", "가죽" -> "leather";
                case "copper", "구리" -> "copper";
                case "gold", "golden", "금" -> "gold";
                case "chainmail", "chain", "사슬" -> "chainmail";
                case "turtle", "turtle_scute", "거북", "거북인갑" -> "turtle";
                case "iron", "철" -> "iron";
                case "diamond", "dia", "다이아", "다이아몬드" -> "diamond";
                case "netherite", "네더라이트" -> "netherite";
                default -> null;
            };
        } else {
            return null;
        }
    }

    static String armorLabel(String canonical) {
        if (canonical == null || "none".equals(canonical)) {
            return LocaleText.msg("갑옷 없음", "No Armor");
        } else if ("vanilla".equals(canonical)) {
            return LocaleText.armorItemName("vanilla", "바닐라");
        }

        Armor.Tier t = Armor.tier(canonical);
        return t == null ? canonical : LocaleText.armorItemName(canonical, t.name());
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (args.length == 0) {
            usage(sender);
            return;
        }

        String root = args[0].toLowerCase(Locale.ROOT);
        switch (root) {
            case "wolves", "list", "locate" -> {
                if (args.length > 1 && "call".equalsIgnoreCase(args[1])) executeCall(sender, args, 2);
                else executeWolves(sender, args.length > 1 && "detail".equalsIgnoreCase(args[1]));
            }
            // Until 3.95 a command of its own. Whoever still types it gets the same.
            case "recall" -> executeCall(sender, args, 1);
            case "trust" -> executeTrust(sender, args);
            case "untrust" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text(LocaleText.msg("사용법: /tf untrust <플레이어>", "Usage: /tf untrust <player>"), NamedTextColor.YELLOW));
                } else {
                    executeTrust(sender, new String[]{"trust", "remove", args[1]});
                }
            }
            case "transfer" -> executeTransfer(sender, args);
            case "status" -> {
                if (!requireAdmin(sender)) return;
                executeStatus(sender);
            }
            case "reload" -> {
                if (!requireAdmin(sender)) return;
                executeReload(sender);
            }
            case "diagnostics", "diag" -> {
                if (!requireAdmin(sender)) return;
                executeDiagnostics(sender);
            }
            case "cleanup" -> {
                if (!requireAdmin(sender)) return;
                executeCleanup(sender, args.length >= 2 ? args[1] : "");
            }
            case "dummy" -> {
                if (!requireAdmin(sender)) return;
                executeDummy(sender, args);
            }
            default -> usage(sender);
        }
    }

    private static boolean requireAdmin(CommandSender sender) {
        if (!isAdmin(sender)) {
            sender.sendMessage(Component.text(LocaleText.msg("권한이 없습니다.", "You do not have permission."), NamedTextColor.RED));
            return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Player QoL Commands: /tf wolves, /tf trust, /tf transfer
    // -------------------------------------------------------------------------
    private static String wolfDisplayName(Wolf w, int index) {
        try {
            Component custom = w.customName();
            if (custom != null) {
                String plain = PlainTextComponentSerializer.plainText().serialize(custom);
                if (!plain.isBlank()) return plain;
            }
        } catch (RuntimeException ignored) {
        }
        return "#" + index;
    }

    private String wolfStateLabel(Companion c, Player owner) {
        Wolf w = c.wolf;
        if (Vendetta.raiding(c)) return LocaleText.msg("복수하러 나감", "On a raid");
        if (c.exile != null && c.exile.need() <= 1) return LocaleText.msg("복수를 마치고 돌아오는 중", "Returning from a raid");
        if (c.exile != null) return LocaleText.msg("숨어서 세력을 키우는 중", "Hiding and growing in number");
        if (w.isSitting()) {
            return LocaleText.msg("앉음", "Sitting");
        }
        if (w.getTarget() != null || c.focus != null) return LocaleText.msg("전투", "Combat");
        if (c.seekingOwnerForCare(owner)) return LocaleText.msg("부상(도움 요청)", "Low HP");
        if (c.errand != null) return c.errand.hunt ? LocaleText.msg("사냥", "Hunting") : c.errand.meal != null ? LocaleText.msg("먹이 줍기", "Gathering food") : LocaleText.msg("번식", "Breeding");
        if (c.sitHome != null) return LocaleText.msg("경비 대기", "Guarding");
        if (c.retreating) return LocaleText.msg("후퇴", "Retreating");
        return LocaleText.msg("추종", "Following");
    }

    /** Without a wolf this is the list, where every wolf that can come has a button. */
    private void executeCall(CommandSender sender, String[] args, int at) {
        if (args.length <= at || !(sender instanceof Player p)) executeWolves(sender, false);
        else this.app.roster.seats.start(p, args[at]);
    }

    private static Component callButton(UUID wolf, boolean follows) {
        String code = SeatRecall.code(wolf);
        return Component.space().append(SeatRecall.button("부르기", "Call", wolf.toString(),
            (follows ? "내 곁으로 부릅니다." : "일으켜서 내 곁으로 부릅니다.") + " (" + code + ")",
            (follows ? "Call it to your side." : "Let it stand up and come to your side.") + " (" + code + ")", NamedTextColor.GREEN));
    }

    private void executeWolves(CommandSender sender, boolean detail) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text(LocaleText.msg("플레이어만 사용할 수 있는 명령어입니다.", "This command can only be run by a player."), NamedTextColor.RED));
            return;
        }
        UUID ownerId = player.getUniqueId();
        Location ploc = player.getLocation();

        List<Companion> loaded = new ArrayList<>();
        Set<UUID> loadedIds = new HashSet<>();
        for (Companion c : this.app.pets.values()) {
            if (ownerId.equals(c.ownerId) && c.wolf.isValid() && !c.wolf.isDead()) {
                loaded.add(c);
                loadedIds.add(c.wolf.getUniqueId());
            }
        }
        loaded.sort(Comparator.comparingInt((Companion c) -> c.wolf.getWorld() == player.getWorld() ? 0 : 1)
            .thenComparingDouble(c -> c.wolf.getWorld() == player.getWorld()
                ? c.wolf.getLocation().distanceSquared(ploc)
                : Double.MAX_VALUE));

        if (detail) {
            player.sendMessage(Component.text(LocaleText.msg(
                "내 늑대의 판단 · 로드된 " + loaded.size() + "마리",
                "My wolves · " + loaded.size() + " loaded"), NamedTextColor.GOLD));
            int index = 1;
            for (Companion c : loaded) {
                String name = wolfDisplayName(c.wolf, index++);
                player.sendMessage(Component.text(name + " · HP " + (int)Math.ceil(c.wolf.getHealth()) + "/"
                    + Math.round(c.maxHP()) + " · " + c.observation.detail(c), NamedTextColor.AQUA));
            }
            return;
        }

        Map<UUID, Roster.Entry> rosterAll = this.app.roster != null ? this.app.roster.ownedEntries(ownerId) : Map.of();
        List<Map.Entry<UUID, Roster.Entry>> unloaded = new ArrayList<>();
        for (Map.Entry<UUID, Roster.Entry> e : rosterAll.entrySet()) {
            if (!loadedIds.contains(e.getKey())) {
                unloaded.add(e);
            }
        }

        int total = loaded.size() + unloaded.size();
        if (total == 0) {
            player.sendMessage(Component.text(
                LocaleText.msg("등록된 늑대가 없습니다.", "You do not have any tracked wolves."),
                NamedTextColor.YELLOW));
            this.reportGuards(player);
            return;
        }

        player.sendMessage(Component.text(
            LocaleText.msg(
                "=== 내 늑대 목록 (총 " + total + "마리 · 로드 " + loaded.size() + " / 언로드 " + unloaded.size() + ") ===",
                "=== Your Wolves (Total " + total + " · Loaded " + loaded.size() + " / Unloaded " + unloaded.size() + ") ==="
            ), NamedTextColor.GOLD));

        int idx = 1;
        int callable = 0;
        Wolf nearestBark = null;
        double nearestSq = Double.MAX_VALUE;
        for (Companion c : loaded) {
            Wolf w = c.wolf;
            Location wl = w.getLocation();
            String worldName = wl.getWorld() != null ? wl.getWorld().getName() : "?";
            String distText = "";
            if (wl.getWorld() == player.getWorld()) {
                double dSq = wl.distanceSquared(ploc);
                distText = String.format(Locale.ROOT, " (%.0fm)", Math.sqrt(dSq));
                if (dSq <= 96.0 * 96.0) {
                    try {
                        w.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 100, 0, false, false, false));
                        if (dSq < nearestSq && !w.isSilent()) {
                            nearestSq = dSq;
                            nearestBark = w;
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            String armorDesc = this.app.armor != null ? this.app.armor.describeArmor(w) : "-";
            int hp = (int) Math.ceil(w.getHealth());
            int maxHp = (int) Math.round(c.maxHP());
            int foodCnt = c.bag != null ? c.bag.count() : 0;
            int cap = this.app.cfg != null ? this.app.cfg.capacity : 32;
            String line = String.format(Locale.ROOT,
                "%s [%s · %s] %s (%d, %d, %d)%s | HP %d/%d | %s | %s %d/%d",
                wolfDisplayName(w, idx++),
                Team.label(w.getCollarColor()),
                wolfStateLabel(c, player),
                worldName, wl.getBlockX(), wl.getBlockY(), wl.getBlockZ(),
                distText,
                hp, maxHp,
                armorDesc,
                LocaleText.msg("먹이", "Food"),
                foodCnt, cap
            );
            Component row = Component.text(line, NamedTextColor.AQUA);
            if (this.app.roster != null && c.callable(player)) {
                callable++;
                row = row.append(callButton(w.getUniqueId(), !w.isSitting()));
            }
            player.sendMessage(row);
        }

        if (nearestBark != null) {
            nearestBark.getWorld().playSound(
                nearestBark.getLocation(),
                Voices.bark(nearestBark),
                SoundCategory.NEUTRAL, 0.7F, nearestBark.getSoundPitch()
            );
        }

        for (Map.Entry<UUID, Roster.Entry> e : unloaded) {
            Roster.Entry entry = e.getValue();
            World world = Bukkit.getWorld(entry.region().world());
            String worldName = world != null ? world.getName() : entry.region().world().toString().substring(0, 8);
            int approxX = (entry.region().x() << 4) + 8;
            int approxZ = (entry.region().z() << 4) + 8;
            String approxY = entry.section() == Roster.Entry.UNKNOWN ? "?" : "~" + ((entry.section() << 4) + 8);
            String name = entry.name().isEmpty() ? "#" + idx : entry.name();
            idx++;
            String state = entry.follows()
                ? LocaleText.msg("언로드·서있음", "Unloaded·Standing")
                : LocaleText.msg("언로드·앉음/대기", "Unloaded·Sitting");
            Component line = Component.text(
                name + " [" + state + "] " + worldName + " (~" + approxX + ", " + approxY + ", ~" + approxZ + ")",
                NamedTextColor.GRAY);
            if (this.app.roster.seats.dormant(e.getKey(), entry)) {
                callable++;
                line = line.append(callButton(e.getKey(), false));
            }
            player.sendMessage(line);
        }
        Component below = Component.empty();
        if (callable > 1) below = below.append(SeatRecall.button("모두 부르기 · " + callable + "마리", "Call all " + callable, "all",
            "앉아 있는 늑대도 모두 일어나 옵니다. 집을 지키던 늑대도 자리를 떠납니다.",
            "Sitting wolves stand up and come, too. Those that guard your home leave it.", NamedTextColor.GREEN)).append(Component.space());
        boolean running = this.app.roster != null && this.app.roster.seats.running(player);
        if (running) below = below.append(SeatRecall.cancel());
        if (callable > 1 || running) player.sendMessage(below);
        this.reportGuards(player);
    }

    private void reportGuards(Player player) {
        List<Component> lines = this.app.guardLog == null ? List.of() : this.app.guardLog.read(player.getUniqueId());
        if (lines.isEmpty()) return;
        player.sendMessage(Component.text(LocaleText.msg("=== 자리를 비운 사이 있었던 일 ===", "=== While you were away ==="), NamedTextColor.GOLD));
        for (Component line : lines) player.sendMessage(line);
    }

    private void executeTrust(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text(LocaleText.msg("플레이어만 사용할 수 있는 명령어입니다.", "This command can only be run by a player."), NamedTextColor.RED));
            return;
        }
        if (this.app.trust == null) {
            sender.sendMessage(Component.text(LocaleText.msg("신뢰 목록이 초기화되지 않았습니다.", "Trust list is not initialized."), NamedTextColor.RED));
            return;
        }
        UUID ownerId = player.getUniqueId();
        if (args.length == 1 || args[1].equalsIgnoreCase("list")) {
            List<TrustList.TrustedFriend> friends = this.app.trust.list(ownerId);
            if (friends.isEmpty()) {
                player.sendMessage(Component.text(
                    LocaleText.msg(
                        "등록된 신뢰 친구가 없습니다. (/tf trust add <플레이어>)",
                        "No trusted friends registered. (/tf trust add <player>)"
                    ), NamedTextColor.YELLOW));
                return;
            }
            player.sendMessage(Component.text(
                LocaleText.msg("=== 신뢰 친구 목록 (" + friends.size() + "명) ===", "=== Trusted Friends (" + friends.size() + ") ==="),
                NamedTextColor.GOLD));
            for (TrustList.TrustedFriend f : friends) {
                boolean online = Bukkit.getPlayer(f.id()) != null;
                player.sendMessage(Component.text(
                    " - " + f.name() + (online ? LocaleText.msg(" (온라인)", " (online)") : LocaleText.msg(" (오프라인)", " (offline)")),
                    online ? NamedTextColor.GREEN : NamedTextColor.GRAY));
            }
            return;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        String targetName;
        if ("add".equals(action) || "remove".equals(action) || "del".equals(action)) {
            if (args.length < 3) {
                player.sendMessage(Component.text(
                    LocaleText.msg("사용법: /tf trust <add|remove|list> [플레이어]", "Usage: /tf trust <add|remove|list> [player]"),
                    NamedTextColor.YELLOW));
                return;
            }
            targetName = args[2];
        } else {
            // Shorthand: /tf trust <player> -> add
            action = "add";
            targetName = args[1];
        }

        if ("add".equals(action)) {
            Player online = Bukkit.getPlayerExact(targetName);
            UUID friendId = online != null ? online.getUniqueId() : null;
            String friendName = online != null ? online.getName() : targetName;
            if (friendId == null) {
                OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(targetName);
                if (cached != null) {
                    friendId = cached.getUniqueId();
                    if (cached.getName() != null) friendName = cached.getName();
                }
            }
            if (friendId == null) {
                player.sendMessage(Component.text(
                    LocaleText.msg("플레이어를 찾을 수 없습니다: " + targetName, "Player not found: " + targetName),
                    NamedTextColor.RED));
                return;
            }
            if (ownerId.equals(friendId)) {
                player.sendMessage(Component.text(
                    LocaleText.msg("자기 자신은 등록할 수 없습니다.", "You cannot add yourself."),
                    NamedTextColor.YELLOW));
                return;
            }
            boolean added = this.app.trust.add(ownerId, friendId, friendName);
            this.app.forgiveTrusted(ownerId, friendId);
            if (added) {
                this.showBond(player, online, true);
                if (online == null) {
                    player.sendMessage(Component.text(
                        LocaleText.msg(friendName + "님을 신뢰 친구로 등록했습니다.", "Trusted " + friendName + "."),
                        NamedTextColor.GREEN));
                }
            } else {
                player.sendMessage(Component.text(
                    LocaleText.msg(friendName + "님은 이미 신뢰 목록에 있습니다.", friendName + " is already trusted."),
                    NamedTextColor.YELLOW));
            }
        } else {
            UUID friendId = this.app.trust.findTrustedByName(ownerId, targetName);
            if (friendId == null) {
                Player online = Bukkit.getPlayerExact(targetName);
                if (online != null) friendId = online.getUniqueId();
            }
            if (friendId != null && this.app.trust.remove(ownerId, friendId)) {
                Player online = Bukkit.getPlayer(friendId);
                this.showBond(player, online, false);
                if (online == null) {
                    player.sendMessage(Component.text(
                        LocaleText.msg(targetName + "님을 신뢰 친구에서 뺐습니다.", "No longer trusting " + targetName + "."),
                        NamedTextColor.GREEN));
                }
            } else {
                player.sendMessage(Component.text(
                    LocaleText.msg("신뢰 목록에 없는 플레이어입니다: " + targetName, "Player is not in your trusted list: " + targetName),
                    NamedTextColor.YELLOW));
            }
        }
    }

    /** Hearts or smoke over both players and the owner's nearby wolves. */
    private void showBond(Player owner, Player friend, boolean trusted) {
        Particle particle = trusted ? Particle.HEART : Particle.SMOKE;
        for (Player p : friend == null ? List.of(owner) : List.of(owner, friend)) {
            p.getWorld().spawnParticle(particle, p.getLocation().add(0.0, 2.1, 0.0), 5, 0.3, 0.2, 0.3, 0.0);
        }
        for (Companion c : this.app.pets.values()) {
            if (c.ownedBy(owner) && c.wolf.isValid() && c.wolf.getWorld() == owner.getWorld()
                && c.wolf.getLocation().distanceSquared(owner.getLocation()) <= 256.0) {
                if (trusted) {
                    Cue.hearts(c.wolf, 2);
                } else {
                    Cue.refuse(c.wolf);
                }
            }
        }
    }

    private void executeTransfer(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text(LocaleText.msg("플레이어만 사용할 수 있는 명령어입니다.", "This command can only be run by a player."), NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(Component.text(
                LocaleText.msg("사용법: 늑대를 바라본 상태에서 /tf transfer <플레이어>", "Usage: look at your wolf and run /tf transfer <player>"),
                NamedTextColor.YELLOW));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null || !target.isOnline()) {
            player.sendMessage(Component.text(
                LocaleText.msg("온라인 상태의 플레이어를 찾을 수 없습니다: " + args[1], "Online player not found: " + args[1]),
                NamedTextColor.RED));
            return;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(Component.text(
                LocaleText.msg("자기 자신에게는 이전할 수 없습니다.", "You cannot transfer a wolf to yourself."),
                NamedTextColor.YELLOW));
            return;
        }
        Entity looked = player.getTargetEntity(8, false);
        if (!(looked instanceof Wolf wolf) || !wolf.isTamed() || !player.getUniqueId().equals(wolf.getOwnerUniqueId())) {
            player.sendMessage(Component.text(
                LocaleText.msg(
                    "8블록 이내에서 자신이 길들인 늑대를 바라본 상태로 입력하세요.",
                    "Look directly at one of your tamed wolves within 8 blocks."
                ), NamedTextColor.YELLOW));
            return;
        }

        long now = this.app.time;
        this.pendingTransfers.values().removeIf(p -> p.expiresAt < now);
        PendingTransfer pending = this.pendingTransfers.get(player.getUniqueId());
        boolean explicitConfirm = args.length >= 3 && args[2].equalsIgnoreCase("confirm");
        boolean confirmed = pending != null
            && pending.wolfId.equals(wolf.getUniqueId())
            && pending.targetId.equals(target.getUniqueId())
            && pending.expiresAt >= now;

        if (!confirmed && !explicitConfirm) {
            this.pendingTransfers.put(player.getUniqueId(), new PendingTransfer(wolf.getUniqueId(), target.getUniqueId(), now + 300L));
            String armorDesc = this.app.armor != null ? this.app.armor.describeArmor(wolf) : "-";
            player.sendMessage(Component.text(
                LocaleText.msg(
                    "바라보는 늑대(" + wolfDisplayName(wolf, 1) + ", " + armorDesc + ")를 " + target.getName()
                        + "님에게 이전할까요? 15초 안에 /tf transfer " + target.getName() + " 를 한 번 더 입력하면 완료됩니다.",
                    "Transfer wolf (" + wolfDisplayName(wolf, 1) + ", " + armorDesc + ") to " + target.getName()
                        + "? Run /tf transfer " + target.getName() + " again within 15s to confirm."
                ), NamedTextColor.YELLOW));
            return;
        }

        this.pendingTransfers.remove(player.getUniqueId());
        // The hearts over the wolf are the success message.
        if (!this.app.transferWolf(wolf, player, target)) {
            player.sendMessage(Component.text(
                LocaleText.msg("늑대 소유권 이전에 실패했습니다.", "Failed to transfer wolf ownership."),
                NamedTextColor.RED));
        }
    }

    // -------------------------------------------------------------------------
    // Admin Commands: /tf status, /tf reload, /tf diagnostics, /tf cleanup, /tf dummy
    // -------------------------------------------------------------------------
    private void executeStatus(CommandSender sender) {
        Settings cfg = this.app.cfg;
        String version = "?";
        try {
            var meta = this.app.getPluginMeta();
            if (meta != null && meta.getVersion() != null) version = meta.getVersion();
        } catch (RuntimeException ignored) {
        }
        int totalPets = this.app.pets.size();
        int activePets = 0;
        for (Companion c : this.app.pets.values()) {
            if (c.wolf != null && c.wolf.isValid() && c.wolf.isTicking() && c.free()) activePets++;
        }
        int activeCaps = 0, fallbackCaps = 0, disabledCaps = 0;
        List<String> fallbacks = new ArrayList<>();
        for (PlatformBridge.Capability cap : PlatformBridge.Capability.values()) {
            PlatformBridge.State st = PlatformBridge.stateOf(cap);
            if (st == PlatformBridge.State.ACTIVE) activeCaps++;
            else if (st == PlatformBridge.State.DISABLED) disabledCaps++;
            else if (st == PlatformBridge.State.FALLBACK) {
                fallbackCaps++;
                fallbacks.add(cap.name());
            }
        }

        sender.sendMessage(Component.text(
            LocaleText.msg(
                "=== TrailFang v" + version + " 상태 ===",
                "=== TrailFang v" + version + " Status ==="
            ), NamedTextColor.GOLD));
        sender.sendMessage(Component.text(
            LocaleText.msg(
                "추적 중인 늑대: " + totalPets + "마리 (활동 중 " + activePets + "마리) | 언어: " + LocaleText.language,
                "Tracked wolves: " + totalPets + " (active " + activePets + ") | Language: " + LocaleText.language
            ), NamedTextColor.AQUA));
        if (cfg != null) {
            int empty = this.app.wild == null ? 0 : this.app.wild.losses.size(), kept = this.app.wild == null ? 0 : this.app.wild.chunks.count();
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "성격: " + cfg.temperament.label() + " | 야성: " + (cfg.wild ? "켜짐 (빈 자리 " + empty + "곳, 로딩 중인 청크 " + kept + "개)" : "꺼짐"),
                    "Temperament: " + cfg.temperament.label() + " | Wild: " + (cfg.wild ? "ON (empty posts " + empty + ", loaded chunks " + kept + ")" : "OFF")
                ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "평판/집 경비: " + (cfg.reputationEnabled ? "켜짐" : "꺼짐")
                        + " (경비구역=" + cfg.guardRoomEnabled + ", 훈육=" + cfg.rebukeEnabled
                        + ", 제외 월드=" + cfg.reputationIgnoredWorlds.size() + "개)",
                    "Reputation/Guard: " + (cfg.reputationEnabled ? "ON" : "OFF")
                        + " (guardRoom=" + cfg.guardRoomEnabled + ", rebuke=" + cfg.rebukeEnabled
                        + ", ignoredWorlds=" + cfg.reputationIgnoredWorlds.size() + ")"
                ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "상호작용 가드: 모드=" + cfg.sitBlockMode + ", 왼손=" + cfg.offhandBlockMode
                        + ", 2단 패스스루=" + cfg.passthroughOwnerUse
                        + (this.app.interactionGuard != null ? " (활성 " + this.app.interactionGuard.activeSpoofedCount() + "마리)" : ""),
                    "Interaction Guard: mode=" + cfg.sitBlockMode + ", offhand=" + cfg.offhandBlockMode
                        + ", passthrough=" + cfg.passthroughOwnerUse
                        + (this.app.interactionGuard != null ? " (active " + this.app.interactionGuard.activeSpoofedCount() + ")" : "")
                ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "전투/행동: 화살 회피=" + cfg.arrowDodgeMode
                        + (cfg.arrowDodgeMode == Settings.ArrowDodgeMode.VANILLA ? " (원거리 +" + cfg.vanillaUnreachableRangedExtraDistance + "m)" : "")
                        + ", 저체력 낑낑거림=" + cfg.lowHealthSeekOwner + " (<=" + (int) Math.round(cfg.lowHealthWhineRatio * 100) + "%)"
                        + ", 짖음=" + cfg.voiceMode + ", 추종 길찾기 강화=" + cfg.enhancedFollowPathfinding,
                    "Combat/Behavior: arrowDodge=" + cfg.arrowDodgeMode
                        + (cfg.arrowDodgeMode == Settings.ArrowDodgeMode.VANILLA ? " (far +" + cfg.vanillaUnreachableRangedExtraDistance + "m)" : "")
                        + ", lowHpWhine=" + cfg.lowHealthSeekOwner + " (<=" + (int) Math.round(cfg.lowHealthWhineRatio * 100) + "%)"
                        + ", voice=" + cfg.voiceMode + ", enhancedFollow=" + cfg.enhancedFollowPathfinding
                ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "장비/인챈트: 광물 갑옷=" + cfg.mineralArmorEnabled + ", 갑옷 인챈트=" + cfg.armorEnchantingEnabled + ", 전용 인챈트=" + cfg.customEnchantmentsEnabled + ", 내구성=" + (cfg.unbreakingAsArmor ? "방어구" : "도구"),
                    "Equipment/Enchants: mineralArmor=" + cfg.mineralArmorEnabled + ", armorEnchanting=" + cfg.armorEnchantingEnabled + ", customEnchants=" + cfg.customEnchantmentsEnabled + ", unbreaking=" + (cfg.unbreakingAsArmor ? "armor" : "tool")
                ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "성능/캐시: 충돌 캐시=" + cfg.localCollisionCache
                        + ", 경로 예산=" + cfg.pathBudget + "/틱, 국소 스캔 상한="
                        + (cfg.maxLocalScansPerTick == 0 ? "무제한" : cfg.maxLocalScansPerTick + "/틱"),
                    "Performance/Cache: collisionCache=" + cfg.localCollisionCache
                        + ", pathBudget=" + cfg.pathBudget + "/tick, localScanLimit="
                        + (cfg.maxLocalScansPerTick == 0 ? "unlimited" : cfg.maxLocalScansPerTick + "/tick")
                ), NamedTextColor.WHITE));
        }
        String capLine = LocaleText.msg(
            "호환성 브리지(PlatformBridge): 활성 " + activeCaps + " / 비활성 " + disabledCaps + " / 폴백 " + fallbackCaps,
            "PlatformBridge: ACTIVE " + activeCaps + " / DISABLED " + disabledCaps + " / FALLBACK " + fallbackCaps
        );
        if (!fallbacks.isEmpty()) {
            capLine += " (" + String.join(", ", fallbacks) + ")";
        }
        sender.sendMessage(Component.text(capLine, fallbackCaps > 0 ? NamedTextColor.YELLOW : NamedTextColor.GREEN));
        this.reportConfigProblems(sender);
    }

    private void executeReload(CommandSender sender) {
        String error = this.app.configError();
        if (error != null) {
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "config.yml 문법 오류로 불러오지 못했습니다 (" + error + " 근처). 지금 설정을 그대로 씁니다. 고친 뒤 다시 /tf reload 하세요.",
                    "config.yml has a syntax error near " + error + " and was not loaded. The current settings stay. Fix it and run /tf reload again."
                ), NamedTextColor.RED));
            return;
        }
        int synced = this.app.reloadPluginConfig();
        sender.sendMessage(Component.text(
            LocaleText.msg(
                "TrailFang config.yml을 다시 불러왔습니다. (활성 늑대 " + synced + "마리 동기화 완료)",
                "Reloaded TrailFang config.yml. (Synchronized " + synced + " active wolves)"
            ), NamedTextColor.GREEN));
        sender.sendMessage(Component.text(
            LocaleText.msg(
                "안내: 전용 인챈트 이름, 조용한 소리 변형과 visuals 변경은 서버를 재시작해야 반영됩니다.",
                "Note: Changes to custom enchantment names, quiet voice variants and visuals take effect on server restart."
            ), NamedTextColor.GRAY));
        this.reportConfigProblems(sender);
    }

    private void reportConfigProblems(CommandSender sender) {
        List<String> problems = this.app.cfg == null ? null : this.app.cfg.problems;
        if (problems == null || problems.isEmpty()) return;
        sender.sendMessage(Component.text(
            LocaleText.msg("config.yml 에서 확인할 값 " + problems.size() + "개:", problems.size() + " value(s) to check in config.yml:"),
            NamedTextColor.YELLOW));
        for (String problem : problems) {
            sender.sendMessage(Component.text(" - " + problem, NamedTextColor.YELLOW));
        }
    }

    private void reportFaults(CommandSender sender) {
        if (!this.app.failed.isEmpty()) {
            sender.sendMessage(Component.text(String.format(Locale.ROOT,
                LocaleText.msg("오류로 AI를 멈춘 늑대: %d마리 (콘솔 로그 확인)", "Wolves paused by an error: %d (see console)"),
                this.app.failed.size()), NamedTextColor.RED));
        }
        if (this.app.faults != null) {
            this.app.faults.counts().forEach((step, count) -> sender.sendMessage(Component.text(String.format(Locale.ROOT,
                LocaleText.msg("오류가 난 단계: %s (%d회)", "Failing step: %s (%d times)"), step, count), NamedTextColor.RED)));
        }
    }

    private void executeDiagnostics(CommandSender sender) {
        sender.sendMessage(Component.text(
            LocaleText.msg("=== TrailFang 성능 및 호환성 진단 ===", "=== TrailFang Diagnostics ==="),
            NamedTextColor.GOLD));
        TickSample.Snapshot snap = this.app.tickSample != null ? this.app.tickSample.snapshot() : null;
        if (snap != null) {
            sender.sendMessage(Component.text(String.format(Locale.ROOT,
                LocaleText.msg(
                    "틱 샘플(%d틱, 활동 늑대 %d마리): AI 최근=%.3fms / 중앙=%.4fms / p95=%.4fms / 최대=%.3fms (5ms+ 느린 틱=%d)",
                    "Tick window (%d ticks, %d active wolves): AI last=%.3fms / med=%.4fms / p95=%.4fms / peak=%.3fms (slow>=5ms=%d)"
                ),
                snap.samples(), snap.activeWolves(), snap.lastAiMs(), snap.medianAiMs(), snap.p95AiMs(), snap.peakAiMs(), snap.slowTicks()
            ), NamedTextColor.AQUA));
            sender.sendMessage(Component.text(String.format(Locale.ROOT,
                LocaleText.msg(
                    "AI 평균 내역(ms): 메인 틱 %.4f | 추적·이동 목표 %.4f | 이벤트 %.4f | 예약 작업 %.4f",
                    "AI average by part (ms): main tick %.4f | mob goals %.4f | events %.4f | scheduled tasks %.4f"
                ),
                snap.averageMs().get(AiTimer.Part.MAIN), snap.averageMs().get(AiTimer.Part.GOALS),
                snap.averageMs().get(AiTimer.Part.EVENTS), snap.averageMs().get(AiTimer.Part.TASKS)
            ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(String.format(Locale.ROOT,
                LocaleText.msg(
                    "서버 틱: 중앙=%.3fms / p95=%.3fms",
                    "Server tick: median=%.3fms / p95=%.3fms"
                ),
                snap.medianServerMs(), snap.p95ServerMs()
            ), NamedTextColor.WHITE));
            sender.sendMessage(Component.text(String.format(Locale.ROOT,
                LocaleText.msg(
                    "CollisionPlane: %s | 적중률=%.1f%% (hit=%d, miss=%d, 무효화=%d) | 국소 스캔=%d (스로틀=%d)",
                    "CollisionPlane: %s | hitRate=%.1f%% (hits=%d, misses=%d, invalidations=%d) | localScans=%d (throttled=%d)"
                ),
                CollisionPlane.cacheEnabled ? "ON" : "OFF",
                snap.cacheHitRate(), snap.cacheHits(), snap.cacheMisses(), snap.cacheInvalidations(),
                snap.localScans(), snap.throttledScans()
            ), NamedTextColor.WHITE));
        } else {
            sender.sendMessage(Component.text(String.format(Locale.ROOT,
                "CollisionPlane: %s | hitRate=%.1f%% (hits=%d, misses=%d) | localScans=%d (throttled=%d)",
                CollisionPlane.cacheEnabled ? "ON" : "OFF",
                CollisionPlane.hitRate(), CollisionPlane.totalHits(), CollisionPlane.totalMisses(),
                CollisionPlane.totalLocalScans(), CollisionPlane.totalThrottledScans()
            ), NamedTextColor.WHITE));
        }
        this.reportFaults(sender);
        for (PlatformBridge.Capability cap : PlatformBridge.Capability.values()) {
            PlatformBridge.State st = PlatformBridge.stateOf(cap);
            NamedTextColor color = switch (st) {
                case ACTIVE -> NamedTextColor.GREEN;
                case DISABLED -> NamedTextColor.GRAY;
                case FALLBACK -> NamedTextColor.YELLOW;
                case UNTESTED -> NamedTextColor.DARK_GRAY;
            };
            sender.sendMessage(Component.text(" - " + cap.name() + ": " + st + " (" + PlatformBridge.detailOf(cap) + ")", color));
        }
    }

    private void executeCleanup(CommandSender sender, String rawMode) {
        String mode = rawMode == null ? "all" : rawMode.toLowerCase(Locale.ROOT);
        if (!CLEANUP_MODES.contains(mode)) {
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "사용법: /tf cleanup <attributes|standing|all>  (attributes: 늑대에 남은 임시 속성 정리, standing: 접속 중인 플레이어의 평판 삭제, all: 둘 다)",
                    "Usage: /tf cleanup <attributes|standing|all>  (attributes: temporary wolf attributes, standing: reputation of online players, all: both)"
                ), NamedTextColor.YELLOW));
            return;
        }
        if (!"attributes".equals(mode)) {
            long now = this.app.time;
            this.pendingWipes.values().removeIf(until -> until < now);
            if (this.pendingWipes.remove(sender.getName() + " " + mode) == null) {
                this.pendingWipes.put(sender.getName() + " " + mode, now + 300L);
                sender.sendMessage(Component.text(
                    LocaleText.msg(
                        "접속 중인 플레이어 " + Bukkit.getOnlinePlayers().size() + "명의 평판이 지워지며 되돌릴 수 없습니다. 15초 안에 /tf cleanup " + mode + " 을(를) 한 번 더 입력하면 지웁니다.",
                        "This erases the reputation of " + Bukkit.getOnlinePlayers().size() + " online player(s) and cannot be undone. Run /tf cleanup " + mode + " again within 15s to confirm."
                    ), NamedTextColor.YELLOW));
                return;
            }
        }
        TrailFang.CleanupResult res = this.app.cleanup(mode);
        sender.sendMessage(Component.text(
            LocaleText.msg(
                "TrailFang 정리 완료 (" + mode + "): 늑대 " + res.wolves() + "마리 점검, 속성 모디파이어 "
                    + res.modifiers() + "개 제거, 플레이어 평판 기록 " + res.standingCleared() + "건 초기화.",
                "TrailFang cleanup complete (" + mode + "): inspected " + res.wolves() + " wolves, removed "
                    + res.modifiers() + " modifiers, cleared " + res.standingCleared() + " standing records."
            ), NamedTextColor.GREEN));
    }

    private void executeDummy(CommandSender sender, String[] args) {
        if (args.length < 2) {
            usage(sender);
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("clear")) {
            int removed = this.app.dummies.clearAll();
            sender.sendMessage(Component.text(
                LocaleText.msg("더미 주인과 늑대 총 " + removed + "개를 제거했습니다.", "Removed " + removed + " dummy owners and wolves."),
                NamedTextColor.GREEN));
        } else if (sender instanceof Player player) {
            switch (action) {
                case "spawn": {
                    int countx = 1;
                    String armorx = null;
                    if (args.length >= 3) {
                        String asArmor = parseArmor(args[2]);
                        if (asArmor != null) {
                            armorx = asArmor;
                        } else {
                            countx = parseCount(args[2], 1, 0, 16);
                        }
                    }

                    if (args.length >= 4) {
                        armorx = parseArmor(args[3]);
                        if (armorx == null) {
                            sender.sendMessage(
                                Component.text(
                                    LocaleText.msg(
                                        "알 수 없는 갑옷입니다: " + args[3] + " (사용 가능: " + String.join(", ", ARMORS) + ")",
                                        "Unknown armor: " + args[3] + " (available: " + String.join(", ", ARMORS) + ")"
                                    ),
                                    NamedTextColor.RED
                                )
                            );
                            return;
                        }
                    }

                    DummyOwner.SpawnResult res = this.app.dummies.spawn(player.getLocation(), countx, armorx);
                    String extra = armorx != null && !"none".equals(armorx)
                        ? " (" + armorLabel(armorx) + ", " + LocaleText.msg("스테이크 5개", "5 steaks") + ")"
                        : " (" + LocaleText.msg("스테이크 5개", "5 steaks") + ")";
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인과 늑대 " + res.wolves() + "마리를 소환했습니다." + extra,
                                       "Spawned dummy owner and " + res.wolves() + " wolf(ves)." + extra),
                        NamedTextColor.GREEN));
                    break;
                }
                case "wolf": {
                    UUID ownerId = this.app.dummies.latestOwnerId();
                    if (ownerId == null) {
                        sender.sendMessage(Component.text(
                            LocaleText.msg("먼저 /tf dummy spawn 으로 더미 주인을 소환하세요.", "Run /tf dummy spawn first."),
                            NamedTextColor.YELLOW));
                        return;
                    }

                    int count = 1;
                    String wolfArmor = null;
                    if (args.length >= 3) {
                        String asArmor = parseArmor(args[2]);
                        if (asArmor != null) {
                            wolfArmor = asArmor;
                        } else {
                            count = parseCount(args[2], 1, 1, 16);
                        }
                    }

                    if (args.length >= 4) {
                        wolfArmor = parseArmor(args[3]);
                        if (wolfArmor == null) {
                            sender.sendMessage(
                                Component.text(
                                    LocaleText.msg(
                                        "알 수 없는 갑옷입니다: " + args[3] + " (사용 가능: " + String.join(", ", ARMORS) + ")",
                                        "Unknown armor: " + args[3] + " (available: " + String.join(", ", ARMORS) + ")"
                                    ),
                                    NamedTextColor.RED
                                )
                            );
                            return;
                        }
                    }

                    int created = this.app.dummies.spawnWolves(ownerId, player.getLocation(), count, wolfArmor);
                    String wolfExtra = wolfArmor != null && !"none".equals(wolfArmor)
                        ? " (" + armorLabel(wolfArmor) + ", " + LocaleText.msg("스테이크 5개", "5 steaks") + ")"
                        : " (" + LocaleText.msg("스테이크 5개", "5 steaks") + ")";
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인의 늑대 " + created + "마리를 추가 소환했습니다." + wolfExtra,
                                       "Spawned " + created + " additional dummy wolf(ves)." + wolfExtra),
                        NamedTextColor.GREEN));
                    break;
                }
                case "armor": {
                    String targetArmor = args.length >= 3 ? parseArmor(args[2]) : null;
                    if (targetArmor == null) {
                        sender.sendMessage(Component.text(
                            LocaleText.msg("사용법: /tf dummy armor <" + String.join("|", ARMORS) + "> [반경]",
                                           "Usage: /tf dummy armor <" + String.join("|", ARMORS) + "> [radius]"),
                            NamedTextColor.YELLOW));
                        return;
                    }

                    double radius = args.length >= 4 ? parseRadius(args[3]) : 0.0;
                    int n = this.app.dummies.setArmor(targetArmor, radius > 0.0 ? player.getLocation() : null, radius);
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인의 늑대 " + n + "마리에게 " + armorLabel(targetArmor) + "을(를) 적용했습니다.",
                                       "Applied " + armorLabel(targetArmor) + " to " + n + " dummy wolf(ves)."),
                        NamedTextColor.AQUA));
                    break;
                }
                case "sit": {
                    double radius = args.length >= 3 ? parseRadius(args[2]) : 0.0;
                    int n = this.app.dummies.setSitting(true, radius > 0.0 ? player.getLocation() : null, radius);
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인의 늑대 " + n + "마리를 앉혔습니다.", "Sat " + n + " dummy wolf(ves)."),
                        NamedTextColor.AQUA));
                    break;
                }
                case "stand": {
                    double radius = args.length >= 3 ? parseRadius(args[2]) : 0.0;
                    int n = this.app.dummies.setSitting(false, radius > 0.0 ? player.getLocation() : null, radius);
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인의 늑대 " + n + "마리를 일으켰습니다.", "Stood up " + n + " dummy wolf(ves)."),
                        NamedTextColor.AQUA));
                    break;
                }
                case "hostile": {
                    double radius = args.length >= 3 ? parseRadius(args[2]) : 0.0;
                    int n = this.app.dummies.setAttitude(player, true, radius > 0.0 ? player.getLocation() : null, radius);
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인의 늑대 " + n + "마리를 적대 상태로 설정했습니다.", "Set " + n + " dummy wolf(ves) to hostile."),
                        NamedTextColor.RED));
                    if (!CombatRules.pvpAllowed(player.getWorld())) {
                        sender.sendMessage(Component.text(
                            LocaleText.msg(
                                "주의: 현재 월드의 PvP 게임규칙이 꺼져 있어 늑대가 플레이어를 공격하지 않습니다.",
                                "Warning: PvP is disabled in this world, so wolves will not attack players."
                            ), NamedTextColor.YELLOW));
                    } else if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
                        sender.sendMessage(Component.text(
                            LocaleText.msg(
                                "안내: 크리에이티브/관전자 모드에서는 늑대가 공격하지 않습니다. 서바이벌 모드로 전환하면 교전합니다.",
                                "Note: Wolves do not attack Creative/Spectator players. Switch to Survival to engage."
                            ), NamedTextColor.GRAY));
                    }
                    break;
                }
                case "wary": {
                    double radius = args.length >= 3 ? parseRadius(args[2]) : 0.0;
                    int n = this.app.dummies.setAttitude(player, false, radius > 0.0 ? player.getLocation() : null, radius);
                    sender.sendMessage(Component.text(
                        LocaleText.msg("더미 주인의 늑대 " + n + "마리를 경계 상태로 설정했습니다.", "Set " + n + " dummy wolf(ves) to wary."),
                        NamedTextColor.YELLOW));
                    break;
                }
                default:
                    usage(sender);
            }
        } else {
            sender.sendMessage(Component.text(
                LocaleText.msg("플레이어만 사용할 수 있는 명령어입니다.", "This subcommand can only be run by a player."),
                NamedTextColor.RED));
        }
    }

    private static void usage(CommandSender sender) {
        if (isAdmin(sender)) {
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "사용법: /tf <wolves [detail | call <번호|all|cancel>] | trust <add|remove|list> [플레이어] | transfer <플레이어> | status | reload | diagnostics | cleanup <attributes|standing|all> | dummy ...>",
                    "Usage: /tf <wolves [detail | call <id|all|cancel>] | trust <add|remove|list> [player] | transfer <player> | status | reload | diagnostics | cleanup <attributes|standing|all> | dummy ...>"
                ), NamedTextColor.YELLOW));
        } else {
            sender.sendMessage(Component.text(
                LocaleText.msg(
                    "사용법: /tf <wolves [detail | call <번호|all|cancel>] | trust <add|remove|list> [플레이어] | transfer <플레이어>>",
                    "Usage: /tf <wolves [detail | call <id|all|cancel>] | trust <add|remove|list> [player] | transfer <player>>"
                ), NamedTextColor.YELLOW));
        }
    }

    private List<String> onlineOtherPlayers(CommandSender sender) {
        List<String> out = new ArrayList<>();
        String self = sender instanceof Player p ? p.getName() : null;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getName().equals(self)) {
                out.add(p.getName());
            }
        }
        return out;
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        boolean admin = isAdmin(sender);
        if (args.length <= 1) {
            return prefix(admin ? ADMIN_SUBS : PLAYER_SUBS, args.length == 0 ? "" : args[0]);
        }
        String root = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && ("wolves".equals(root) || "list".equals(root) || "locate".equals(root))) {
            return prefix(List.of("detail", "call"), args[1]);
        }
        if (args.length == 3 && List.of("wolves", "list", "locate").contains(root) && "call".equalsIgnoreCase(args[1]) && sender instanceof Player p) {
            return prefix(this.app.roster.seats.choices(p), args[2]);
        }
        if ("trust".equals(root)) {
            if (args.length == 2) {
                return prefix(TRUST_SUBS, args[1]);
            }
            if (args.length == 3) {
                String act = args[1].toLowerCase(Locale.ROOT);
                if ("add".equals(act)) {
                    return prefix(onlineOtherPlayers(sender), args[2]);
                }
                if (("remove".equals(act) || "del".equals(act)) && sender instanceof Player p && this.app.trust != null) {
                    List<String> names = this.app.trust.list(p.getUniqueId()).stream().map(TrustList.TrustedFriend::name).toList();
                    return prefix(names, args[2]);
                }
            }
            return List.of();
        }
        if ("untrust".equals(root) && args.length == 2 && sender instanceof Player p && this.app.trust != null) {
            List<String> names = this.app.trust.list(p.getUniqueId()).stream().map(TrustList.TrustedFriend::name).toList();
            return prefix(names, args[1]);
        }
        if ("transfer".equals(root) && args.length == 2) {
            return prefix(onlineOtherPlayers(sender), args[1]);
        }
        if (!admin) {
            return List.of();
        }
        if (args.length == 2 && "cleanup".equals(root)) {
            return prefix(CLEANUP_MODES, args[1]);
        }
        if (args.length == 2 && "dummy".equals(root)) {
            return prefix(SUBS, args[1]);
        }
        if (args.length == 3 && "dummy".equals(root)) {
            String sub = args[1].toLowerCase(Locale.ROOT);
            return switch (sub) {
                case "spawn", "wolf" -> {
                    List<String> opts = new ArrayList<>(List.of("1", "2", "3", "4", "6"));
                    opts.addAll(ARMORS);
                    yield prefix(opts, args[2]);
                }
                case "armor" -> prefix(ARMORS, args[2]);
                case "sit", "stand", "hostile", "wary" -> prefix(List.of("16", "32", "64"), args[2]);
                default -> List.of();
            };
        }
        if (args.length == 4 && "dummy".equals(root)) {
            String sub = args[1].toLowerCase(Locale.ROOT);
            return switch (sub) {
                case "spawn", "wolf" -> prefix(ARMORS, args[3]);
                case "armor" -> prefix(List.of("16", "32", "64"), args[3]);
                default -> List.of();
            };
        }
        return List.of();
    }

    private static List<String> prefix(List<String> list, String typed) {
        String low = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : list) {
            if (s.toLowerCase(Locale.ROOT).startsWith(low)) {
                out.add(s);
            }
        }
        return out;
    }
}
