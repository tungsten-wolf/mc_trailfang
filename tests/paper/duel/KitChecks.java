package probe;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Exercise the public player commands against the actual packaged plugins
 * in an empty one-player server. No real account or inventory is used. */
public final class KitChecks extends DuelChecks {
    private Plugin lab;
    private final ItemStack marker=ItemStack.of(Material.APPLE,7);
    private final List<String> commands=List.of("1","rush","learn","learn diamond 2 sprint","learn 3","learn 4","rush 4","1");
    private int index;

    @Override public void onEnable() {
        if(!Boolean.getBoolean("duelChecks"))throw new IllegalStateException("Isolated runs only");
        Bukkit.getScheduler().runTaskLater(this,()->{
            try {
                world=Bukkit.getWorlds().getFirst();
                lab=Objects.requireNonNull(Bukkit.getPluginManager().getPlugin("GuardLab"));
                if(!lab.isEnabled())throw new IllegalStateException("GuardLab disabled");
                enemy=new Fake("TestDuel",world,-6.5,80,.5);
                enemy.bukkit.getInventory().setItem(7,marker.clone());
                command("learn 5");empty();
                command("learn wild");empty();
                command("learn diamond 2 invalid");empty();
                Bukkit.getScheduler().runTaskTimer(this,this::tick,5,1);
            } catch(Throwable e){fail(e);}
        },40);
    }

    void command(String args){
        if(!Bukkit.dispatchCommand(enemy.bukkit,"guard "+args))throw new IllegalStateException(args);
    }
    void empty() throws Exception {
        if(!((Map<?,?>)field(lab,"pack")).isEmpty() || field(lab,"player")!=null)
            throw new IllegalStateException("Unexpected round");
    }

    // Force three ring-outs in this disposable arena. Inspect the actual
    // pack census, then confirm the remaining wolf has released its slot.
    private void shrink(Map<?,?> active) throws Exception {
        if(t==36 || t==56 || t==76) {
            var removed=(Wolf)active.keySet().iterator().next();
            var below=removed.getLocation();
            below.setY(72);
            if(!removed.teleport(below))throw new IllegalStateException("Cannot arrange ring-out");
        }
        if(t!=34 && t!=52 && t!=72 && t!=94)return;
        var plugin=field(lab,"fang");
        var type=Class.forName("dev.trailfang.Pack",true,plugin.getClass().getClassLoader());
        var owners=(Map<?,?>)((Map<?,?>)field(type,"roles")).get(enemy.bukkit);
        var role=owners.get(field(lab,"owner"));
        var members=(List<?>)field(role,"positions");
        var ids=new HashSet<UUID>();
        for(Object member:members)ids.add((UUID)field(member,"id"));
        if(ids.size()!=active.size())throw new IllegalStateException("Stale group size "+ids.size());
        for(Object e:active.keySet()) {
            if(!ids.contains(((Wolf)e).getUniqueId()))throw new IllegalStateException("Stale member");
            if(active.size()==1) {
                var state=((Map<?,?>)field(lab,"states")).get(active.get(e));
                var trial=field(state,"rushTrial");
                var formation=field(trial,"formation");
                if(formation!=null && (int)field(formation,"oldBand")>=0)
                    throw new IllegalStateException("Lone wolf kept a group move");
            }
        }
        log("census "+t+","+ids.size()+","+field(lab,"outs"));
    }

    @Override void tick(){
        try {
            enemy.tick();
            enemy.bukkit.setHealth(20);
            if(index==commands.size()){
                log("done");
                Bukkit.shutdown();
                return;
            }
            String cmd=commands.get(index);
            boolean learned=cmd.startsWith("learn"),rush=learned || cmd.startsWith("rush");
            int count=cmd.contains("diamond")?2:cmd.endsWith("3")?3:cmd.endsWith("4")?4:1;
            if(t==0)command(cmd);
            var active=(Map<?,?>)field(lab,"pack");
            int outs=index==5?(t>76?3:t>56?2:t>36?1:0):0;
            if(active.size()!=count-outs)throw new IllegalStateException("Incorrect count "+cmd);
            for(var e:active.keySet()) {
                var wolf=(Wolf)e;
                var tags=wolf.getScoreboardTags();
                if(tags.contains("trailfang.rush")!=rush || tags.contains("trailfang.learned")!=learned ||
                   tags.contains("trailfang.squad")!=(learned && count>1))
                    throw new IllegalStateException("Incorrect mode "+cmd);
                if(count==2 && !"rush_learn_diamond_sprint".equals(((Map<?,?>)field(lab,"kits")).get(wolf)))
                    throw new IllegalStateException("Incorrect kit");
                if(index==1 && t==1)wolf.getLocation().getBlock().setType(Material.WATER,false);
                if(index==1 && t==4)fill(-9,9,80,80,-9,9,Material.AIR);
            }
            if(index==5)shrink(active);
            if(++t==(index==5?96:35)) {
                command("stop");
                empty();
                if(!marker.equals(enemy.bukkit.getInventory().getItem(7)))
                    throw new IllegalStateException("Inventory changed");
                log("result "+index+","+count+","+rush+","+learned);
                t=0;
                index++;
            }
        }catch(Throwable e){fail(e);}
    }
}
