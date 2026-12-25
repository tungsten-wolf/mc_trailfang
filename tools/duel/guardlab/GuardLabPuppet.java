package lab;

import java.lang.reflect.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

// A real server player whose missing client is played here: keys, physics
// between ticks and pushes that a client would apply. Reflection keeps the
// lab building against the API alone, like the dummy owner of TrailFang.
final class GuardLabPuppet {
    private static Bridge bridge;
    private final Bridge api;
    private final Object handle,channel;
    // Where a client would be drifting. The server only learns positions.
    private Object motion;
    final Player player;
    GuardLabPuppet(String name,Location at) throws ReflectiveOperationException {
        if(bridge==null)bridge=new Bridge(at.getWorld());
        api=bridge;
        Object level=api.worldHandle.invoke(at.getWorld());
        Object server=api.server.invoke(Bukkit.getServer());
        // The same identity each time. Nothing about it is ever saved.
        var id=UUID.nameUUIDFromBytes(("GuardLab:"+name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if(Bukkit.getPlayer(id)!=null)throw new IllegalStateException(name+" is already here");
        Object cookie=api.cookie.invoke(null,api.profile.newInstance(id,name),false);
        handle=api.newPlayer.newInstance(server,level,api.cookieProfile.invoke(cookie),api.cookieClient.invoke(cookie));
        api.snap.invoke(handle,at.getX(),at.getY(),at.getZ(),at.getYaw(),0f);
        Object connection=api.newConnection.newInstance(api.serverbound);
        var handlers=Array.newInstance(api.channelHandler,1);
        Array.set(handlers,0,connection);
        channel=api.newChannel.newInstance(handlers);
        motion=api.still;
        try {
            api.join.invoke(api.playerList.invoke(server),connection,handle,cookie);
            player=Objects.requireNonNull(Bukkit.getPlayer(id));
            player.setPersistent(false);
            player.setCanPickupItems(false);
            player.setGameMode(GameMode.SURVIVAL);
            if(!player.teleport(at))throw new IllegalStateException("Cannot place "+name);
            api.loaded.invoke(api.connection.get(handle),api.newLoaded.newInstance());
        }catch(ReflectiveOperationException | RuntimeException e){
            leave();
            throw e;
        }
    }
    private void look(float yaw,float pitch) throws ReflectiveOperationException {
        api.yaw.invoke(handle,yaw);
        api.head.invoke(handle,yaw);
        api.pitch.invoke(handle,pitch);
    }
    // Forward and side are held keys: -1, 0 or 1.
    void tick(float yaw,float pitch,int forward,int side,boolean jump) throws ReflectiveOperationException {
        receive();
        look(yaw,pitch);
        api.forward.setFloat(handle,forward);
        api.side.setFloat(handle,side);
        api.jump.invoke(handle,jump);
        var from=player.getLocation();
        api.setMotion.invoke(handle,motion);
        api.tick.invoke(handle);
        motion=api.motion.invoke(handle);
        // As with a real client, the server does not know this speed.
        api.setMotion.invoke(handle,api.still);
        var to=player.getLocation();
        var step=to.toVector().subtract(from.toVector());
        if(step.lengthSquared()<4)api.known.invoke(handle,api.vector.newInstance(step.getX(),step.getY(),step.getZ()));
        api.chunks.invoke(api.source.invoke(api.worldHandle.invoke(to.getWorld())),handle);
        if(!from.equals(to))new PlayerMoveEvent(player,from,to).callEvent();
    }
    boolean blocked() throws ReflectiveOperationException {return api.wall.getBoolean(handle);}
    // Knockback reaches a client as its new speed. The rest is only sight and sound.
    private void receive() throws ReflectiveOperationException {
        for(Object packet;(packet=api.read.invoke(channel))!=null;){
            if(api.push.isInstance(packet) && (int)api.pushed.invoke(packet)==player.getEntityId())
                motion=api.pushSpeed.invoke(packet);
            api.release.invoke(null,packet);
        }
    }
    void leave() throws ReflectiveOperationException {
        try {
            var id=(UUID)api.uuid.invoke(handle);
            if(Bukkit.getPlayer(id)!=null)api.quit.invoke(api.playerList.invoke(api.server.invoke(Bukkit.getServer())),handle);
        }finally{
            api.close.invoke(channel);
        }
    }
    private static final class Bridge {
        final Method worldHandle,server,playerList,cookie,cookieProfile,cookieClient,join,quit,snap,loaded,uuid,
                yaw,head,pitch,jump,tick,motion,setMotion,known,source,chunks,read,release,close,pushed,pushSpeed;
        final Constructor<?> profile,newPlayer,newConnection,newChannel,newLoaded,vector;
        final Field connection,forward,side,wall;
        final Class<?> channelHandler,push;
        final Object serverbound,still;
        Bridge(World world) throws ReflectiveOperationException {
            worldHandle=world.getClass().getMethod("getHandle");
            server=Bukkit.getServer().getClass().getMethod("getServer");
            var level=worldHandle.getReturnType();
            var craft=level.getClassLoader();
            var game=craft.loadClass("net.minecraft.server.MinecraftServer");
            var person=craft.loadClass("net.minecraft.server.level.ServerPlayer");
            var account=craft.loadClass("com.mojang.authlib.GameProfile");
            var login=craft.loadClass("net.minecraft.server.network.CommonListenerCookie");
            var wire=craft.loadClass("net.minecraft.network.Connection");
            var flow=craft.loadClass("net.minecraft.network.protocol.PacketFlow");
            var speed=craft.loadClass("net.minecraft.world.phys.Vec3");
            var embedded=craft.loadClass("io.netty.channel.embedded.EmbeddedChannel");
            var ready=craft.loadClass("net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket");
            channelHandler=craft.loadClass("io.netty.channel.ChannelHandler");
            push=craft.loadClass("net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket");
            playerList=game.getMethod("getPlayerList");
            var list=playerList.getReturnType();
            cookie=login.getMethod("createInitial",account,boolean.class);
            cookieProfile=login.getMethod("gameProfile");
            cookieClient=login.getMethod("clientInformation");
            join=list.getMethod("placeNewPlayer",wire,person,login);
            quit=list.getMethod("remove",person);
            snap=person.getMethod("snapTo",double.class,double.class,double.class,float.class,float.class);
            uuid=person.getMethod("getUUID");
            yaw=person.getMethod("setYRot",float.class);
            head=person.getMethod("setYHeadRot",float.class);
            pitch=person.getMethod("setXRot",float.class);
            jump=person.getMethod("setJumping",boolean.class);
            tick=person.getMethod("doTick");
            motion=person.getMethod("getDeltaMovement");
            setMotion=person.getMethod("setDeltaMovement",speed);
            known=person.getMethod("setKnownMovement",speed);
            source=level.getMethod("getChunkSource");
            chunks=craft.loadClass("net.minecraft.server.level.ServerChunkCache").getMethod("move",person);
            read=embedded.getMethod("readOutbound");
            close=embedded.getMethod("finishAndReleaseAll");
            release=craft.loadClass("io.netty.util.ReferenceCountUtil").getMethod("release",Object.class);
            pushed=push.getMethod("id");
            pushSpeed=push.getMethod("movement");
            profile=account.getConstructor(UUID.class,String.class);
            newPlayer=person.getConstructor(game,level,account,cookieClient.getReturnType());
            newConnection=wire.getConstructor(flow);
            newChannel=embedded.getConstructor(channelHandler.arrayType());
            newLoaded=ready.getConstructor();
            vector=speed.getConstructor(double.class,double.class,double.class);
            connection=person.getField("connection");
            loaded=connection.getType().getMethod("handleAcceptPlayerLoad",ready);
            forward=person.getField("zza");
            side=person.getField("xxa");
            wall=person.getField("horizontalCollision");
            serverbound=flow.getField("SERVERBOUND").get(null);
            still=speed.getField("ZERO").get(null);
        }
    }
}
