package dev.trailfang;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.enchantments.EnchantmentOffer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.EnchantmentView;

/** Match actual wolf armor. A plain leather horse coat shares the base
 * material of the mineral recipes, so material alone cannot authorize it. */
final class WolfForge implements Listener {
    private final TrailFang app;
    private final Set<UUID> refreshing=new HashSet<>();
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
    /** Out of 100 at full cost and USUAL affinity: how often 2, 3, 4, 5 and 6 enchantments come together. */
    private static final int[] COUNTS={25,40,22,9,4};
    private static final int FULL_COST=30;
    /** How often one enchantment comes at its highest level at full cost and USUAL affinity. High levels are the anvil's work. */
    private static final double TOP_LEVEL=0.05;
    /** COUNTS and TOP_LEVEL are the odds for this affinity, that of diamond. In vanilla the affinity adds a few
     * levels to the cost, which would hardly show here: every enchantment of the table is open to any material at
     * full cost. So it moves the odds themselves. */
    static final int USUAL=10;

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
    static Map<Enchantment,Integer> roll(int seed,int button,int cost,boolean wolfOnly,Armor.Tier tier) {
        var chosen=new LinkedHashMap<Enchantment,Integer>();
        Random shared=new Random(~(long)seed);
        boolean leads=wolfOnly && shared.nextInt(3)==button;
        Enchantment trait=leads?lookupOrNull(EXCLUSIVE.get(shared.nextInt(EXCLUSIVE.size()))):null;
        Random roll=new Random(seed*31L+button);
        int part=tier.affinity()/4+1;
        double affinity=tier.affinity()/(double)USUAL;
        float spread=(roll.nextFloat()+roll.nextFloat()-1)*0.15f;
        int raised=cost+1+roll.nextInt(part)+roll.nextInt(part);
        int power=Math.max(1,Math.round(raised+raised*spread));
        double strength=Math.min(1,cost/(double)FULL_COST);
        var pool=new LinkedHashSet<Enchantment>();
        for(NamespacedKey key:TABLE)offer(pool,lookupOrNull(key),power);
        pool.removeIf(e->idle(tier,e));
        if(trait!=null)chosen.put(trait,level(trait,strength,affinity,roll));
        else draw(pool,chosen,strength,affinity,roll);
        if(wolfOnly)for(NamespacedKey key:EXCLUSIVE)offer(pool,lookupOrNull(key),power);
        for(int left=count(strength,affinity,roll)-1;left>0;left--) {
            pool.removeIf(e->chosen.keySet().stream().anyMatch(old->old.equals(e) || old.conflictsWith(e) || e.conflictsWith(old)));
            draw(pool,chosen,strength,affinity,roll);
        }
        return chosen;
    }
    /** Whether the armor itself already does all that this enchantment could add. */
    static boolean idle(Armor.Tier tier,Enchantment e) {
        String key=e.getKey().toString();
        return tier.aquatic() && (key.equals("minecraft:respiration") || key.equals("minecraft:depth_strider"));
    }
    /** Each further enchantment is more likely by the root of the affinity: 3 stays the usual number for every
     * material, and 2 or 5 become the frequent exception. A cheap button gives the same spread shrunk toward one. */
    static int count(double strength,double affinity,Random roll) {
        double step=Math.sqrt(affinity),total=0,weight=1;
        for(int share:COUNTS){total+=share*weight;weight*=step;}
        int full=2;
        double left=roll.nextDouble()*total;
        weight=1;
        for(int share:COUNTS) {
            if((left-=share*weight)<0 || full==COUNTS.length+1)break;
            weight*=step;
            full++;
        }
        return 1+(int)((full-1)*strength+roll.nextDouble());
    }
    /** Every step up has the same chance, so that the last level comes TOP_LEVEL of the time at full cost,
     * times the affinity. */
    static int level(int max,double strength,double affinity,Random roll) {
        if(max<2)return 1;
        double step=Math.pow(TOP_LEVEL*affinity,1.0/(max-1))*strength;
        int level=1;
        while(level<max && roll.nextDouble()<step)level++;
        return level;
    }
    private static int level(Enchantment e,double strength,double affinity,Random roll) {return level(e.getMaxLevel(),strength,affinity,roll);}
    /** Better enchantments still need the vanilla cost of their first level. */
    private static void offer(Set<Enchantment> pool,Enchantment e,int power) {
        if(e!=null && power>=e.getMinModifiedCost(1))pool.add(e);
    }
    private static void draw(Set<Enchantment> pool,Map<Enchantment,Integer> chosen,double strength,double affinity,Random roll) {
        int total=pool.stream().mapToInt(Enchantment::getWeight).sum();
        if(total<=0)return;
        int left=roll.nextInt(total);
        for(Enchantment e:pool)if((left-=e.getWeight())<0) {
            chosen.put(e,level(e,strength,affinity,roll));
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
        Armor.Tier tier=tier(app.armor.body(item));
        if(tier==null) {e.setCancelled(true);return;}
        for(int i=0;i<3;i++) {
            var first=roll(seed,i,costs[i],WolfGear.customEnchantmentsEnabled,tier).entrySet().stream().findFirst();
            e.getOffers()[i]=first.isEmpty()?null:new EnchantmentOffer(first.get().getKey(),first.get().getValue(),costs[i]);
        }
        // Paper pre-cancels non-enchantable vanilla items before this event.
        e.setCancelled(false);
        show(e.getEnchanter(),e.getInventory());
    }

    /** The client thinks wolf armor cannot be enchanted and blanks the buttons whenever either slot changes.
     * The server sends only values that changed, so lapis put in after the armor left them blank. */
    private void show(Player player,Inventory table) {
        if(refreshing.add(player.getUniqueId()))AiTimer.later(app,()->{
            refreshing.remove(player.getUniqueId());
            if(player.isOnline() && table.equals(player.getOpenInventory().getTopInventory()))player.updateInventory();
        });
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
        Armor.Tier tier=tier(app.armor.body(e.getItem()));
        if(tier==null) {e.setCancelled(true);return;}
        var rolled=roll(table.getEnchantmentSeed(),e.whichButton(),e.getExpLevelCost(),WolfGear.customEnchantmentsEnabled,tier);
        Enchantment hint=e.getEnchantmentHint();
        // A reload while the menu is open can change the roll. Never give what the button did not show.
        if(rolled.isEmpty() || !rolled.keySet().iterator().next().equals(hint) || rolled.get(hint)!=e.getLevelHint()) {e.setCancelled(true);return;}
        added.clear();
        added.putAll(rolled);
    }

    // Share the original cost, rename, repair, level and compatibility logic.
    // Vanilla scute repair and simple renames are left to the normal menu.
    static final Armor.Tier VANILLA=new Armor.Tier(Material.ARMADILLO_SCUTE,"바닐라",11,11,0,0,0,0,64,5);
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
