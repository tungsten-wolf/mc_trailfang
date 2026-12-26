package probe;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Exercise the installed plugin by its public command, without a live client or operator account. */
public final class SparChecks extends DuelChecks {
    private Player opponent;
    private int checks;
    private static final String NAME = "TrailSparBot";

    private void require(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        checks++;
    }

    private void start() throws Exception { start(9341, "PUSH", 9); }

    private void start(int seed, String style, int delay) throws Exception {
        Bukkit.dispatchCommand(owner.bukkit, "trailspar start " + seed);
        opponent = Bukkit.getPlayerExact(NAME);
        require(opponent != null && opponent.isOnline() && opponent.getScoreboardTags().contains("trailspar.bot"), "join");
        Object bot = field(getServer().getPluginManager().getPlugin("TrailSpar"), "bot");
        require(field(bot,"style").toString().equals(style) && (int)field(bot,"delay") == delay, "reproducible style");
        require(!opponent.isPersistent() && !opponent.getCanPickupItems(), "no inventory retention");
    }

    private Wolf tame(int x, Player who, boolean sit) {
        Wolf w = world.spawn(new org.bukkit.Location(world, x, FLOOR, -2), Wolf.class, wolf -> {
            wolf.setTamed(true);
            wolf.setOwner(who);
            wolf.setAI(false);
            wolf.setSitting(sit);
        });
        pack.add(w);
        return w;
    }

    @Override void prepare() {
        resetScene();
        fill(-18, 18, FLOOR, FLOOR+5, -18, 18, Material.AIR);
        fill(-18, 18, FLOOR-2, FLOOR-1, -18, 18, Material.GRASS_BLOCK);
        owner.place(0, FLOOR, 0, true);
        owner.look(new org.bukkit.Location(world, 0, FLOOR+1.5, 8));
        enemy.place(-7, FLOOR, 0, true);
        owner.bukkit.addAttachment(this, "trailspar.use", true);
        checks = 0;
    }

    @Override void play() throws Exception {
        switch (t) {
            case 1 -> {
                Bukkit.dispatchCommand(owner.bukkit, "trailspar start invalid");
                require(Bukkit.getPlayerExact(NAME) == null, "reject invalid seed");
                start();
                Bukkit.dispatchCommand(owner.bukkit, "trailspar start 2");
                require(Bukkit.getPlayerExact(NAME) == opponent, "one session");
                require(Bukkit.dispatchCommand(owner.bukkit, "trailspar status"), "status");
            }
            case 7 -> {
                require(opponent.getInventory().getItemInMainHand().getType() == Material.IRON_SWORD, "practice gear");
                enemy.bukkit.setNoDamageTicks(0);
                enemy.bukkit.damage(3, opponent);
                require(enemy.bukkit.getHealth() == 20, "third player protected");
                opponent.setNoDamageTicks(0);
                opponent.damage(4, enemy.bukkit);
                require(opponent.getHealth() == 20, "bystander cannot injure bot");
                owner.bukkit.setNoDamageTicks(0);
                owner.bukkit.damage(1, opponent);
                require(owner.bukkit.getHealth() == 19, "normal hit");
                owner.bukkit.setNoDamageTicks(0);
                owner.bukkit.damage(100, opponent);
                require(owner.bukkit.getHealth() == 19 && !owner.bukkit.isDead(), "lethal exchange stopped");
            }
            case 10 -> {
                require(Bukkit.getPlayerExact(NAME) == null, "left after lethal hit");
                start();
                owner.bukkit.setGameMode(GameMode.CREATIVE);
            }
            case 14 -> {
                require(Bukkit.getPlayerExact(NAME) == null, "left when owner changed game mode");
                owner.bukkit.setGameMode(GameMode.SURVIVAL);
                start();
                require(Bukkit.dispatchCommand(owner.bukkit, "trailspar stop"), "stop");
                require(Bukkit.getPlayerExact(NAME) == null, "left after stop");
            }
            case 20 -> {
                boolean pvp = world.getPVP();
                try {
                    world.setPVP(false);
                    Bukkit.dispatchCommand(owner.bukkit, "trailspar start 1");
                    require(Bukkit.getPlayerExact(NAME) == null, "PvP disabled");
                } finally { world.setPVP(pvp); }
                start(1, "PUSH", 8);
                enemy.bukkit.addAttachment(this, "trailspar.use", true);
                Bukkit.dispatchCommand(enemy.bukkit, "trailspar stop");
                require(Bukkit.getPlayerExact(NAME) == opponent, "unrelated participant cannot stop");
            }
            case 21 -> {
                tame(3, owner.bukkit, true);
                tame(5, enemy.bukkit, false);
                tame(7, owner.bukkit, false);
            }
            case 23 -> {
                for (int i = 0; i < 3; i++) {
                    Wolf wolf = pack.get(i);
                    require(wolf.isSitting() == (i == 0), "sitting state");
                    require(wolf.getOwnerUniqueId().equals((i == 1 ? enemy : owner).bukkit.getUniqueId()), "owner");
                    double hp = wolf.getHealth();
                    wolf.setNoDamageTicks(0);
                    wolf.damage(3, opponent);
                    log("wolf " + i + " hp " + hp + " -> " + wolf.getHealth());
                    if (i == 2) require(wolf.getHealth() < hp, "participating wolf");
                    else require(wolf.getHealth() == hp, "sitting or unrelated wolf protected");
                }
                Wolf wolf = pack.getLast();
                wolf.setNoDamageTicks(0);
                wolf.damage(200, opponent);
                require(!wolf.isDead() && wolf.getHealth() > 0, "lethal wolf damage stopped");
                for (Wolf w : pack) w.remove();
                pack.clear();
            }
            case 26 -> {
                require(Bukkit.getPlayerExact(NAME) == null, "left after protecting wolf");
                start(2, "CLEAR", 9);
                owner.place(-24, FLOOR, -24, true);
            }
            case 30 -> {
                require(Bukkit.getPlayerExact(NAME) == null, "outside practice radius");
                owner.place(0, FLOOR, 0, true);
                owner.look(new org.bukkit.Location(world, 0, FLOOR+1.5, 8));
                start(3, "DART", 6);
                opponent.setNoDamageTicks(0);
                opponent.damage(200, owner.bukkit);
                require(!opponent.isDead() && opponent.getHealth() == 20, "opponent concedes");
            }
            case 34 -> {
                require(Bukkit.getPlayerExact(NAME) == null, "left after concession");
                start();
                var plugin = getServer().getPluginManager().getPlugin("TrailSpar");
                getServer().getPluginManager().disablePlugin(plugin);
                require(Bukkit.getPlayerExact(NAME) == null && field(plugin, "bot") == null, "clean shutdown");
                log("result " + scene + "," + checks + "," + ports);
                cleanUp();
            }
        }
    }
}
