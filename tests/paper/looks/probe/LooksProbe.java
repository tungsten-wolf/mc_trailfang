package probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Clicks wolves with a brush and a note block and listens to what the owner's client is sent. */
public final class LooksProbe extends JavaPlugin {
    private static final int Y = 100;
    private final TreeMap<Integer, Runnable> plan = new TreeMap<>();
    private World world;
    private Fake owner, stranger;
    private Wolf wolf, mate, foreign;
    private boolean chatter;
    private int tick, end;

    private void check(boolean ok, String what) { getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what); }
    private Wolf spawn(Fake of, double x, double z) {
        return this.world.spawn(new Location(this.world, x, Y, z), Wolf.class, w -> { w.setAdult(); w.setTamed(true); w.setOwner(of.bukkit); });
    }
    private String voice(Wolf w) { return RegistryAccess.registryAccess().getRegistry(RegistryKey.WOLF_SOUND_VARIANT).getKey(w.getSoundVariant()).asString(); }
    private String coat(Wolf w) { return RegistryAccess.registryAccess().getRegistry(RegistryKey.WOLF_VARIANT).getKey(w.getVariant()).asString(); }
    private void hold(Material m) { this.owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(m)); }
    private void click(Fake who) {
        this.wolf.teleport(new Location(this.world, 1.8, Y, 0.5));
        who.click(this.wolf, InteractionHand.MAIN_HAND);
        who.click(this.wolf, InteractionHand.OFF_HAND);
    }
    private void bark(Wolf w) {
        try { ((net.minecraft.world.entity.Mob) w.getClass().getMethod("getHandle").invoke(w)).playAmbientSound(); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private void config(String from, String to) {
        try {
            Path file = Bukkit.getPluginManager().getPlugin("TrailFang").getDataFolder().toPath().resolve("config.yml");
            String text = Files.readString(file);
            check(text.contains(from), "config has " + from);
            Files.writeString(file, text.replace(from, to));
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "tf reload");
    }
    private static String sound(String voice) {
        String name = voice.substring(voice.lastIndexOf('/') + 1).replace("minecraft:", "");
        return "entity.wolf" + (name.equals("classic") ? "" : "_" + name) + ".ambient";
    }
    private List<String> barks(Fake who) { return who.heard.stream().filter(s -> s.startsWith("entity.") && (s.endsWith(".ambient") || s.endsWith(".pant") || s.endsWith(".whine"))).toList(); }
    private void then(int after, Runnable step) { this.end += after; this.plan.put(this.end, step); }

    @Override public void onEnable() {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setDifficulty(Difficulty.PEACEFUL);
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) this.world.addPluginChunkTicket(x, z, this);
                for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) for (int y = Y - 1; y < Y + 4; y++)
                    this.world.getBlockAt(x, y, z).setType(y < Y ? Material.STONE : Material.AIR, false);
                this.owner = new Fake("ProbeOwner", this.world, .5, Y, .5);
                this.stranger = new Fake("ProbeOther", this.world, .5, Y, 2.5);
                this.wolf = spawn(this.owner, 1.8, .5); this.mate = spawn(this.owner, 4.5, 2.5); this.foreign = spawn(this.stranger, -3.5, 3.5);
                script();
            } catch (Throwable e) { e.printStackTrace(); check(false, "setup " + e); Bukkit.shutdown(); return; }
            Bukkit.getScheduler().runTaskTimer(this, () -> {
                try {
                    this.owner.tick(); this.stranger.tick();
                    Runnable step = this.plan.get(this.tick++);
                    if (step != null) step.run();
                    if (this.chatter) { bark(this.wolf); if (this.mate.getNoDamageTicks() < 20) bark(this.mate); } // The game allows no bark right after a cry.
                } catch (Throwable e) { e.printStackTrace(); check(false, "exception " + e); }
                if (this.tick > this.end + 5) { getLogger().info("PROBE done"); Bukkit.shutdown(); }
            }, 60, 1);
        }, 40);
    }

    private void script() {
        List<String> coats = new ArrayList<>(), voices = new ArrayList<>(), heard = new ArrayList<>();
        then(20, () -> { this.owner.bukkit.setSneaking(true); this.owner.bukkit.getInventory().setItemInOffHand(ItemStack.of(Material.STICK)); hold(Material.BRUSH); coats.add(coat(this.wolf)); });
        for (int i = 0; i < 9; i++) { then(8, () -> click(this.owner)); then(1, () -> coats.add(coat(this.wolf))); }
        then(8, () -> {
            check(new HashSet<>(coats).size() == 9 && coats.getFirst().equals(coats.getLast()), "nine brushes show nine coats and return: " + coats);
            ItemStack brush = this.owner.bukkit.getInventory().getItemInMainHand();
            check(brush.getType() == Material.BRUSH && brush.getAmount() == 1 && !brush.getItemMeta().toString().contains("Damage"), "the brush is not worn");
            check(!this.wolf.isSitting(), "brushing does not seat the wolf");
            hold(Material.NOTE_BLOCK); voices.add(voice(this.wolf));
        });
        for (int i = 0; i < 7; i++) {
            then(8, () -> { this.owner.heard.clear(); click(this.owner); });
            then(2, () -> {
                voices.add(voice(this.wolf));
                List<String> now = barks(this.owner); heard.addAll(now);
                check(now.equals(List.of(sound(voice(this.wolf)))), voice(this.wolf) + " is heard once: " + now);
                int stop = this.owner.heard.lastIndexOf("stop minecraft:" + sound(voices.get(voices.size() - 2)));
                check(stop >= 0 && stop < this.owner.heard.indexOf(now.getFirst()), "the previous voice is stopped first");
            });
        }
        then(8, () -> {
            check(new HashSet<>(voices).size() == 7 && voices.getFirst().equals(voices.getLast()), "seven clicks give seven voices and return: " + voices);
            check(this.owner.bukkit.getInventory().getItemInMainHand().getAmount() == 1, "the note block is not used up");
            check(!this.wolf.isSitting(), "a new voice does not seat the wolf");
        });
        // The owner stands up at once, so only the hush keeps the pack quiet. Both wolves try to bark every tick.
        then(60, () -> { this.owner.bukkit.setSneaking(true); });
        then(5, () -> { click(this.owner); this.owner.bukkit.setSneaking(false); });
        then(2, () -> { this.owner.heard.clear(); this.stranger.heard.clear(); this.chatter = true; });
        then(4, () -> { bark(this.foreign); });
        then(2, () -> { check(barks(this.owner).size() == 1, "another player's wolf still barks: " + barks(this.owner)); this.owner.heard.clear(); });
        then(1, () -> this.mate.damage(1, DamageSource.builder(DamageType.CACTUS).build()));
        then(3, () -> check(this.owner.heard.contains(sound(voice(this.mate)).replace("ambient", "hurt")), "a hushed wolf still cries when hurt: " + this.owner.heard));
        then(20, () -> check(barks(this.owner).isEmpty() && this.mate.isSilent(), "the pack is silent for the preview: " + barks(this.owner)));
        then(20, () -> { check(!this.mate.isSilent() && !this.wolf.isSilent() && !barks(this.owner).isEmpty(), "the pack barks again afterwards"); this.chatter = false; });
        // A button held for 20 ticks sends a click every 4.
        int[] changes = {0}; String[] last = {null};
        then(5, () -> { this.owner.bukkit.setSneaking(true); hold(Material.BRUSH); last[0] = coat(this.wolf); });
        for (int i = 0; i < 5; i++) then(4, () -> { click(this.owner); if (!coat(this.wolf).equals(last[0])) { changes[0]++; last[0] = coat(this.wolf); } });
        then(10, () -> check(changes[0] == 3, "a held button changes the coat every other click: " + changes[0]));
        then(1, () -> { this.stranger.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.BRUSH)); this.stranger.bukkit.setSneaking(true); last[0] = coat(this.wolf); click(this.stranger); });
        then(5, () -> check(coat(this.wolf).equals(last[0]), "a stranger cannot brush the wolf"));
        then(1, () -> { this.wolf.setBaby(); hold(Material.NOTE_BLOCK); last[0] = voice(this.wolf); this.owner.heard.clear(); click(this.owner); });
        then(5, () -> { check(voice(this.wolf).equals(last[0]) && barks(this.owner).isEmpty(), "a pup keeps its voice"); hold(Material.BRUSH); last[0] = coat(this.wolf); click(this.owner); });
        then(5, () -> { check(!coat(this.wolf).equals(last[0]), "a pup can be brushed"); this.wolf.setAdult(); });
        // Standing up, both items seat the wolf as before.
        then(5, () -> { this.owner.bukkit.setSneaking(false); last[0] = coat(this.wolf); click(this.owner); });
        then(10, () -> { check(this.wolf.isSitting() && coat(this.wolf).equals(last[0]), "a brush without sneaking seats the wolf"); this.owner.bukkit.setSneaking(true); click(this.owner); });
        then(10, () -> { check(this.wolf.isSitting() && !coat(this.wolf).equals(last[0]), "a seated wolf stays seated while brushed"); config("brush-changes-coat: true", "brush-changes-coat: false"); last[0] = coat(this.wolf); click(this.owner); });
        then(10, () -> { check(!this.wolf.isSitting() && coat(this.wolf).equals(last[0]), "switched off, the brush only seats and raises"); config("voice-mode: low-frequency", "voice-mode: quiet"); });
        then(5, () -> { last[0] = voice(this.wolf); hold(Material.NOTE_BLOCK); this.owner.heard.clear(); click(this.owner); });
        then(5, () -> {
            check(last[0].startsWith("trailfang:quiet/") && voice(this.wolf).startsWith("trailfang:quiet/") && !voice(this.wolf).equals(last[0]), "quiet mode keeps the muted variant: " + last[0] + " to " + voice(this.wolf));
            check(barks(this.owner).equals(List.of(sound(voice(this.wolf)))), "quiet mode still lets the new voice be heard");
            last[0] = voice(this.wolf); config("voice-mode: quiet", "voice-mode: low-frequency");
        });
        then(5, () -> check(voice(this.wolf).equals("minecraft:" + last[0].substring("trailfang:quiet/".length())), "leaving quiet mode keeps the chosen voice: " + voice(this.wolf)));
    }
}
