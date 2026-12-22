package dev.trailfang;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Reflection-isolated dummy owner spawner for local testing commands (/trailfang spawn).
 * Contains zero compile-time NMS/CraftBukkit/Netty references so the plugin builds and
 * loads cleanly across Paper updates even if server internals shift.
 */
final class DummyOwner implements Listener {
    private final TrailFang app;
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();

    DummyOwner(TrailFang app) {
        this.app = app;
        AiTimer.listen(app, this);
        AiTimer.every(app, 1L, 1L, this::tick);
    }

    static boolean isSupported(World world) {
        return world != null && BotBridge.get(world.getClass()) != null;
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        for (Bot bot : this.bots.values()) {
            bot.show(event.getPlayer());
        }
    }

    private void tick() {
        if (this.bots.isEmpty()) {
            return;
        }
        for (Bot bot : List.copyOf(this.bots.values())) {
            try {
                if (bot.player().isValid() && !bot.player().isDead() && Bukkit.getPlayer(bot.id) == bot.player()) {
                    bot.tick();
                } else {
                    this.remove(bot);
                }
            } catch (LinkageError | RuntimeException ex) {
                this.app.getLogger().log(Level.SEVERE, "Removing failed TrailFang bot " + bot.id, ex);
                try {
                    this.remove(bot);
                } catch (LinkageError | RuntimeException cleanup) {
                    this.app.getLogger().log(Level.WARNING, "Bot cleanup failed", cleanup);
                }
            }
        }
    }

    UUID latestOwnerId() {
        UUID latest = null;
        for (Bot bot : this.bots.values()) {
            if (bot.player().isValid() && !bot.player().isDead()) {
                latest = bot.id;
            }
        }
        return latest;
    }

    SpawnResult spawn(Location at, int count, String armor) {
        Bot bot = new Bot(at);
        try {
            bot.enter();
            this.bots.put(bot.id, bot);
            int wolves = this.spawnWolves(bot.id, at, count, armor);
            return new SpawnResult(bot.id, bot.player(), wolves);
        } catch (Error | RuntimeException ex) {
            if (this.bots.containsKey(bot.id)) {
                this.remove(bot);
            } else {
                bot.leave();
            }
            throw ex;
        }
    }

    int spawnWolves(UUID ownerId, Location at, int count, String armor) {
        Bot bot = this.bots.get(ownerId);
        if (bot == null || bot.player().isDead() || !bot.player().isOnline() || bot.player().getWorld() != at.getWorld()) {
            return 0;
        }
        int spawned = 0;
        int limit = Math.clamp((long) count, 0, 16);
        for (int i = 0; i < limit; i++) {
            double angle = (Math.PI * 2) * i / limit;
            double radius = limit <= 1 ? 1.5 : 2.0;
            Location spot = at.clone().add(Math.cos(angle) * radius, 0.0, Math.sin(angle) * radius);
            Wolf wolf = at.getWorld().spawn(Landing.platform(spot) ? spot : at, Wolf.class, w -> {
                w.setAdult();
                w.setOwner(bot.player());
                w.setSitting(false);
                w.setPersistent(false);
                w.getPersistentDataContainer().set(this.app.dummyKey, PersistentDataType.STRING, ownerId.toString());
            });
            if (wolf.isValid() && ownerId.equals(wolf.getOwnerUniqueId())) {
                bot.wolves.add(wolf.getUniqueId());
                Companion companion = this.app.track(wolf);
                if (companion == null) {
                    bot.wolves.remove(wolf.getUniqueId());
                    wolf.remove();
                } else {
                    int food = companion.bag.accepts(ItemStack.of(Material.COOKED_BEEF, 5), true);
                    if (food > 0) {
                        companion.bag.accept(ItemStack.of(Material.COOKED_BEEF, food), true);
                    }
                    if (armor != null) {
                        this.equip(companion, armor);
                    }
                    spawned++;
                }
            } else {
                wolf.remove();
            }
        }
        return spawned;
    }

    private boolean equip(Companion companion, String armor) {
        ItemStack item = this.app.armor.createByKey(armor);
        if (item == null || companion.wolf.getEquipment() == null) {
            return false;
        }
        companion.wolf.getEquipment().setItem(EquipmentSlot.BODY, item, true);
        companion.checkArmor = true;
        this.app.visuals.change(companion);
        return true;
    }

    private List<Companion> wolves(Location center, double radius) {
        List<Companion> result = new ArrayList<>();
        for (Companion c : this.app.pets.values()) {
            Bot bot = this.bots.get(c.ownerId);
            if (bot != null
                && bot.wolves.contains(c.wolf.getUniqueId())
                && c.wolf.isValid()
                && c.ownerId.equals(c.wolf.getOwnerUniqueId())
                && c.wolf.getWorld() == center.getWorld()
                && (radius <= 0.0 || c.wolf.getLocation().distanceSquared(center) <= radius * radius)) {
                result.add(c);
            }
        }
        return result;
    }

    int setArmor(String armor, Location center, double radius) {
        int changed = 0;
        for (Companion c : this.wolves(center, radius)) {
            if (this.equip(c, armor)) {
                changed++;
            }
        }
        return changed;
    }

    int setSitting(boolean sit, Location center, double radius) {
        List<Companion> targets = this.wolves(center, radius);
        for (Companion c : targets) {
            if (sit) {
                c.wolf.getPathfinder().stopPathfinding();
                c.sit();
                c.returningHome = true;
                try {
                    c.wolf.setSitting(true);
                } finally {
                    c.returningHome = false;
                }
            } else {
                c.clearSitHome();
                c.pressure.answered();
                c.recallUntil = 0L;
                c.wolf.setSitting(false);
            }
            this.app.roster.note(c.wolf);
        }
        return targets.size();
    }

    int setAttitude(Player target, boolean hostile, Location center, double radius) {
        List<Companion> targets = this.wolves(center, radius);
        UUID targetId = target.getUniqueId();
        for (Companion c : targets) {
            if (hostile) {
                c.makeHostile(targetId);
                c.pressure.answered();
                c.recallUntil = 0L;
                if (c.wolf.getHealth() / c.maxHP() > this.app.cfg.retreat) {
                    c.retreating = false;
                }
            } else {
                c.grudge.foes.remove(targetId);
                c.grudge.hostileUntil.remove(targetId);
                c.grudge.wary.put(targetId, this.app.time + 24000L);
                c.saveGrudge();
                if (targetId.equals(c.focus) || c.wolf.getTarget() == target) {
                    c.disengage();
                }
            }
            c.syncAngryTexture(this.app.time);
            this.app.combat.request(c.ownerId);
        }
        return targets.size();
    }

    private int remove(Bot bot) {
        if (!this.bots.remove(bot.id, bot)) {
            return 0;
        }
        int removed = 1;
        try {
            for (UUID wolfId : List.copyOf(bot.wolves)) {
                if (Bukkit.getEntity(wolfId) instanceof Wolf wolf && bot.id.equals(wolf.getOwnerUniqueId())) {
                    Companion c = this.app.pet(wolf);
                    if (c != null) {
                        this.app.detach(c);
                    }
                    this.app.roster.remove(wolf);
                    wolf.remove();
                    removed++;
                }
            }
        } finally {
            try {
                PlayerQuitEvent quit = new PlayerQuitEvent(bot.player(), (net.kyori.adventure.text.Component) null, PlayerQuitEvent.QuitReason.DISCONNECTED);
                this.app.combat.forget(bot.id);
                this.app.playerQuit(quit);
                this.app.visuals.quit(quit);
            } finally {
                bot.leave();
            }
        }
        return removed;
    }

    static void shutdown(DummyOwner dummies) {
        if (dummies == null) {
            return;
        }
        for (Bot bot : List.copyOf(dummies.bots.values())) {
            try {
                dummies.remove(bot);
            } catch (LinkageError | RuntimeException ex) {
                dummies.app.getLogger().log(Level.WARNING, "Bot cleanup failed", ex);
            }
        }
    }

    int clearAll() {
        int removed = 0;
        for (Bot bot : List.copyOf(this.bots.values())) {
            removed += this.remove(bot);
        }
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (!(entity instanceof Villager || entity instanceof Wolf) || !entity.isValid()) {
                    continue;
                }
                String raw = entity.getPersistentDataContainer().get(this.app.dummyKey, PersistentDataType.STRING);
                if (raw == null) {
                    continue;
                }
                UUID ownerId;
                try {
                    ownerId = UUID.fromString(raw);
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                if (entity instanceof Wolf wolf) {
                    if (!ownerId.equals(wolf.getOwnerUniqueId())) {
                        continue;
                    }
                    Companion c = this.app.pet(wolf);
                    if (c != null) {
                        this.app.detach(c);
                    }
                    this.app.roster.remove(wolf);
                }
                entity.remove();
                removed++;
            }
        }
        return removed;
    }

    boolean isDummy(UUID id) { return false; }
    UUID ownerIdOf(Entity entity) { return null; }
    LivingEntity entity(UUID id, World world) { return null; }
    Location anchor(UUID id, World world) { return null; }
    void scanLoaded(Entity entity) {}

    void onRemove(Entity entity) {
        if (entity instanceof Wolf wolf && !this.bots.isEmpty()) {
            Bot bot = this.bots.get(wolf.getOwnerUniqueId());
            if (bot != null && bot.wolves.contains(wolf.getUniqueId())) {
                this.app.roster.remove(wolf);
            }
        }
    }

    void assignCombat(UUID id, List<Companion> group) {}
    boolean isMobThreat(UUID ownerId, UUID mobId, long now) { return false; }
    void noteMobThreat(UUID ownerId, Mob mob, long now) {}
    double combatRange() { return 50.0; }
    double disengageRange() { return 50.0; }

    private static final class BotBridge {
        final Method worldHandle;
        final Method levelServer;
        final Method levelAddNewPlayer;
        final Method levelRemovePlayer;
        final Method serverPlayerList;
        final Method playerListByUuid;
        final Constructor<?> gameProfileCtor;
        final Method clientInfoDefault;
        final Constructor<?> serverPlayerCtor;
        final Constructor<?> connectionCtor;
        final Object serverboundFlow;
        final Field connectionChannel;
        final Field connectionAddress;
        final Constructor<?> embeddedChannelCtor;
        final Method channelRunPending;
        final Method channelRunScheduled;
        final Method channelFinish;
        final Method cookieCreate;
        final Constructor<?> packetListenerCtor;
        final Field playerConnection;
        final Field sentListPacket;
        final Field suppressTracker;
        final Method absSnapTo;
        final Method setYHeadRot;
        final Method resetPosition;
        final Method getBukkitEntity;
        final Method playerLevel;
        final Method playerDoTick;
        final Method playerIsRemoved;
        final Method playerAdvancements;
        final Method advancementsClear;
        final Method playerTextFilter;
        final Method textFilterLeave;
        final Method playerDisconnect;
        final Method playerLoadedHandler;
        final Constructor<?> playerLoadedPacketCtor;
        final Method hasClientLoaded;
        final Method infoUpdateSingle;
        final Constructor<?> infoRemoveCtor;
        final Object removalDiscarded;
        final Method craftPlayerHandle;
        final Method connectionSend;
        final Class<?> packetClass;

        private BotBridge(Class<?> worldClass) throws ReflectiveOperationException {
            ClassLoader cl = worldClass.getClassLoader();
            worldHandle = worldClass.getMethod("getHandle");
            Class<?> serverLevel = worldHandle.getReturnType();
            levelServer = serverLevel.getMethod("getServer");
            Class<?> mcServer = levelServer.getReturnType();
            Class<?> gameProfile = Class.forName("com.mojang.authlib.GameProfile", false, cl);
            Class<?> clientInfo = Class.forName("net.minecraft.server.level.ClientInformation", false, cl);
            Class<?> serverPlayer = Class.forName("net.minecraft.server.level.ServerPlayer", false, cl);
            Class<?> connection = Class.forName("net.minecraft.network.Connection", false, cl);
            Class<?> packetFlow = Class.forName("net.minecraft.network.protocol.PacketFlow", false, cl);
            Class<?> embeddedChannel = Class.forName("io.netty.channel.embedded.EmbeddedChannel", false, cl);
            Class<?> cookie = Class.forName("net.minecraft.server.network.CommonListenerCookie", false, cl);
            Class<?> listener = Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl", false, cl);
            Class<?> removalReason = Class.forName("net.minecraft.world.entity.Entity$RemovalReason", false, cl);
            Class<?> loadedPacket = Class.forName("net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket", false, cl);
            Class<?> infoUpdate = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket", false, cl);
            Class<?> infoRemove = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket", false, cl);
            Class<?> craftPlayer = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer", false, cl);
            packetClass = Class.forName("net.minecraft.network.protocol.Packet", false, cl);

            gameProfileCtor = gameProfile.getConstructor(UUID.class, String.class);
            clientInfoDefault = clientInfo.getMethod("createDefault");
            serverPlayerCtor = serverPlayer.getConstructor(mcServer, serverLevel, gameProfile, clientInfo);
            connectionCtor = connection.getConstructor(packetFlow);
            serverboundFlow = packetFlow.getField("SERVERBOUND").get(null);
            connectionChannel = connection.getField("channel");
            connectionAddress = connection.getField("address");
            embeddedChannelCtor = embeddedChannel.getConstructor();
            channelRunPending = embeddedChannel.getMethod("runPendingTasks");
            channelRunScheduled = embeddedChannel.getMethod("runScheduledPendingTasks");
            channelFinish = embeddedChannel.getMethod("finishAndReleaseAll");
            cookieCreate = cookie.getMethod("createInitial", gameProfile, boolean.class);
            packetListenerCtor = listener.getConstructor(mcServer, connection, serverPlayer, cookie);
            playerConnection = serverPlayer.getField("connection");
            sentListPacket = serverPlayer.getField("sentListPacket");
            suppressTracker = serverPlayer.getField("suppressTrackerForLogin");
            absSnapTo = serverPlayer.getMethod("absSnapTo", double.class, double.class, double.class, float.class, float.class);
            setYHeadRot = serverPlayer.getMethod("setYHeadRot", float.class);
            resetPosition = listener.getMethod("resetPosition");
            getBukkitEntity = serverPlayer.getMethod("getBukkitEntity");
            playerLevel = serverPlayer.getMethod("level");
            playerDoTick = serverPlayer.getMethod("doTick");
            playerIsRemoved = serverPlayer.getMethod("isRemoved");
            playerAdvancements = serverPlayer.getMethod("getAdvancements");
            advancementsClear = playerAdvancements.getReturnType().getMethod("clearTriggers");
            playerTextFilter = serverPlayer.getMethod("getTextFilter");
            textFilterLeave = playerTextFilter.getReturnType().getMethod("leave");
            playerDisconnect = serverPlayer.getMethod("disconnect");
            levelAddNewPlayer = serverLevel.getMethod("addNewPlayer", serverPlayer);
            levelRemovePlayer = serverLevel.getMethod("removePlayerImmediately", serverPlayer, removalReason);
            serverPlayerList = mcServer.getMethod("getPlayerList");
            playerListByUuid = serverPlayerList.getReturnType().getMethod("getPlayersByUUID");
            playerLoadedHandler = listener.getMethod("handleAcceptPlayerLoad", loadedPacket);
            playerLoadedPacketCtor = loadedPacket.getConstructor();
            hasClientLoaded = listener.getMethod("hasClientLoaded");
            infoUpdateSingle = infoUpdate.getMethod("createSinglePlayerInitializing", serverPlayer, boolean.class);
            infoRemoveCtor = infoRemove.getConstructor(List.class);
            removalDiscarded = removalReason.getField("DISCARDED").get(null);
            craftPlayerHandle = craftPlayer.getMethod("getHandle");
            connectionSend = listener.getMethod("send", packetClass);
        }

        private static final ClassValue<BotBridge> CACHE = new ClassValue<>() {
            @Override
            protected BotBridge computeValue(Class<?> worldClass) {
                try {
                    return new BotBridge(worldClass);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                    return null;
                }
            }
        };

        static BotBridge get(Class<?> worldClass) {
            return CACHE.get(worldClass);
        }
    }

    private static final class Bot {
        final BotBridge api;
        final Object handle;
        final UUID id;
        final Object channel;
        final Object listener;
        final Set<UUID> wolves = new HashSet<>();

        Bot(Location at) {
            api = BotBridge.get(at.getWorld().getClass());
            if (api == null) {
                throw new UnsupportedOperationException("Paper server internals for dummy bot spawning are unavailable on this server version.");
            }
            this.id = UUID.randomUUID();
            Object ch = null;
            Object builtHandle;
            Object builtListener;
            try {
                Object level = api.worldHandle.invoke(at.getWorld());
                Object server = api.levelServer.invoke(level);
                Object profile = api.gameProfileCtor.newInstance(this.id, "TFBot_" + this.id.toString().replace("-", "").substring(0, 9));
                Object info = api.clientInfoDefault.invoke(null);
                builtHandle = api.serverPlayerCtor.newInstance(server, level, profile, info);
                Object conn = api.connectionCtor.newInstance(api.serverboundFlow);
                ch = api.embeddedChannelCtor.newInstance();
                api.connectionChannel.set(conn, ch);
                api.connectionAddress.set(conn, new InetSocketAddress("127.0.0.1", 0));
                Object cookie = api.cookieCreate.invoke(null, profile, false);
                builtListener = api.packetListenerCtor.newInstance(server, conn, builtHandle, cookie);
                api.playerConnection.set(builtHandle, builtListener);
                api.absSnapTo.invoke(builtHandle, at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch());
                api.setYHeadRot.invoke(builtHandle, at.getYaw());
                api.resetPosition.invoke(builtListener);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                if (ch != null) {
                    try { api.channelFinish.invoke(ch); } catch (Throwable ignored) {}
                }
                throw new IllegalStateException("Failed to initialize TrailFang dummy bot", ex);
            }
            this.handle = builtHandle;
            this.channel = ch;
            this.listener = builtListener;
        }

        Player player() {
            try {
                return (Player) api.getBukkitEntity.invoke(this.handle);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }

        void show(Player viewer) {
            Player self = this.player();
            if (viewer == self || !viewer.canSee(self)) {
                return;
            }
            try {
                Object packet = api.infoUpdateSingle.invoke(null, this.handle, false);
                Object viewerHandle = api.craftPlayerHandle.invoke(viewer);
                Object conn = api.playerConnection.get(viewerHandle);
                api.connectionSend.invoke(conn, packet);
            } catch (ReflectiveOperationException ignored) {
            }
        }

        @SuppressWarnings("unchecked")
        void enter() {
            try {
                Object level = api.playerLevel.invoke(this.handle);
                Object server = api.levelServer.invoke(level);
                Object list = api.serverPlayerList.invoke(server);
                Map<UUID, Object> byUuid = (Map<UUID, Object>) api.playerListByUuid.invoke(list);
                if (byUuid.putIfAbsent(this.id, this.handle) != null) {
                    throw new IllegalStateException("Bot UUID unavailable");
                }
                Player p = this.player();
                p.setPersistent(false);
                p.setCanPickupItems(false);
                if (p.getGameMode() != GameMode.SURVIVAL) {
                    p.setGameMode(GameMode.SURVIVAL);
                }
                if (p.getGameMode() != GameMode.SURVIVAL) {
                    throw new IllegalStateException("Survival unavailable");
                }
                for (Player viewer : Bukkit.getOnlinePlayers()) {
                    this.show(viewer);
                }
                api.sentListPacket.setBoolean(this.handle, true);
                api.suppressTracker.setBoolean(this.handle, false);
                api.levelAddNewPlayer.invoke(level, this.handle);
                api.playerLoadedHandler.invoke(this.listener, api.playerLoadedPacketCtor.newInstance());
                boolean loaded = (Boolean) api.hasClientLoaded.invoke(this.listener);
                if (!p.isValid() || !p.isOnline() || Bukkit.getPlayer(this.id) != p || !loaded) {
                    throw new IllegalStateException("Paper did not activate bot");
                }
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Failed to activate TrailFang dummy bot", ex);
            }
        }

        void tick() {
            try {
                api.playerDoTick.invoke(this.handle);
                api.channelRunPending.invoke(this.channel);
                api.channelRunScheduled.invoke(this.channel);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }

        @SuppressWarnings("unchecked")
        void leave() {
            try {
                Object level = api.playerLevel.invoke(this.handle);
                Object server = api.levelServer.invoke(level);
                Object list = api.serverPlayerList.invoke(server);
                Map<UUID, Object> byUuid = (Map<UUID, Object>) api.playerListByUuid.invoke(list);
                if (byUuid.remove(this.id, this.handle)) {
                    if (!((Boolean) api.playerIsRemoved.invoke(this.handle))) {
                        api.levelRemovePlayer.invoke(level, this.handle, api.removalDiscarded);
                    }
                    Object packet = api.infoRemoveCtor.newInstance(List.of(this.id));
                    for (Player viewer : Bukkit.getOnlinePlayers()) {
                        Object viewerHandle = api.craftPlayerHandle.invoke(viewer);
                        Object conn = api.playerConnection.get(viewerHandle);
                        api.connectionSend.invoke(conn, packet);
                    }
                }
            } catch (ReflectiveOperationException ignored) {
            } finally {
                try {
                    api.advancementsClear.invoke(api.playerAdvancements.invoke(this.handle));
                    api.textFilterLeave.invoke(api.playerTextFilter.invoke(this.handle));
                    api.playerDisconnect.invoke(this.handle);
                } catch (Throwable ignored) {
                } finally {
                    try { api.channelFinish.invoke(this.channel); } catch (Throwable ignored) {}
                }
            }
        }
    }

    record SpawnResult(UUID ownerId, LivingEntity dummy, int wolves) {}
}
