package dev.trailfang;

import org.bukkit.World;
import org.bukkit.event.*;
import org.bukkit.event.world.WorldLoadEvent;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * One-time read-only import for pets saved before this plugin was installed.
 * No Bukkit access on the worker. The result is a location hint, never a spawn request.
 */
final class ExistingWolves implements Listener {
    record Hint(UUID wolf, Roster.Entry entry) {}
    record Finished(UUID world, int skipped) {}
    private static final Pattern REGION=Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static final int MAX=8*1024*1024;
    private final TrailFang app;
    private final Set<UUID> started=new HashSet<>();
    private final Queue<Object> results=new ConcurrentLinkedQueue<>();
    private final ExecutorService reader=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("TrailFang-import").factory());

    ExistingWolves(TrailFang app) { this.app=app; }
    @EventHandler public void load(WorldLoadEvent event) { begin(event.getWorld()); }
    private Path marker(UUID id) { return app.getDataFolder().toPath().resolve("indexed-"+id+".done"); }
    void begin(World world) {
        UUID id=world.getUID();
        if (!app.getConfig().getBoolean("movement.discover-existing-wolves",true) || !started.add(id)
                || Files.exists(marker(id))) return;
        Path folder=world.getWorldPath().resolve("entities");
        if (!Files.isDirectory(folder)) {
            var key=world.getKey();
            Path level=app.getServer().getLevelDirectory().toAbsolutePath().normalize();
            Path other=level.resolve("dimensions").resolve(key.getNamespace()).resolve(key.getKey()).resolve("entities").normalize();
            if (!other.startsWith(level) || !Files.isDirectory(other)) return;
            folder=other;
        }
        Path input=folder;
        reader.submit(()->{
            int errors=0;
            try (var files=Files.newDirectoryStream(input,"r.*.*.mca")) {
                for (Path path:files) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) continue;
                    try { errors+=scan(path,id,results::offer); }
                    catch (IOException | RuntimeException error) { errors++; }
                }
            } catch (IOException | RuntimeException error) { errors++; }
            if (!Thread.currentThread().isInterrupted()) results.offer(new Finished(id,errors));
        });
    }
    void drain() {
        for (int i=0;i<128;i++) {
            Object result=results.poll();
            if (result==null) return;
            if (result instanceof Hint h) app.roster.seed(h);
            if (result instanceof Finished end) {
                if (end.skipped>0) app.getLogger().warning("Wolf location import skipped sections: "+end.skipped);
                if (app.roster.flush()) {
                    try { Files.writeString(marker(end.world),end.skipped==0?"2\n":"2 skipped="+end.skipped+"\n"); }
                    catch (IOException ex) { app.getLogger().warning("Wolf index marker: "+ex.getMessage()); }
                } else app.getLogger().warning("Wolf location import could not save roster");
            }
        }
    }
    void close() { reader.shutdownNow(); }

    static int scan(Path file,UUID world,Consumer<Hint> sink) throws IOException {
        var match=REGION.matcher(file.getFileName().toString());
        if (!match.matches()) return 0;
        int rx=Integer.parseInt(match.group(1)), rz=Integer.parseInt(match.group(2)), skipped=0;
        try (RandomAccessFile region=new RandomAccessFile(file.toFile(),"r")) {
            if (region.length()==0) return 0;
            if (region.length()<8192) return 1;
            int[] offsets=new int[1024];
            for(int i=0;i<1024;i++) offsets[i]=region.readInt();
            for(int i=0;i<1024;i++) {
                if (Thread.currentThread().isInterrupted()) return skipped;
                int value=offsets[i];
                if (value==0) continue;
                int x=rx*32+(i&31), z=rz*32+(i>>5);
                long pos=(value>>>8)*4096L;
                try {
                    if (pos<8192 || pos+5>region.length()) { skipped++; continue; }
                    region.seek(pos);
                    int length=region.readInt()-1, format=region.readUnsignedByte();
                    if (length<0 || length>MAX || length+5>(value&255)*4096 || pos+5+length>region.length()) { skipped++; continue; }
                    byte[] bytes;
                    if ((format&0x80)!=0) {
                        Path out=file.resolveSibling("c."+x+"."+z+".mcc");
                        if (!Files.isRegularFile(out,LinkOption.NOFOLLOW_LINKS) || Files.size(out)>MAX) { skipped++; continue; }
                        try (InputStream in=Files.newInputStream(out)) { bytes=in.readNBytes(MAX+1); }
                    } else { bytes=new byte[length]; region.readFully(bytes); }
                    try (InputStream unzip=decompress(format&127,new ByteArrayInputStream(bytes))) {
                        byte[] nbt=unzip.readNBytes(MAX+1);
                        if (nbt.length>MAX) { skipped++; continue; }
                        parse(nbt,new Roster.Region(world,x,z),sink);
                    }
                } catch (IOException | RuntimeException badChunk) { skipped++; }
                if ((i&15)==15) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
            }
        }
        return skipped;
    }

    private static InputStream decompress(int format,InputStream in) throws IOException {
        return switch(format) {
            case 1 -> new GZIPInputStream(in);
            case 2 -> new InflaterInputStream(in);
            case 3 -> in;
            case 4 -> {
                try { yield (InputStream) Class.forName("net.jpountz.lz4.LZ4BlockInputStream")
                        .getConstructor(InputStream.class).newInstance(in); }
                catch (ReflectiveOperationException unavailable) { throw new IOException(unavailable); }
            }
            default -> throw new IOException("Unknown MCA compression");
        };
    }
    private static int length(DataInputStream in) throws IOException {
        int n=in.readInt();
        if (n<0 || n>MAX) throw new IOException("Invalid NBT length");
        return n;
    }
    private static void skip(DataInputStream in,int type,int depth) throws IOException {
        if (depth>48) throw new IOException("NBT nesting limit");
        switch(type) {
            case 1 -> in.skipNBytes(1);
            case 2 -> in.skipNBytes(2);
            case 3,5 -> in.skipNBytes(4);
            case 4,6 -> in.skipNBytes(8);
            case 7 -> in.skipNBytes(length(in));
            case 8 -> in.skipNBytes(in.readUnsignedShort());
            case 9 -> {
                int tag=in.readUnsignedByte(), n=length(in);
                if (n>in.available()) throw new EOFException();
                for(int i=0;i<n;i++) skip(in,tag,depth+1);
            }
            case 10 -> {
                for(int tag;(tag=in.readUnsignedByte())!=0;) {
                    in.skipNBytes(in.readUnsignedShort()); skip(in,tag,depth+1);
                }
            }
            case 11 -> in.skipNBytes(4L*length(in));
            case 12 -> in.skipNBytes(8L*length(in));
            default -> throw new IOException("Unknown NBT tag");
        }
    }
    private static UUID uuid(DataInputStream in,int tag) throws IOException {
        if (tag==11) {
            int n=length(in);
            if (n==4) return new UUID(in.readLong(),in.readLong());
            in.skipNBytes(4L*n);
        } else if (tag==8) {
            try { return UUID.fromString(in.readUTF()); } catch (IllegalArgumentException ignored) {}
        } else skip(in,tag,0);
        return null;
    }
    static void parse(byte[] raw,Roster.Region region,Consumer<Hint> sink) throws IOException {
        try (DataInputStream in=new DataInputStream(new ByteArrayInputStream(raw))) {
            if (in.readUnsignedByte()!=10) throw new IOException("Not an NBT compound");
            in.skipNBytes(in.readUnsignedShort());
            for (int type;(type=in.readUnsignedByte())!=0;) {
                String key=in.readUTF();
                if (type!=9 || !key.equals("Entities")) { skip(in,type,0); continue; }
                int tag=in.readUnsignedByte(), count=length(in);
                if (count>in.available() || count>0 && tag!=10) throw new IOException("Invalid entity list");
                for (int i=0;i<count;i++) {
                    boolean wolf=false, follow=true;
                    UUID id=null,owner=null;
                    for (int t;(t=in.readUnsignedByte())!=0;) {
                        String name=in.readUTF();
                        if (t==8 && name.equals("id")) wolf=in.readUTF().equals("minecraft:wolf");
                        else if (name.equals("UUID")) id=uuid(in,t);
                        else if (name.equals("Owner")) owner=uuid(in,t);
                        else if (t==1 && (name.equals("Sitting") || name.equals("NoAI"))) {
                            if (in.readByte()!=0) follow=false;
                        } else {
                            if (name.equals("leash") || name.equals("Leash") || name.equals("Passengers")) follow=false;
                            skip(in,t,0);
                        }
                    }
                    if (wolf && id!=null && owner!=null) sink.accept(new Hint(id,new Roster.Entry(owner,region,follow)));
                }
                return;
            }
        }
    }
}
