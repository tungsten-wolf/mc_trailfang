package dev.trailfang;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.bukkit.inventory.view.EnchantmentView;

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
    static boolean special(Enchantment e) {return e!=null && EXCLUSIVE.contains(e.getKey());}
    static Enchantment lookupOrNull(NamespacedKey key) {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key);
    }
    static Enchantment lookup(NamespacedKey key) {
        return Objects.requireNonNull(lookupOrNull(key));
    }

    /** Vanilla table enchantments which do something on a wolf. Treasure stays with books, as in the vanilla table. */
    private static final List<NamespacedKey> TABLE=List.of("protection","fire_protection","blast_protection",
            "projectile_protection","feather_falling","thorns","knockback","unbreaking","respiration","depth_strider")
            .stream().map(NamespacedKey::minecraft).toList();
    // Neither base material is enchantable in vanilla. Iron armor has 9.
    private static final int ENCHANTABILITY=10;

    // Stable while the vanilla seed stays the same. Minecraft still owns the
    // button, shelf count, player level, lapis cost, seed and item transaction.
    static int[] costs(int seed,int shelves) {
        int books=Math.clamp(shelves,0,15);
        Random roll=new Random(seed);
        int[] costs=new int[3];
        for(int i=0;i<3;i++) {
            int base=1+roll.nextInt(8)+(books>>1)+roll.nextInt(books+1);
            costs[i]=i==0?Math.max(1,base/3):i==1?base*2/3+1:Math.max(base,books*2);
        }
        return costs;
    }

    /** Everything one button gives, the shown enchantment first. It depends only on what the click event also
     * knows, so the button cannot promise one thing and give another. One of the three buttons always leads
     * with a wolf enchantment, because no book carries those. */
    static Map<Enchantment,Integer> roll(int seed,int button,int cost,boolean wolfOnly) {
        var chosen=new LinkedHashMap<Enchantment,Integer>();
        Random shared=new Random(~(long)seed);
        boolean leads=wolfOnly && shared.nextInt(3)==button;
        Enchantment trait=leads?lookupOrNull(EXCLUSIVE.get(shared.nextInt(EXCLUSIVE.size()))):null;
        Random roll=new Random(seed*31L+button);
        int part=ENCHANTABILITY/4+1;
        float spread=(roll.nextFloat()+roll.nextFloat()-1)*0.15f;
        int raised=cost+1+roll.nextInt(part)+roll.nextInt(part);
        int power=Math.max(1,Math.round(raised+raised*spread));
        var pool=new LinkedHashMap<Enchantment,Integer>();
        for(NamespacedKey key:TABLE)offer(pool,lookupOrNull(key),power);
        if(trait!=null)chosen.put(trait,Math.max(1,level(trait,cost)));
        else draw(pool,chosen,roll);
        if(wolfOnly)for(NamespacedKey key:EXCLUSIVE)offer(pool,lookupOrNull(key),power);
        // The vanilla rule for more than one enchantment.
        for(int chance=power;roll.nextInt(50)<=chance;chance/=2) {
            pool.keySet().removeIf(e->chosen.keySet().stream().anyMatch(old->old.equals(e) || old.conflictsWith(e) || e.conflictsWith(old)));
            if(pool.isEmpty())break;
            draw(pool,chosen,roll);
        }
        return chosen;
    }
    private static void offer(Map<Enchantment,Integer> pool,Enchantment e,int power) {
        int level=e==null?0:level(e,power);
        if(level>0)pool.put(e,level);
    }
    /** Highest level this power reaches, or 0. A wolf enchantment has no upper bound, so strong tables keep it. */
    private static int level(Enchantment e,int power) {
        for(int level=e.getMaxLevel();level>0;level--)
            if(power>=e.getMinModifiedCost(level) && (special(e) || power<=e.getMaxModifiedCost(level)))return level;
        return 0;
    }
    private static void draw(Map<Enchantment,Integer> pool,Map<Enchantment,Integer> chosen,Random roll) {
        int total=pool.keySet().stream().mapToInt(Enchantment::getWeight).sum();
        if(total<=0)return;
        int left=roll.nextInt(total);
        for(var entry:pool.entrySet())if((left-=entry.getKey().getWeight())<0) {
            chosen.put(entry.getKey(),entry.getValue());
            return;
        }
    }

    @EventHandler(priority=EventPriority.LOWEST)
    public void prepare(PrepareItemEnchantEvent e) {
        ItemStack item=e.getItem();
        if(!valid(app.armor,item))return;
        if(!WolfGear.armorEnchantingEnabled || item.getAmount()!=1 || !item.getEnchantments().isEmpty()) {e.setCancelled(true);return;}
        int seed=e.getView().getEnchantmentSeed();
        int[] costs=costs(seed,e.getEnchantmentBonus());
        for(int i=0;i<3;i++) {
            var first=roll(seed,i,costs[i],WolfGear.customEnchantmentsEnabled).entrySet().stream().findFirst();
            e.getOffers()[i]=first.isEmpty()?null:new EnchantmentOffer(first.get().getKey(),first.get().getValue(),costs[i]);
        }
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
        if(!WolfGear.armorEnchantingEnabled || e.getItem().getAmount()!=1 || !e.getItem().getEnchantments().isEmpty() ||
                !(e.getView() instanceof EnchantmentView table)) {e.setCancelled(true);return;}
        var rolled=roll(table.getEnchantmentSeed(),e.whichButton(),e.getExpLevelCost(),WolfGear.customEnchantmentsEnabled);
        Enchantment hint=e.getEnchantmentHint();
        // A reload while the menu is open can change the roll. Never give what the button did not show.
        if(rolled.isEmpty() || !rolled.keySet().iterator().next().equals(hint) || rolled.get(hint)!=e.getLevelHint()) {e.setCancelled(true);return;}
        added.clear();
        added.putAll(rolled);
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
