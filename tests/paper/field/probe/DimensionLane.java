package probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import static probe.FieldProbe.Y;

/** Put the original pet on disk with the owner offline. Log in only after
 * both the chunk and the entity have disappeared from the live server. */
final class DimensionLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("NETHERHOME","ENDHOME","WINGHOME","LATEHOME","SITHOME","NOAIHOME",
        "RETRYHOME","TOHELLHOME","TOENDHOME","TOFARHOME","ARCHIVEHOME","DISCOVERHOME","MIXHOME");
    private static final boolean SEED = Boolean.getBoolean("prepare.pets");
    private boolean disk() { return kind.equals("ARCHIVEHOME") || kind.equals("DISCOVERHOME"); }
    private Path saved() { return Path.of("source-pet-"+index+".txt"); }
    private final World source, target, second;
    private final java.util.List<UUID> pack = new java.util.ArrayList<>();
    private final int cx, cz;
    private UUID id;
    private int unloaded, joined, ready, reloaded, arrived, invalid, original, warm, ticket, unsafeMoves;
    private double separation = -1;
    private int asleep;
    private void inspect(Wolf pet, int t, String reason) {
        if (!Boolean.getBoolean("trace")) return;
        String where = pet.getWorld().getEnvironment()+" "+pet.getLocation().getBlockX()+","+pet.getLocation().getBlockY()+","+pet.getLocation().getBlockZ();
        var armor = pet.getEquipment().getItem(EquipmentSlot.BODY);
        int wear = armor.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable piece ? piece.getDamage() : -1;
        String details = " t="+t+" "+where+" hp="+f(pet.getHealth())+" gear="+armor.getType()+" wear="+wear+
            " tamed="+pet.isTamed()+" owner="+ownerId(0).equals(pet.getOwnerUniqueId())+" collar="+pet.getCollarColor()+
            " tag="+pet.getScoreboardTags().contains("cross_pet_"+run);
        app.getLogger().info("STATE "+kind+" "+run+" "+reason+details);
    }

    @Override void hurt(org.bukkit.event.entity.EntityDamageEvent e, int tick) {
        if (e.getEntity() instanceof Wolf pet && pet.getUniqueId().equals(id)) {
            Entity source = e.getDamageSource().getCausingEntity();
            inspect(pet,tick,"hurt-"+e.getCause()+"-"+(source == null ? "none" : source.getType())
                +"-"+e.getDamageSource().getDamageType().getKey()+"-"+f(e.getDamage()));
        }
        if (owner!=null) super.hurt(e,tick);
    }

    private boolean retry() { return kind.equals("RETRYHOME"); }
    private boolean reverse() { return kind.startsWith("TO"); }
    // A separate arena with the same landing deck and height, away from the central End fight.
    private int destinationX() { return kind.equals("TOFARHOME") ? 40 : 0; }

    DimensionLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        World.Environment env = (kind.equals("ENDHOME") || kind.equals("TOENDHOME") || kind.equals("TOFARHOME") || disk() && index%2==1)
            ? World.Environment.THE_END : World.Environment.NETHER;
        World dimension = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment()==env).findFirst().orElseThrow();
        source = reverse() ? world : dimension;
        target = reverse() ? dimension : world;
        second = kind.equals("MIXHOME") ? Bukkit.getWorlds().stream()
            .filter(w -> w.getEnvironment()==World.Environment.THE_END).findFirst().orElseThrow() : null;
        cx = 20 + 7 * (kind.equals("NETHERHOME") || kind.equals("ENDHOME") ? 0 :
            kind.equals("WINGHOME") ? 1 : kind.equals("LATEHOME") ? 2 : kind.equals("SITHOME") ? 3 :
            retry() ? 5 : kind.equals("TOHELLHOME") ? 6 : kind.equals("TOFARHOME") ? 9 : reverse() ? 7 : second!=null ? 8 : 4);
        cz = z >> 4;
    }
    @Override String header() {
        return "scene,run,unloaded,login,groundReady,seen,arrived,separation,badState,original,earlyLoad,tickets,unsafe,asleep";
    }
    @Override String row() {
        return String.join(",",kind,""+run,""+unloaded,""+joined,""+ready,""+reloaded,""+arrived,
            f(separation),""+invalid,""+original,""+warm,""+ticket,""+unsafeMoves,""+asleep);
    }

    private java.util.List<World> origins() {
        return second==null ? java.util.List.of(source) : java.util.List.of(source,second);
    }

    @Override void build() {
        for (World w:origins()) w.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
        if (disk() && !SEED) {
            if (source.isChunkLoaded(cx,cz)) throw new AssertionError("Source unexpectedly loaded at restart");
            deck(0,20,8);
            return;
        }
        for (World w:origins()) {
            w.getChunkAt(cx,cz).addPluginChunkTicket(app);
            for(int x=2; x<=14; x++) for(int k=2; k<=14; k++) for(int y=-1; y<=3; y++)
                w.getBlockAt(cx*16+x,Y+y,cz*16+k).setType(y<0 || x==2 || k==2 || x==14 || k==14 ?
                    Material.STONE : Material.AIR,false);
        }
        if (kind.equals("LATEHOME") || retry()) block(10,-1,0,Material.STONE);
        else deck(0,20,8);
        if (reverse()) {
            target.setGameRule(org.bukkit.GameRules.SPAWN_MOBS,false);
            target.getChunkAt(destinationX(),cz).addPluginChunkTicket(app);
            for (int x=1; x<16; x++) for (int k=1; k<16; k++) for(int h=-1; h<=3; h++)
                target.getBlockAt(destinationX()*16+x,Y+h,cz*16+k).setType(h<0?Material.STONE:Material.AIR,false);
        }
    }
    @Override void spawn() throws Exception {
        if (disk() && !SEED) {
            id=UUID.fromString(Files.readString(saved()));
            if (Bukkit.getEntity(id)!=null) throw new AssertionError("Source pet already loaded at restart");
            return;
        }
        wolf = spawnPet(source,8.5);
        id=wolf.getUniqueId();
        if (second!=null) {
            pack.add(spawnPet(source,5.5).getUniqueId());
            pack.add(spawnPet(second,8.5).getUniqueId());
        }
        if (disk()) Files.writeString(saved(),id.toString());
    }

    private Wolf spawnPet(World level,double dx) {
        Location in = new Location(level,cx*16+dx,Y,cz*16+8.5);
        return level.spawn(in,Wolf.class,w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(ownerId(0)));
            w.setCollarColor(DyeColor.PURPLE);
            w.getEquipment().setItem(EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR));
            w.addScoreboardTag("cross_pet_" + run);
            if (kind.equals("SITHOME")) w.setSitting(true);
            if (kind.equals("NOAIHOME")) w.setAI(false);
        });
    }

    private boolean together() {
        for (UUID uid : pack) {
            if (!(Bukkit.getEntity(uid) instanceof Wolf w) || w.getWorld()!=target || !w.isValid()
                    || !ownerId(0).equals(w.getOwnerUniqueId()) || w.getCollarColor()!=DyeColor.PURPLE
                    || !w.getScoreboardTags().contains("cross_pet_" + run)
                    || w.getEquipment().getItem(EquipmentSlot.BODY).getType()!=Material.WOLF_ARMOR) return false;
        }
        return true;
    }
    @Override int length() { return SEED ? 100 : 620; }

    @Override void play(int t) {
        if (unloaded==0 && t%12==1) for (World level:origins()) {
            if (t==1) level.removePluginChunkTicket(cx,cz,app);
            if (level.isChunkLoaded(cx,cz)) level.unloadChunkRequest(cx,cz);
        }
        Entity found=Bukkit.getEntity(id);
        if (unloaded==0 && found==null && origins().stream().noneMatch(w -> w.isChunkLoaded(cx,cz))
                && pack.stream().noneMatch(uid -> Bukkit.getEntity(uid)!=null)) unloaded=t;
        if (Boolean.getBoolean("trace") && t==1)
            app.getLogger().info("SOURCE "+kind+" "+run+" "+id+" "+source.getUID()+" "+cx+" "+cz
                +(wolf==null?"":(" sit="+wolf.isSitting()+" aware="+wolf.isAware()+" ai="+wolf.hasAI())));
        if (Boolean.getBoolean("trace") && t%20==0 && arrived==0 && source.isChunkLoaded(cx,cz))
            app.getLogger().info("FOUND "+kind+" "+run+" t="+t+" entity="+(found!=null));
        if (SEED) return;
        if (unloaded>0 && t==unloaded+8) {
            joined=t;
            try { owner=fake(0,10.5,0); } catch (Exception e) { throw new IllegalStateException(e); }
            if (reverse() && !owner.bukkit.teleport(new Location(target,destinationX()*16+8.5,Y,cz*16+8.5)))
                throw new AssertionError("Player failed to change worlds");
            if (kind.equals("WINGHOME") || kind.equals("LATEHOME") || retry())
                owner.bukkit.getInventory().setChestplate(ItemStack.of(Material.ELYTRA));
            else ready=t;
        }
        if (owner==null) return;
        if (kind.equals("WINGHOME")) {
            boolean flying=t<joined+100;
            owner.place(10.5, flying ? Y+12 : Y, z+.5, !flying);
            owner.bukkit.setGliding(flying);
            if (flying && source.isChunkLoaded(cx,cz)) warm++;
            if (!flying && ready==0) ready=t;
        } else if (retry() && reloaded>0 && t>=reloaded+140 && ready==0) {
            if (found==null && !source.isChunkLoaded(cx,cz)) {
                asleep=t;
                ready=t;
                deck(0,20,8);
            } else source.unloadChunkRequest(cx,cz);
        } else if (kind.equals("LATEHOME") && t==joined+110) {
            deck(0,20,8);
            ready=t;
        }
        if (found instanceof Wolf w && w.isValid()) {
            if (reloaded==0) reloaded=t;
            if (w.getWorld()==target) {
                if (arrived==0 && together()) {
                    arrived=t;
                    inspect(w,t,"arrival");
                    separation=w.getLocation().distance(owner.bukkit.getLocation());
                    if (ready==0 || w.getY()<Y-.1 || !w.getLocation().subtract(0,.1,0).getBlock().getType().isSolid()) unsafeMoves++;
                }
                if (!w.isTamed() || !ownerId(0).equals(w.getOwnerUniqueId()) || w.getCollarColor()!=DyeColor.PURPLE
                        || !w.getScoreboardTags().contains("cross_pet_" + run)
                        || w.getEquipment().getItem(EquipmentSlot.BODY).getType()!=Material.WOLF_ARMOR) {
                    if (invalid==0) inspect(w,t,"first-change");
                    invalid++;
                }
                if (t==length()) inspect(w,t,"final");
            }
        }
        if (t==length()) {
            for (World level:origins()) {
                for (var e : level.getPluginChunkTickets().entrySet()) if (e.getKey().getName().equals("TrailFang"))
                    for (var chunk : e.getValue()) if (chunk.getX()==cx && chunk.getZ()==cz) ticket++;
                // Reopen the exact source chunks to check that no copy remains.
                for (Entity e : level.getChunkAt(cx,cz).getEntities())
                    if (e instanceof Wolf && (id.equals(e.getUniqueId()) || e.getScoreboardTags().contains("cross_pet_" + run))) original++;
            }
            if (arrived!=0 && (!(Bukkit.getEntity(id) instanceof Wolf w) || w.getWorld()!=target || !w.isValid() || !together())) invalid++;
        }
    }
    @Override void sample(int t) {}
    @Override void close() {
        if (SEED && unloaded!=0) return;
        if (unloaded==0 || joined==0 || ready==0)
            throw new IllegalStateException("Missing setup "+row()+" sourceLoaded="+source.isChunkLoaded(cx,cz));
        Entity w=Bukkit.getEntity(id);
        if (w!=null) w.remove();
        for (UUID uid : pack) {
            Entity pet=Bukkit.getEntity(uid);
            if (pet!=null) pet.remove();
        }
        if (reverse()) target.removePluginChunkTicket(destinationX(),cz,app);
        super.close();
    }
}
