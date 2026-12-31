package lab;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.lang.reflect.Method;
import java.util.*;
import java.util.random.RandomGenerator;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;

/** Disposable gear for practice wolves. Ask TrailFang to create and
 * recognize its own mineral armor. Do not forge an imitation from lore. */
final class GuardLabDiamond {
    static final List<String> TRAITS=List.of("bite","sprint","resistance");
    static final List<String> BOOKS=List.of("protection","unbreaking","mending","knockback",
            "feather_falling","respiration","aqua_affinity","depth_strider","soul_speed");
    static final String HELP="/guard diamond [1-4] [random|bite|sprint|resistance]";
    record Order(int count,String trait) {
        String select(RandomGenerator random){
            return trait.equals("random")?TRAITS.get(random.nextInt(TRAITS.size())):trait;
        }
    }
    static boolean command(String name){
        return name.equalsIgnoreCase("diamond") || name.equalsIgnoreCase("dia");
    }
    static Order parse(String... args){
        if(args.length<1 || args.length>3 || !command(args[0]))return null;
        int count=1,k=1;
        if(k<args.length && args[k].matches("[1-4]"))count=Integer.parseInt(args[k++]);
        String trait=k==args.length?"random":args[k++].toLowerCase(Locale.ROOT);
        if(k!=args.length || !trait.equals("random") && !TRAITS.contains(trait))return null;
        return new Order(count,trait);
    }
    static String label(String name){
        return switch(name){
            case "bite" -> "물어뜯기";
            case "sprint" -> "질주";
            case "resistance" -> "저항";
            default -> throw new IllegalArgumentException(name);
        };
    }
    private final Object armor;
    private final Method create,identify;
    private final Map<String,ItemStack> templates=new HashMap<>();
    private final Map<String,Map<Enchantment,Integer>> expect=new HashMap<>();
    private static Enchantment enchant(String namespace,String name){
        return Objects.requireNonNull(RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
                .get(new NamespacedKey(namespace,name)),name);
    }
    private static void add(Map<Enchantment,Integer> kit,Enchantment next){
        for(var current:kit.keySet())
            if(next.conflictsWith(current) || current.conflictsWith(next))throw new IllegalStateException("Incompatible "+next+" and "+current);
        kit.put(next,next.getMaxLevel());
    }
    GuardLabDiamond(Object armor)throws ReflectiveOperationException{
        this.armor=Objects.requireNonNull(armor);
        create=armor.getClass().getDeclaredMethod("createByKey",String.class);
        create.setAccessible(true);
        identify=armor.getClass().getDeclaredMethod("body",ItemStack.class);
        identify.setAccessible(true);
        for(String trait:TRAITS){
            var item=(ItemStack)create.invoke(armor,"diamond");
            Map<Enchantment,Integer> kit=new LinkedHashMap<>();
            for(String book:BOOKS)add(kit,enchant("minecraft",book));
            add(kit,enchant("trailfang",trait));
            // The base material is shared with horse armor. Max levels and
            // conflicts were checked before using the plugin's BODY books.
            item.addUnsafeEnchantments(kit);
            expect.put(trait,Map.copyOf(kit));
            templates.put(trait,item);
            verify(trait,item.clone());
        }
    }
    void verify(String trait,ItemStack stack)throws ReflectiveOperationException{
        if(!"diamond".equals(identify.invoke(armor,stack)) || stack.getAmount()!=1 ||
                !expect.get(trait).equals(stack.getEnchantments()) ||
                stack.getEnchantmentLevel(Enchantment.THORNS)!=0 ||
                stack.getEnchantmentLevel(Enchantment.RESPIRATION)!=3 ||
                stack.getEnchantmentLevel(Enchantment.DEPTH_STRIDER)!=3 ||
                stack.getEnchantmentLevel(enchant("trailfang",trait))!=3)
            throw new IllegalStateException("Invalid diamond wolf armor "+trait);
    }
    /** Plain armor of any of TrailFang's materials. */
    ItemStack plain(String material)throws ReflectiveOperationException{return Objects.requireNonNull((ItemStack)create.invoke(armor,material),material);}
    ItemStack fresh(String trait){return templates.get(trait).clone();}
}
