package lab;

import java.io.IOException;
import java.util.*;
import java.nio.file.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;

/** Hints for explicitly resetting this private test fixture. A missing lookup
 * never implies death. An unloaded resident is located by its last chunk. */
final class GuardLabResidents implements Listener {
    private record Place(int x,int z) {}
    private final Map<UUID,Place> places=new HashMap<>();
    private final Set<UUID> dead=new HashSet<>();
    private final Map<UUID,Integer> ids;
    private final GuardLab app;
    private final World world;
    private final Path hints,marker;
    GuardLabResidents(GuardLab app,World world,Path marker,Map<UUID,Integer> ids)throws IOException{
        this.app=app;this.world=world;this.ids=ids;this.marker=marker;
        if(ids.size()!=4)throw new IOException("Duplicate cottage ID");
        hints=marker.resolveSibling("wild-locations.txt");
        if(Files.isRegularFile(hints)){
            for(String line:Files.readAllLines(hints)){
                String[] fields=line.split(" ");
                UUID id=UUID.fromString(fields[0]);
                if(!ids.containsKey(id))continue;
                if(fields.length==2 && fields[1].equals("dead"))dead.add(id);
                else if(fields.length==3)places.put(id,new Place(Integer.parseInt(fields[1]),Integer.parseInt(fields[2])));
                else throw new IOException("Invalid cottage location");
            }
        }
        Bukkit.getPluginManager().registerEvents(this,app);
    }
    static void write(Path file,List<String> rows)throws IOException{
        Path staged=Files.createTempFile(file.getParent(),file.getFileName().toString(),".tmp");
        Files.write(staged,rows);
        try{Files.move(staged,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException e){Files.move(staged,file,StandardCopyOption.REPLACE_EXISTING);}
    }
    private void save(){
        var rows=new ArrayList<String>();
        for(var id:ids.keySet()){
            Place last=places.get(id);
            if(dead.contains(id))rows.add(id+" dead");
            else if(last!=null)rows.add(id+" "+last.x+" "+last.z);
        }
        try{write(hints,rows);}
        catch(IOException failure){app.getLogger().log(Level.SEVERE,"Unable to save cottage locations",failure);}
    }
    private void remember(Entity e){
        var loc=e.getLocation();
        places.put(e.getUniqueId(),new Place(loc.getBlockX()>>4,loc.getBlockZ()>>4));
    }
    void snapshot(){
        for(UUID id:ids.keySet()){
            if(world.getEntity(id) instanceof Wolf w && w.isValid() && !w.isDead()){
                dead.remove(id);remember(w);
            }
        }
        save();
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void death(EntityDeathEvent e){
        if(e.getEntity() instanceof Wolf w && ids.containsKey(w.getUniqueId())){
            dead.add(w.getUniqueId());
            save();
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void unload(EntitiesUnloadEvent e){
        if(e.getWorld()!=world)return;
        boolean dirty=false;
        for(var entity:e.getEntities())if(ids.containsKey(entity.getUniqueId())){
            remember(entity);dirty=true;
        }
        if(dirty)save();
    }
    void locate(){
        for(var id:ids.keySet()){
            var place=places.get(id);
            if(place!=null && !dead.contains(id) && world.getEntity(id)==null &&
                    world.isChunkGenerated(place.x,place.z))world.addPluginChunkTicket(place.x,place.z,app);
        }
    }
    boolean located(Map<Wolf,Integer> found){
        for(var entry:ids.entrySet()){
            UUID id=entry.getKey();
            if(found.containsValue(entry.getValue()))continue;
            var entity=Bukkit.getEntity(id);
            if(!dead.contains(id) || entity!=null && !entity.isDead())return false;
        }
        return true;
    }
    void replace(int slot,Wolf w)throws IOException{
        UUID old=ids.entrySet().stream().filter(e->e.getValue()==slot).findFirst().orElseThrow().getKey();
        if(!dead.contains(old))throw new IllegalStateException("No confirmed vacancy");
        String[] rows=new String[5];
        rows[0]=world.getUID()+" "+GuardLabHouse.SEED;
        ids.forEach((id,i)->rows[i+1]=(slot==i?w.getUniqueId():id).toString());
        write(marker,Arrays.asList(rows));
        ids.remove(old);ids.put(w.getUniqueId(),slot);
        places.remove(old);dead.remove(old);remember(w);save();
    }
}
