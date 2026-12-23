package dev.trailfang;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.enchantments.EnchantmentOffer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.inventory.ItemStack;

/** Match actual wolf armor. A plain leather horse coat shares the base
 * material of the mineral recipes, so material alone cannot authorize it. */
final class WolfForge implements Listener {
    private final TrailFang app;
    WolfForge(TrailFang app){this.app=app;}
    static final NamespacedKey BITE=new NamespacedKey("trailfang","bite"),
            SPRINT=new NamespacedKey("trailfang","sprint"),
            RESIST=new NamespacedKey("trailfang","resistance");
    private static final List<NamespacedKey> EXCLUSIVE=List.of(BITE,SPRINT,RESIST);

    static boolean valid(Armor armor,ItemStack item) {
        return item!=null && (item.getType()==Material.WOLF_ARMOR ||
                item.getType()==Material.LEATHER_HORSE_ARMOR && armor!=null && armor.isMineral(item) && !armor.disabled(item));
    }
    private static boolean tableOpen() {return WolfGear.armorEnchantingEnabled && WolfGear.customEnchantmentsEnabled;}
    static boolean special(Enchantment e) {return e!=null && EXCLUSIVE.contains(e.getKey());}
    static Enchantment lookupOrNull(NamespacedKey key) {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key);
    }
    static Enchantment lookup(NamespacedKey key) {
        return Objects.requireNonNull(lookupOrNull(key));
    }

    // Stable while the vanilla seed stays the same. Minecraft still owns the
    // button, shelf count, player level, lapis cost, seed and item transaction.
    static EnchantmentOffer[] choices(int seed,int shelves) {
        int books=Math.clamp(shelves,0,15);
        Random roll=new Random(seed);
        var options=new ArrayList<>(EXCLUSIVE);
        Collections.shuffle(options,roll);
        var offers=new EnchantmentOffer[3];
        for(int i=0;i<3;i++) {
            Enchantment ench=lookupOrNull(options.get(i));
            if(ench==null)return null;
            int base=1+roll.nextInt(8)+(books>>1)+roll.nextInt(books+1);
            int cost=i==0?Math.max(1,base/3):i==1?base*2/3+1:Math.max(base,books*2);
            int level=cost>=21?3:cost>=13?2:1;
            offers[i]=new EnchantmentOffer(ench,level,cost);
        }
        return offers;
    }

    @EventHandler(priority=EventPriority.LOWEST)
    public void prepare(PrepareItemEnchantEvent e) {
        ItemStack item=e.getItem();
        if(!valid(app.armor,item))return;
        if(!tableOpen() || item.getAmount()!=1 || !item.getEnchantments().isEmpty()) {e.setCancelled(true);return;}
        var offers=choices(e.getView().getEnchantmentSeed(),e.getEnchantmentBonus());
        if(offers==null) {e.setCancelled(true);return;}
        System.arraycopy(offers,0,e.getOffers(),0,3);
        // Paper pre-cancels non-enchantable vanilla items before this event.
        e.setCancelled(false);
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void enchant(EnchantItemEvent e) {
        var added=e.getEnchantsToAdd();
        if(!valid(app.armor,e.getItem())) {
            if(added.keySet().removeIf(WolfForge::special) && added.isEmpty())e.setCancelled(true);
            return;
        }
        Enchantment hint=e.getEnchantmentHint();
        int level=e.getLevelHint();
        if(!tableOpen() || e.getItem().getAmount()!=1 || !e.getItem().getEnchantments().isEmpty() ||
                !special(hint) || level<1 || level>3) {e.setCancelled(true);return;}
        added.clear();
        added.put(hint,level);
    }

    // Share the original cost, rename, repair, level and compatibility logic.
    // Vanilla scute repair and simple renames are left to the normal menu.
    static final Armor.Tier VANILLA=new Armor.Tier(Material.ARMADILLO_SCUTE,"바닐라",11,11,0,0,0,0,64);
    static Armor.Tier tier(String id) {return "vanilla".equals(id)?VANILLA:Armor.tier(id);}
    static boolean anvil(Armor armor,ItemStack item,ItemStack right) {
        return armor.isMineral(item) || item!=null && item.getType()==Material.WOLF_ARMOR &&
                right!=null && (right.getType()==Material.WOLF_ARMOR || right.getType()==Material.ENCHANTED_BOOK);
    }
    static boolean books(boolean original,String id) {
        return original || VoiceBootstrap.SLOTS.contains(id) || "vanishing_curse".equals(id);
    }
    static boolean fromArmor(Enchantment incoming,ItemStack right,ItemStack result) {
        if(!WolfGear.customEnchantmentsEnabled || !special(incoming) || right.getType()==Material.ENCHANTED_BOOK)return false;
        for(Enchantment e:result.getEnchantments().keySet())
            if(special(e) && !e.getKey().equals(incoming.getKey()))return false;
        return true;
    }
    static ItemStack normalize(ItemStack output) {
        // Preserve old sharpness -> bite migration, but never leave it
        // combined with a different trait. Only mutate the output copy.
        boolean chosen=false;
        var present=output.getEnchantments().keySet();
        for(NamespacedKey key:EXCLUSIVE) {
            for(Enchantment e:present)if(key.equals(e.getKey())) {
                if(chosen)output.removeEnchantment(e);
                chosen=true;
                break;
            }
        }
        return output;
    }
    static double vanillaBonus(ItemStack gear) {
        return gear!=null && gear.getType()==Material.WOLF_ARMOR ?
                Armor.bonus(0,Armor.bites(gear)):0;
    }
}
