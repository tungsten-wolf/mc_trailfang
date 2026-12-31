package lab;

import java.util.*;
import org.bukkit.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import net.kyori.adventure.text.Component;

/** Things lent for one scene. Each stack is marked and taken back at the end, or at the next join after a crash.
 * Armour of the player stays in the same inventory meanwhile and goes back on. */
final class GuardLabKit {
    private static final List<EquipmentSlot> WORN=List.of(EquipmentSlot.FEET,EquipmentSlot.LEGS,EquipmentSlot.CHEST,EquipmentSlot.HEAD);
    private final NamespacedKey lent,worn;
    GuardLabKit(Plugin app){
        lent=new NamespacedKey(app,"lent");
        worn=new NamespacedKey(app,"worn");
    }
    static ItemStack of(Material m,int amount,Object... enchants){
        var item=ItemStack.of(m,amount);
        for(int i=0;i<enchants.length;i+=2)item.addUnsafeEnchantment((Enchantment)enchants[i],(int)enchants[i+1]);
        return item;
    }
    static List<ItemStack> netherite(){
        var all=new ArrayList<ItemStack>();
        for(String piece:List.of("BOOTS","LEGGINGS","CHESTPLATE","HELMET"))
            all.add(of(Material.valueOf("NETHERITE_"+piece),1,Enchantment.PROTECTION,4,Enchantment.UNBREAKING,3));
        return all;
    }
    boolean isLent(ItemStack item){
        return item!=null && !item.isEmpty() && item.getPersistentDataContainer().has(lent);
    }
    private void mark(ItemStack item){
        item.editPersistentDataContainer(data->data.set(lent,PersistentDataType.BOOLEAN,true));
        item.editMeta(meta->meta.lore(List.of(Component.text("시나리오가 끝나면 회수합니다"))));
    }
    /** Free slots that lending all this takes. */
    static int room(Player p,List<ItemStack> armour,List<ItemStack> things){
        int need=things.size();
        for(int i=0;i<armour.size();i++)if(!p.getInventory().getItem(WORN.get(i)).isEmpty())need++;
        for(var item:p.getInventory().getStorageContents())if(item==null || item.isEmpty())need--;
        return need;
    }
    void lend(Player p,List<ItemStack> armour,List<ItemStack> things){
        var inventory=p.getInventory();
        for(int i=0;i<armour.size();i++){
            var slot=WORN.get(i);
            var own=inventory.getItem(slot).clone();
            mark(armour.get(i));
            inventory.setItem(slot,armour.get(i));
            if(own.isEmpty())continue;
            own.editPersistentDataContainer(data->data.set(worn,PersistentDataType.STRING,slot.name()));
            inventory.setItem(empty(inventory),own);
        }
        // On the hotbar where it has room, and without joining stacks of the player.
        for(var item:things){
            mark(item);
            inventory.setItem(empty(inventory),item);
        }
    }
    private static int empty(PlayerInventory inventory){
        int slot=inventory.firstEmpty();
        if(slot<0)throw new IllegalStateException("No room for the things of this scene");
        return slot;
    }
    void takeBack(Player p){
        var inventory=p.getInventory();
        if(isLent(p.getItemOnCursor()))p.setItemOnCursor(null);
        for(int i=0;i<inventory.getSize();i++)if(isLent(inventory.getItem(i)))inventory.setItem(i,null);
        for(int i=0;i<inventory.getSize();i++){
            var own=inventory.getItem(i);
            if(own==null || own.isEmpty())continue;
            var name=own.getPersistentDataContainer().get(worn,PersistentDataType.STRING);
            if(name==null)continue;
            own.editPersistentDataContainer(data->data.remove(worn));
            var slot=EquipmentSlot.valueOf(name);
            if(!inventory.getItem(slot).isEmpty()){inventory.setItem(i,own);continue;}
            inventory.setItem(i,null);
            inventory.setItem(slot,own);
        }
    }
}
