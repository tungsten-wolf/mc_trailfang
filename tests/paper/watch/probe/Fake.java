package probe;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

/** A player without a client, built the way the game's own GameTestHelper builds its mock player. */
final class Fake {
    final ServerPlayer nms;
    final Player bukkit;
    private final EmbeddedChannel channel;

    Fake(UUID id, String name, World world, double x, double y, double z) throws Exception {
        MinecraftServer server = (MinecraftServer) Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
        ServerLevel level = (ServerLevel) world.getClass().getMethod("getHandle").invoke(world);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(id, name), false);
        this.nms = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());
        this.nms.snapTo(x, y, z, 0F, 0F);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        this.channel = new EmbeddedChannel(new ChannelHandler[]{connection});
        server.getPlayerList().placeNewPlayer(connection, this.nms, cookie);
        this.bukkit = Bukkit.getPlayer(this.nms.getUUID());
        this.bukkit.setGameMode(GameMode.SURVIVAL);
        this.place(x, y, z, true);
    }

    /** Moves like a client would: a position update and a move event, never a teleport. */
    void place(double x, double y, double z, boolean ground) {
        Location from = this.bukkit.getLocation();
        Vec3 step = new Vec3(x - from.getX(), y - from.getY(), z - from.getZ());
        if (Math.hypot(step.x, step.z) > 0.01) this.nms.setYRot((float) Math.toDegrees(Math.atan2(-step.x, step.z)));
        this.nms.setPos(x, y, z);
        this.nms.setOnGround(ground);
        this.nms.setDeltaMovement(Vec3.ZERO);
        if (step.lengthSqr() < 4) this.nms.setKnownMovement(step);
        this.nms.level().getChunkSource().move(this.nms);
        if (step.lengthSqr() > 1e-9) new PlayerMoveEvent(this.bukkit, from, this.bukkit.getLocation()).callEvent();
    }

    /** Messages in the chat of this player. */
    final java.util.List<net.kyori.adventure.text.Component> read = new java.util.ArrayList<>();

    void leave() {
        // Embedded channels have no network tick to finish a kick before a reconnect.
        this.nms.level().getServer().getPlayerList().remove(this.nms);
        if (Bukkit.getPlayer(this.nms.getUUID()) != null) {
            throw new IllegalStateException("Test player still online after leaving");
        }
        this.channel.close();
    }

    /** Sounds that reached this player since the last clear, by name. A stop is written as "stop NAME". */
    final java.util.List<String> heard = new java.util.ArrayList<>();
    /** Item particles that reached this player since the last clear, by item. */
    final java.util.List<String> crumbs = new java.util.ArrayList<>();
    private void hear(Object packet) {
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundBundlePacket b) b.subPackets().forEach(this::hear);
        else if (packet instanceof net.minecraft.network.protocol.game.ClientboundSoundPacket s) this.heard.add(s.getSound().value().location().getPath());
        else if (packet instanceof net.minecraft.network.protocol.game.ClientboundSoundEntityPacket s) this.heard.add(s.getSound().value().location().getPath());
        else if (packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket s && !s.overlay()) this.read.add(io.papermc.paper.adventure.PaperAdventure.asAdventure(s.content()));
        else if (packet instanceof net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket p && p.particle() instanceof net.minecraft.core.particles.ItemParticleOption o) this.crumbs.add(String.valueOf(o.getItem()));
        else if (packet instanceof net.minecraft.network.protocol.game.ClientboundStopSoundPacket s) this.heard.add("stop " + s.getName());
    }

    void look(Location at) {
        Location eye = this.bukkit.getEyeLocation();
        double dx = at.getX() - eye.getX(), dy = at.getY() - eye.getY(), dz = at.getZ() - eye.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        this.nms.setYRot(yaw);
        this.nms.setYHeadRot(yaw);
        this.nms.setXRot((float) Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz))));
    }

    void tick() {
        this.nms.connection.tickClientLoadTimeout();
        this.nms.doTick();
        this.bukkit.setFoodLevel(20);
        for (Object sent; (sent = this.channel.readOutbound()) != null; ) this.hear(sent);
    }

    void click(org.bukkit.entity.Entity e, InteractionHand hand) {
        this.nms.connection.handleInteract(new net.minecraft.network.protocol.game.ServerboundInteractPacket(e.getEntityId(), hand, new Vec3(0, 0.4, 0), this.bukkit.isSneaking()));
    }

    /** A swing as the client sends it. */
    void attack(org.bukkit.entity.Entity e) {
        this.nms.connection.handleAttack(new net.minecraft.network.protocol.game.ServerboundAttackPacket(e.getEntityId()));
    }

    // The server ignores block clicks until the client confirms the last teleport. Nobody does here.
    private void settle() {
        try {
            var f = net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredField("awaitingPositionFromClient");
            f.setAccessible(true);
            f.set(this.nms.connection, null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private int sequence;
    /** Right click with the held block on the top of the given one. */
    void build(int x, int y, int z) {
        this.settle();
        this.nms.connection.handleUseItemOn(new net.minecraft.network.protocol.game.ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
            new net.minecraft.world.phys.BlockHitResult(new Vec3(x + 0.5, y + 1, z + 0.5), net.minecraft.core.Direction.UP, new net.minecraft.core.BlockPos(x, y, z), false), ++this.sequence));
    }
}
