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
    /** Never hungry. Otherwise food runs out as in the game. */
    boolean fed = true;

    Fake(String name, World world, double x, double y, double z) throws Exception {
        MinecraftServer server = (MinecraftServer) Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
        ServerLevel level = (ServerLevel) world.getClass().getMethod("getHandle").invoke(world);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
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

    void look(Location at) {
        Location eye = this.bukkit.getEyeLocation();
        double dx = at.getX() - eye.getX(), dy = at.getY() - eye.getY(), dz = at.getZ() - eye.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        this.nms.setYRot(yaw);
        this.nms.setYHeadRot(yaw);
        this.nms.setXRot((float) Math.toDegrees(-Math.atan2(dy, Math.hypot(dx, dz))));
    }

    void tick() {
        this.nms.doTick();
        if (this.fed) this.bukkit.setFoodLevel(20);
        this.channel.releaseOutbound();
    }

    void draw() { this.nms.startUsingItem(InteractionHand.MAIN_HAND); }
    void loose() { this.nms.releaseUsingItem(); }
}
