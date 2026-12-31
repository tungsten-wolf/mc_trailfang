package probe;
import java.nio.file.*; import java.util.*;
import org.bukkit.*; import org.bukkit.attribute.*; import org.bukkit.block.*; import org.bukkit.enchantments.*; import org.bukkit.entity.*;
import org.bukkit.inventory.*; import org.bukkit.inventory.meta.*; import org.bukkit.inventory.view.*; import org.bukkit.damage.*; import org.bukkit.plugin.java.JavaPlugin;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;

/** STAGE=1 stores enchanted armor in a chest and on wolves. STAGE=2 reads them after a restart. STAGE=3 flips the settings live. */
public final class SwitchProbe extends JavaPlugin {
    int ok, bad; World world; Fake owner; Object armor; Plugin2 tf;
    record Plugin2(JavaPlugin p) {}
    interface Act { void run() throws Exception; }
    final ArrayDeque<Map.Entry<Integer, Act>> steps = new ArrayDeque<>();
    void check(boolean b, String s) { if (b) ok++; else bad++; getLogger().info("PROBE " + (b ? "ok   " : "FAIL ") + s); }
    Object call(String n, Class<?> t, Object a) throws Exception { var m = armor.getClass().getDeclaredMethod(n, t); m.setAccessible(true); return m.invoke(armor, a); }
    ItemStack make(String k, Object... e) throws Exception { ItemStack i = (ItemStack) call("createByKey", String.class, k); for (int n = 0; n < e.length; n += 2) i.addUnsafeEnchantment((Enchantment) e[n], (int) e[n + 1]); return i; }
    /** The lines a player reads, with and without advanced tooltips (F3+H). */
    boolean showsColor(ItemStack i) { boolean[] shown = {false}; for (boolean advanced : new boolean[]{false, true}) for (var line : i.computeTooltipLines(io.papermc.paper.inventory.tooltip.TooltipContext.create(advanced, false), owner.bukkit)) if (net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(line).matches(".*item\\.(dyed|color).*")) shown[0] = true; return shown[0]; }
    ItemStack old(String k) throws Exception { ItemStack i = make(k); i.unsetData(DataComponentTypes.TOOLTIP_DISPLAY); return i; }
    static Enchantment trait(String k) { return io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT).get(new NamespacedKey("trailfang", k)); }
    static double at(LivingEntity e, Attribute a) { return Math.round(e.getAttribute(a).getValue() * 1000) / 1000.0; }
    static ItemStack worn(Wolf w) { return w.getEquipment().getItem(EquipmentSlot.BODY); }
    Wolf wolf(double x, double z, ItemStack i, String name) {
        return world.spawn(new Location(world, x, 100, z), Wolf.class, v -> { v.setAdult(); v.setTamed(true); v.setOwner(owner.bukkit); v.setSitting(true); v.setPersistent(true); v.customName(Component.text(name)); if (i != null) v.getEquipment().setItem(EquipmentSlot.BODY, i); });
    }
    double hit(Wolf w, double dmg, DamageType type) { w.setHealth(at(w, Attribute.MAX_HEALTH)); w.setNoDamageTicks(0); w.setLastDamage(0); double b = w.getHealth(); w.damage(dmg, DamageSource.builder(type).build()); return Math.round((b - w.getHealth()) * 100) / 100.0; }
    void step(int wait, Act a) { steps.add(Map.entry(wait, a)); }
    void next() { if (!jobs.isEmpty()) { runJob(jobs.poll()); return; } var s = steps.poll(); if (s == null) { getLogger().info("PROBE done: " + ok + " ok, " + bad + " failed"); Bukkit.shutdown(); return; }
        Bukkit.getScheduler().runTaskLater(this, () -> { try { s.getValue().run(); } catch (Throwable t) { t.printStackTrace(); check(false, "exception " + t); } next(); }, s.getKey()); }
    void set(boolean mineral, boolean ench, boolean custom) throws Exception {
        var c = tf.p.getConfig(); c.set("equipment.mineral-armor-enabled", mineral); c.set("equipment.armor-enchanting-enabled", ench); c.set("equipment.custom-enchantments-enabled", custom); tf.p.saveConfig();
        var m = tf.p.getClass().getDeclaredMethod("reloadPluginConfig"); m.setAccessible(true); m.invoke(tf.p);
        getLogger().info("PROBE -- mineral=" + mineral + " enchanting=" + ench + " custom=" + custom);
    }
    boolean recipe() { return Bukkit.getRecipe(new NamespacedKey("trailfang", "armor_iron_ingot")) != null; }
    double boost(Wolf w) throws Exception { var pet = tf.p.getClass().getDeclaredMethod("pet", Wolf.class); pet.setAccessible(true); Object c = pet.invoke(tf.p, w); var m = armor.getClass().getDeclaredMethod("boost", c.getClass()); m.setAccessible(true); return (double) m.invoke(null, c); }
    interface Test { boolean ok(ItemStack r); }
    record Job(String name, ItemStack l, ItemStack r, Test test) {}
    final ArrayDeque<Job> jobs = new ArrayDeque<>();
    /** The result is ready some ticks after the items go in. */
    void anvil(String name, ItemStack l, ItemStack r, Test test) { jobs.add(new Job(name, l, r, test)); }
    void runJob(Job j) { var v = MenuType.ANVIL.create(owner.bukkit, Component.text("a")); owner.bukkit.openInventory(v); owner.bukkit.setLevel(30); var inv = v.getTopInventory(); inv.setItem(0, j.l.clone()); inv.setItem(1, j.r.clone());
        Bukkit.getScheduler().runTaskLater(this, () -> { ItemStack o = v.getTopInventory().getItem(2); o = o == null || o.isEmpty() ? null : o.clone(); check(j.test.ok(o), j.name + " -> " + (o == null ? "nothing" : o.getType() + " damage " + o.getData(DataComponentTypes.DAMAGE) + " " + o.getEnchantments().entrySet().stream().map(e -> e.getKey().getKey().getKey() + e.getValue()).toList())); inv.clear(); owner.bukkit.closeInventory(); next(); }, 3); }
    static Object handle(Object v) { try { return v.getClass().getMethod("getHandle").invoke(v); } catch (Exception e) { throw new RuntimeException(e); } }
    int offers(ItemStack i) { var v = MenuType.ENCHANTMENT.create(owner.bukkit, Component.text("e")); owner.bukkit.openInventory(v); owner.bukkit.setLevel(30); v.getTopInventory().setItem(0, i.clone()); var h = (net.minecraft.world.inventory.EnchantmentMenu) handle(v); h.slotsChanged(h.getSlot(0).container); int n = 0; for (int c : h.costs) if (c > 0) n++; v.getTopInventory().clear(); owner.bukkit.closeInventory(); return n; }
    /** Puts the item in a real table with SHELVES bookshelves and presses every button over many seeds. */
    void table(String name, ItemStack item, int shelves, int seeds, boolean wolfOnly) {
        for (int x = 18; x <= 22; x++) for (int z = -2; z <= 2; z++) for (int y = 100; y <= 101; y++) world.getBlockAt(x, y, z).setType(Material.AIR, false);
        Block t = world.getBlockAt(20, 100, 0); t.setType(Material.ENCHANTING_TABLE, false); int left = shelves;
        for (int y = 100; y <= 101; y++) for (int x = 18; x <= 22; x++) for (int z = -2; z <= 2; z++) if ((Math.abs(x - 20) == 2 || Math.abs(z) == 2) && left-- > 0) world.getBlockAt(x, y, z).setType(Material.BOOKSHELF, false);
        var found = new TreeMap<String, Integer>(); int wrong = 0, none = 0, clash = 0, led = 0, paid = 0; int[][] many = new int[3][9];
        for (int seed = 1; seed <= seeds; seed++) { int traits = 0; for (int b = 0; b < 3; b++) {
            var p = owner.bukkit; p.getInventory().clear(); p.setLevel(60); p.setEnchantmentSeed(seed * 7919);
            var v = (EnchantmentView) p.openEnchanting(t.getLocation(), true); v.getTopInventory().setItem(1, ItemStack.of(Material.LAPIS_LAZULI, 3)); v.getTopInventory().setItem(0, item.clone());
            var h = (net.minecraft.world.inventory.EnchantmentMenu) handle(v); EnchantmentOffer o = v.getOffers()[b];
            if (o == null) { none++; continue; }
            boolean did = h.clickMenuButton(owner.nms, b); ItemStack r = v.getTopInventory().getItem(0); var got = r.getEnchantments();
            if (!did || got.getOrDefault(o.getEnchantment(), 0) != o.getEnchantmentLevel()) wrong++;
            if (p.getLevel() == 60 - b - 1) paid++;
            many[b][got.size()]++;
            if (o.getEnchantment().getKey().getNamespace().equals("trailfang")) traits++;
            for (var e : got.entrySet()) { found.merge(e.getKey().getKey().getKey() + " " + e.getValue(), 1, Integer::sum); for (var f : got.keySet()) if (f != e.getKey() && f.conflictsWith(e.getKey())) clash++; }
            v.getTopInventory().clear(); p.closeInventory(); }
            if (traits >= 1) led++; }
        getLogger().info("PROBE table " + name + " shelves " + shelves + ": how many at once per button " + Arrays.deepToString(many) + " " + found);
        if (shelves == 15) { int[] m = many[2]; double sum = 0; for (int i = 0; i < 9; i++) sum += i * m[i]; tables.put(name, sum / seeds); check(m[0] + m[1] + m[7] + m[8] == 0 && m[3] > m[2] && m[3] > m[4] && m[5] + m[6] < seeds / (name.equals("gold") ? 2.5 : 4) && (seeds < 400 || m[6] > 0), name + ": full cost gives 2 to 6, mostly 3 " + Arrays.toString(m)); }
        boolean traitSeen = found.keySet().stream().anyMatch(k -> k.matches("(bite|sprint|resistance) .")), vanillaSeen = found.keySet().stream().anyMatch(k -> k.startsWith("protection"));
        check(wrong == 0 && none == 0 && clash == 0 && paid == seeds * 3, name + " " + shelves + " shelves: every button gives what it shows, wrong " + wrong + " empty " + none + " conflicting " + clash + " paid " + paid);
        check(vanillaSeen && traitSeen == wolfOnly && led == (wolfOnly ? seeds : 0), name + " " + shelves + " shelves: vanilla enchantments, wolf enchantment on some button in " + led + "/" + seeds); }
    final Map<String, Double> tables = new TreeMap<>();
    /** The recipe from real items, the anvil, and the tooltip. */
    void turtle() throws Exception {
        ItemStack s = ItemStack.of(Material.TURTLE_SCUTE), n = ItemStack.empty();
        ItemStack out = Bukkit.craftItem(new ItemStack[]{s, n, n, s, s, s, s, n, s}, world, owner.bukkit);
        check("turtle".equals(call("body", ItemStack.class, out)) && out.isSimilar(make("turtle")), "turtle: six scutes make the armor");
        ItemStack a = ItemStack.of(Material.ARMADILLO_SCUTE); check(Bukkit.craftItem(new ItemStack[]{a, n, n, a, a, a, a, n, a}, world, owner.bukkit).getType() == Material.WOLF_ARMOR, "turtle: armadillo scutes still make the vanilla armor");
        getLogger().info("PROBE turtle tooltip " + out.computeTooltipLines(io.papermc.paper.inventory.tooltip.TooltipContext.create(false, false), owner.bukkit).stream().map(l -> net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(l)).toList());
        anvil("turtle: scute repairs a quarter", hurt(make("turtle"), 100), s, r -> r != null && r.getData(DataComponentTypes.DAMAGE) == 20);
        anvil("turtle: respiration book", make("turtle"), book(Enchantment.RESPIRATION, 3), r -> r != null && r.getEnchantmentLevel(Enchantment.RESPIRATION) == 3);
        anvil("turtle: depth strider book", make("turtle"), book(Enchantment.DEPTH_STRIDER, 3), r -> r != null && r.getEnchantmentLevel(Enchantment.DEPTH_STRIDER) == 3);
        anvil("turtle: protection book", make("turtle"), book(Enchantment.PROTECTION, 3), r -> r != null && r.getEnchantmentLevel(Enchantment.PROTECTION) == 3);
        for (String k : List.of("iron", "turtle", "vanilla")) mending(k);
        anvil("turtle: not with iron", make("turtle"), make("iron"), r -> r == null);
        ItemStack first = make("turtle"); first.editMeta(m -> { m.removeAttributeModifier(Attribute.ARMOR); m.addAttributeModifier(Attribute.ARMOR, new org.bukkit.attribute.AttributeModifier(new NamespacedKey("trailfang", "mineral_defense"), 13, org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.BODY)); }); first.setData(DataComponentTypes.MAX_DAMAGE, 160);
        Wolf w = wolf(12, 4, hurt(first, 100), "turtle"); shell = w;
    }
    Wolf shell;
    static int breath(Wolf w) { var p = w.getPotionEffect(org.bukkit.potion.PotionEffectType.WATER_BREATHING); return p == null ? 0 : p.getDuration(); }
    /** One blow, and what the armor lost to it. */
    void share() { shell.setNoDamageTicks(0); int before = worn(shell).getData(DataComponentTypes.DAMAGE); double a = hit(shell, 9, DamageType.MOB_ATTACK); int b = worn(shell).getData(DataComponentTypes.DAMAGE) - before; double c = hit(shell, 8, DamageType.MAGIC); int d = worn(shell).getData(DataComponentTypes.DAMAGE) - before - b;
        check(Math.abs(a - 2.73) < .02 && b == 5 && c == 8 && d == 0, "turtle: a blow of 9 hurts " + a + " and wears " + b + ", magic of 8 hurts " + c + " and wears " + d); }
    /** Fills the table by hand in either order. A blank stands for what the client does to unenchantable items on every click. */
    void order(String name, ItemStack item, boolean armorFirst) {
        ItemStack lapis = ItemStack.of(Material.LAPIS_LAZULI, 9); int[] at = new int[1];
        step(5, () -> { var p = owner.bukkit; p.closeInventory(); p.getInventory().clear(); p.setLevel(60); p.getInventory().setItem(0, item.clone()); p.getInventory().setItem(1, lapis); p.openEnchanting(world.getBlockAt(20, 100, 0).getLocation(), true); });
        for (int slot : armorFirst ? new int[]{0, 1} : new int[]{1, 0}) step(5, () -> { var h = owner.nms.containerMenu; for (var s : h.slots) if (s.container == owner.nms.getInventory() && s.getContainerSlot() == slot) at[0] = s.index;
            h.clicked(at[0], 0, net.minecraft.world.inventory.ContainerInput.PICKUP, owner.nms); h.clicked(slot, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, owner.nms); Arrays.fill(owner.buttons, 0); });
        step(5, () -> { var top = owner.bukkit.getOpenInventory().getTopInventory(); check(top.getItem(0) != null && top.getItem(1) != null && Arrays.stream(owner.buttons).allMatch(c -> c > 0), name + (armorFirst ? ": armor then lapis" : ": lapis then armor") + " shows the buttons " + Arrays.toString(owner.buttons)); owner.bukkit.closeInventory(); });
    }
    static ItemStack book(Enchantment e, int l) { ItemStack b = ItemStack.of(Material.ENCHANTED_BOOK); b.editMeta(EnchantmentStorageMeta.class, m -> m.addStoredEnchant(e, l, true)); return b; }
    /** Mending can no longer be put on, not by a book and not from another armor. Old armor keeps it through an anvil. */
    void mending(String kind) throws Exception {
        Enchantment m = Enchantment.MENDING, P = Enchantment.PROTECTION; java.util.function.Supplier<ItemStack> plain = () -> { try { return kind.equals("vanilla") ? ItemStack.of(Material.WOLF_ARMOR) : make(kind); } catch (Exception e) { throw new RuntimeException(e); } };
        ItemStack old = plain.get(); old.addUnsafeEnchantment(m, 1);
        ItemStack both = book(m, 1); both.editMeta(EnchantmentStorageMeta.class, b -> b.addStoredEnchant(P, 2, true));
        anvil(kind + ": mending book", plain.get(), book(m, 1), r -> r == null);
        anvil(kind + ": book of mending and protection", plain.get(), both, r -> r != null && r.getEnchantmentLevel(P) == 2 && !r.containsEnchantment(m));
        anvil(kind + ": aqua affinity book", plain.get(), book(Enchantment.AQUA_AFFINITY, 1), r -> r == null);
        for (Enchantment e : List.of(Enchantment.PROTECTION, Enchantment.BLAST_PROTECTION, Enchantment.FIRE_PROTECTION, Enchantment.PROJECTILE_PROTECTION, Enchantment.FEATHER_FALLING, Enchantment.THORNS, Enchantment.KNOCKBACK, Enchantment.UNBREAKING,
                Enchantment.RESPIRATION, Enchantment.DEPTH_STRIDER, Enchantment.SOUL_SPEED, Enchantment.FROST_WALKER)) anvil(kind + ": " + e.getKey().getKey() + " book", plain.get(), book(e, 1), r -> r != null && r.getEnchantmentLevel(e) == 1);
        anvil(kind + ": mending from another armor", hurt(plain.get(), 40), old.clone(), r -> r != null && !r.containsEnchantment(m));
        anvil(kind + ": old mending stays", old.clone(), book(P, 1), r -> r != null && r.containsEnchantment(m) && r.getEnchantmentLevel(P) == 1);
    }
    static ItemStack hurt(ItemStack i, int d) { i.setData(DataComponentTypes.DAMAGE, d); return i; }
    void click(Wolf w, ItemStack i) { owner.bukkit.getInventory().setItemInMainHand(i); owner.bukkit.setSneaking(false); owner.click(w); }
    boolean holding(Material m) { return owner.bukkit.getInventory().getItemInMainHand().getType() == m; }

    @Override public void onEnable() { Bukkit.getScheduler().runTaskLater(this, () -> { try { go(); } catch (Throwable t) { t.printStackTrace(); check(false, "exception " + t); } next(); }, 40); }

    void go() throws Exception {
        tf = new Plugin2((JavaPlugin) Bukkit.getPluginManager().getPlugin("TrailFang")); var f = tf.p.getClass().getDeclaredField("armor"); f.setAccessible(true); armor = f.get(tf.p);
        int stage = Integer.parseInt(System.getenv("STAGE"));
        getLogger().info("PROBE TrailFang " + tf.p.getPluginMeta().getVersion() + " stage " + stage + " bite registered " + (trait("bite") != null));
        world = Bukkit.getWorlds().getFirst(); world.setDifficulty(Difficulty.NORMAL); world.setTime(1000);
        for (int x = -2; x <= 4; x++) for (int z = -2; z <= 2; z++) world.addPluginChunkTicket(x, z, this);
        Block chest = world.getBlockAt(0, 100, 8);
        if (stage == 2) { step(40, () -> {
            var inv = ((Chest) chest.getState()).getInventory();
            for (int i = 0; i < 3; i++) check(inv.getItem(i) != null && inv.getItem(i).getEnchantments().size() == 1, "chest slot " + i + ": " + inv.getItem(i));
            var wolves = world.getEntitiesByClass(Wolf.class); check(wolves.size() == 3, "wolves left " + wolves.size());
            for (Wolf w : wolves) check(!worn(w).isEmpty() && !worn(w).getEnchantments().isEmpty(), "wolf " + ((net.kyori.adventure.text.TextComponent) w.customName()).content() + " wears " + worn(w).getType() + " " + worn(w).getEnchantments().keySet().stream().map(e -> e.getKey().toString()).toList());
        }); return; }
        for (Wolf w : world.getEntitiesByClass(Wolf.class)) w.remove();
        for (int x = -6; x <= 40; x++) for (int z = -10; z <= 10; z++) { world.getBlockAt(x, 99, z).setType(Material.STONE, false); for (int y = 100; y < 104; y++) world.getBlockAt(x, y, z).setType(Material.AIR, false); }
        owner = new Fake("ProbeOwner", world, 0.5, 100, 0.5); Bukkit.getScheduler().runTaskTimer(this, () -> { owner.tick(); owner.bukkit.setHealth(20); }, 1, 1);
        Enchantment P = Enchantment.PROTECTION;
        if (stage == 1) {
            chest.setType(Material.CHEST); var inv = ((Chest) chest.getState()).getInventory();
            inv.setItem(0, make("iron", trait("bite"), 3)); inv.setItem(1, make("diamond", trait("resistance"), 2)); inv.setItem(2, make("vanilla", trait("sprint"), 1));
            wolf(4, 4, make("iron", trait("bite"), 3), "bite"); wolf(6, 4, make("diamond", trait("resistance"), 2, P, 4), "resist"); wolf(8, 4, make("vanilla", trait("sprint"), 1), "sprint");
            step(40, () -> check(true, "stored")); step(5, () -> { world.save(); }); return;
        }
        Wolf bite = wolf(4, 4, make("iron", trait("bite"), 3, P, 4), "bite"), res = wolf(6, 4, make("diamond", trait("resistance"), 2), "resist"), van = wolf(8, 4, make("vanilla", trait("sprint"), 2), "sprint"), bare = wolf(2, 2, null, "bare");
        Wolf former = wolf(10, 4, old("gold"), "former"); chest.setType(Material.CHEST);
        step(30, () -> {
            for (String k : List.of("leather", "copper", "gold", "chainmail", "turtle", "iron", "diamond", "netherite")) check(!showsColor(make(k)) && make(k).hasData(DataComponentTypes.DYED_COLOR), k + ": no color in the tooltip, still colored");
            check(showsColor(old("iron")), "armor from an older version shows its color"); check(!showsColor(worn(former)), "until a wolf wears it"); former.remove();
            var inv = ((Chest) chest.getState()).getInventory(); inv.setItem(4, old("iron")); owner.bukkit.getInventory().setItem(20, old("diamond")); owner.bukkit.openInventory(inv);
            check(!showsColor(inv.getItem(4)) && !showsColor(owner.bukkit.getInventory().getItem(20)), "or somebody opens the chest, there and in the pack"); owner.bukkit.closeInventory(); owner.bukkit.getInventory().clear(); });
        double[] on = new double[8];
        step(50, () -> { on[0] = at(bite, Attribute.ARMOR); on[1] = at(res, Attribute.ARMOR_TOUGHNESS); on[2] = boost(bite); on[3] = at(van, Attribute.MOVEMENT_SPEED); on[4] = at(bare, Attribute.MOVEMENT_SPEED);
            on[5] = hit(bite, 10, DamageType.MOB_ATTACK); on[6] = hit(bite, 10, DamageType.MAGIC);
            check(on[0] == 15 && on[1] == 8 && on[2] == 3 && on[3] > on[4], "all on: armor, toughness, boost, van speed, bare speed, hit, magic " + Arrays.toString(on));
            check(recipe() && offers(make("iron")) == 3 && offers(ItemStack.of(Material.WOLF_ARMOR)) == 0 && offers(make("turtle")) == 0, "all on: recipe and table offers, none for the two scute armors"); table("iron", make("iron"), 15, 1000, true); table("iron", make("iron"), 0, 400, true); table("copper", make("copper"), 15, 1000, true); table("gold", make("gold"), 15, 1000, true);
            check(tables.get("copper") < tables.get("iron") && tables.get("iron") < tables.get("gold"), "affinity: enchantments at full cost " + tables); turtle();
            check(offers(ItemStack.of(Material.LEATHER_HORSE_ARMOR)) == 0, "all on: plain horse armor still cannot be enchanted"); anvil("all on: book", make("iron"), book(P, 2), r -> r != null && r.getEnchantmentLevel(P) == 2);
            anvil("all on: armor passes bite on", make("iron"), make("iron", trait("bite"), 1), r -> r != null && r.getEnchantmentLevel(trait("bite")) == 1); anvil("all on: book on vanilla armor", ItemStack.of(Material.WOLF_ARMOR), book(P, 1), r -> r != null); });
        for (boolean first : new boolean[]{true, false}) { order("iron", make("iron"), first); order("gold", make("gold"), first); }
        step(30, () -> { check(breath(shell) > 150 && breath(shell) <= 200 && at(shell, Attribute.WATER_MOVEMENT_EFFICIENCY) == .2 && at(shell, Attribute.ARMOR) == 9, "turtle: worn, one of the first build is brought up to date, breath " + breath(shell) + ", swimming and armor"); owner.place(12, 100, 2, true); click(shell, ItemStack.of(Material.TURTLE_SCUTE, 2)); });
        step(5, () -> { check(worn(shell).getData(DataComponentTypes.DAMAGE) == 136 && owner.bukkit.getInventory().getItemInMainHand().getAmount() == 1, "turtle: a scute in the hand repairs a fifth, damage " + worn(shell).getData(DataComponentTypes.DAMAGE)); });
        step(20, () -> share());
        step(20, () -> set(false, true, true));
        step(260, () -> check(breath(shell) == 0 && at(shell, Attribute.WATER_MOVEMENT_EFFICIENCY) == 0 && at(shell, Attribute.ARMOR) == 0 && offers(make("turtle")) == 0, "mineral off: the turtle armor gives nothing"));
        int[] wear = new int[1];
        step(10, () -> { wear[0] = worn(bite).getData(DataComponentTypes.DAMAGE);
            check(at(bite, Attribute.ARMOR) == 0 && at(res, Attribute.ARMOR) == 0 && at(res, Attribute.ARMOR_TOUGHNESS) == 0 && boost(bite) == 0, "mineral off: armor " + at(bite, Attribute.ARMOR) + " tough " + at(res, Attribute.ARMOR_TOUGHNESS) + " boost " + boost(bite));
            double a = hit(bite, 10, DamageType.MOB_ATTACK), b = hit(bare, 10, DamageType.MOB_ATTACK), c = hit(bite, 10, DamageType.MAGIC), d = hit(bare, 10, DamageType.MAGIC), e = hit(bite, 10, DamageType.FALL);
            check(a == b && c == d && e == 10, "mineral off: hit " + a + " bare " + b + ", magic " + c + " bare " + d + ", fall " + e);
            check(worn(bite).getData(DataComponentTypes.DAMAGE) == wear[0] && worn(bite).getEnchantments().size() == 2, "mineral off: armor stays worn, no wear");
            check(!recipe() && offers(make("iron")) == 0, "mineral off: no recipe, table"); anvil("mineral off: repair", hurt(make("iron"), 50), ItemStack.of(Material.IRON_INGOT), r -> r == null); anvil("mineral off: book", make("iron"), book(P, 1), r -> r == null); anvil("mineral off: joining", hurt(make("iron"), 50), hurt(make("iron"), 50), r -> r == null); anvil("mineral off: book on vanilla armor", ItemStack.of(Material.WOLF_ARMOR), book(P, 1), r -> r != null);
            check(at(van, Attribute.MOVEMENT_SPEED) == on[3], "mineral off: vanilla armor unaffected");
            owner.place(2, 100, 0.5, true); click(bare, make("iron")); check(worn(bare).isEmpty() && holding(Material.LEATHER_HORSE_ARMOR), "mineral off: cannot put on, item stays in hand: " + worn(bare).getType() + " " + owner.bukkit.getInventory().getItemInMainHand().getType());
            var describe = armor.getClass().getDeclaredMethod("describeArmor", Wolf.class); describe.setAccessible(true); getLogger().info("PROBE label " + describe.invoke(armor, bite)); });
        step(1, () -> { Zombie z = world.spawn(new Location(world, 5, 100, 5), Zombie.class, v -> { v.setAI(false); v.setShouldBurnInDay(false); }); double[] r = new double[2]; int n = 0;
            for (Wolf w : List.of(bite, van)) { z.setHealth(20); z.setNoDamageTicks(0); z.damage(4, DamageSource.builder(DamageType.THORNS).withDirectEntity(w).withCausingEntity(w).build()); r[n++] = z.getHealth(); } z.remove(); check(r[0] == 20 && r[1] < 20, "mineral off: thorns " + Arrays.toString(r)); });
        step(5, () -> click(bare, ItemStack.of(Material.WOLF_ARMOR)));
        step(5, () -> { check(worn(bare).getType() == Material.WOLF_ARMOR, "mineral off: vanilla armor can be put on"); bare.getEquipment().setItem(EquipmentSlot.BODY, ItemStack.empty()); });
        step(5, () -> set(true, true, true));
        step(10, () -> { check(at(bite, Attribute.ARMOR) == 15 && at(res, Attribute.ARMOR_TOUGHNESS) == 8 && boost(bite) == 3 && hit(bite, 10, DamageType.MOB_ATTACK) == on[5] && recipe(), "mineral back on: everything returns, armor " + at(bite, Attribute.ARMOR) + " toughness " + at(res, Attribute.ARMOR_TOUGHNESS) + " boost " + boost(bite)); click(bare, make("iron")); });
        step(5, () -> { check(!holding(Material.LEATHER_HORSE_ARMOR) && worn(bare).getType() == Material.LEATHER_HORSE_ARMOR, "mineral back on: can put on"); set(true, false, true); });
        step(10, () -> { check(offers(make("iron")) == 0 && offers(ItemStack.of(Material.WOLF_ARMOR)) == 0, "enchanting off: table closed"); anvil("enchanting off: book", make("iron"), book(P, 1), r -> r == null); anvil("enchanting off: book on vanilla armor", ItemStack.of(Material.WOLF_ARMOR), book(P, 1), r -> r == null); anvil("enchanting off: transfer", make("iron"), make("iron", trait("bite"), 1), r -> r == null);
            anvil("enchanting off: repair", hurt(make("iron", trait("bite"), 2), 200), ItemStack.of(Material.IRON_INGOT), r -> r != null && r.getData(DataComponentTypes.DAMAGE) == 140 && r.getEnchantmentLevel(trait("bite")) == 2);
            anvil("enchanting off: joining", hurt(make("iron", trait("bite"), 2), 200), make("iron", trait("bite"), 2), r -> r != null && r.getEnchantmentLevel(trait("bite")) == 2);
            check(boost(bite) == 3 && at(res, Attribute.ARMOR_TOUGHNESS) == 8, "enchanting off: old enchantments still work"); });
        step(5, () -> set(true, true, false));
        step(10, () -> { check(boost(bite) == 1 && at(res, Attribute.ARMOR_TOUGHNESS) == 2 && at(van, Attribute.MOVEMENT_SPEED) == on[4] && at(bite, Attribute.ARMOR) == 15, "custom off: boost " + boost(bite) + " toughness " + at(res, Attribute.ARMOR_TOUGHNESS));
            check(worn(bite).getEnchantments().size() == 2 && offers(make("iron")) == 3, "custom off: still on the item, table open"); table("custom off", make("iron"), 15, 100, false); anvil("custom off: transfer", make("iron"), make("iron", trait("bite"), 1), r -> r == null); anvil("custom off: vanilla book", make("iron"), book(P, 1), r -> r != null); });
        step(5, () -> set(true, true, true));
        step(10, () -> check(boost(bite) == 3 && at(res, Attribute.ARMOR_TOUGHNESS) == 8 && at(van, Attribute.MOVEMENT_SPEED) == on[3], "custom back on: returns"));
    }
}
