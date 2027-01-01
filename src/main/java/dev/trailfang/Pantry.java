package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.event.entity.EntityRegainHealthEvent.RegainReason;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

final class Pantry {
    private final Companion pet;
    private boolean locked;
    private final List<ItemStack> items = new ArrayList<>();

    Pantry(Companion pet) {
        this.pet = pet;
        PersistentDataContainer data = pet.wolf.getPersistentDataContainer();

        try {
            byte[] bagBytes = data.get(pet.app.bagKey, PersistentDataType.BYTE_ARRAY);
            if (bagBytes != null) {
                for (ItemStack stack : ItemStack.deserializeItemsFromBytes(bagBytes)) {
                    if (stack != null && !stack.isEmpty()) {
                        this.items.add(stack);
                    }
                }
            } else {
                byte[] foodBytes = data.get(pet.app.foodKey, PersistentDataType.BYTE_ARRAY);
                if (foodBytes != null) {
                    ItemStack single = ItemStack.deserializeBytes(foodBytes);
                    if (!single.isEmpty()) {
                        this.items.add(single);
                    }
                }
            }
        } catch (RuntimeException ex) {
            this.items.clear();
            this.locked = true;
            pet.app
                .getLogger()
                .log(
                    Level.WARNING,
                    "Cannot decode wolf pantry " + pet.wolf.getUniqueId() + "; original data preserved, food operations disabled",
                    (Throwable)ex
                );
        }
    }

    // Asked every time: /tf reload replaces the settings while wolves keep their bags.
    private Settings cfg() {
        return this.pet.app.cfg;
    }

    boolean locked() {
        return this.locked;
    }

    boolean hasFood() {
        return !this.locked && this.usableCount() > 0;
    }

    private int usableCount() {
        int total = 0;

        for (ItemStack stack : this.items) {
            if (this.heal(stack) > 0.0) {
                total += stack.getAmount();
            }
        }

        return total;
    }

    /** All the health this bag can give back. */
    double supply() {
        double total = 0;
        if (!this.locked) for (ItemStack stack : this.items) total += this.heal(stack) * stack.getAmount();
        return total;
    }

    private void save() {
        if (!this.locked) {
            PersistentDataContainer data = this.pet.wolf.getPersistentDataContainer();
            if (this.items.isEmpty()) {
                data.remove(this.pet.app.bagKey);
            } else {
                data.set(this.pet.app.bagKey, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(this.items));
            }

            data.remove(this.pet.app.foodKey);
        }
    }

    int count() {
        int total = 0;

        for (ItemStack stack : this.items) {
            total += stack.getAmount();
        }

        return total;
    }

    double heal(ItemStack stack) {
        return this.cfg().heal.getOrDefault(stack.getType(), 0.0);
    }

    ItemStack first() {
        return this.items.isEmpty() ? null : this.items.getFirst();
    }

    List<ItemStack> all() {
        return List.copyOf(this.items);
    }

    private ItemStack worst() {
        return this.items.stream().min(Comparator.comparingDouble(this::heal)).orElse(null);
    }

    int accepts(ItemStack stack, boolean replace) {
        if (!this.locked && !(this.heal(stack) <= 0.0) && stack.getAmount() > 0) {
            int space = this.cfg().capacity - this.count();
            if (space > 0) {
                return Math.min(space, stack.getAmount());
            }

            ItemStack worst = this.worst();
            return replace && space == 0 && worst != null && this.heal(worst) < this.heal(stack) ? Math.min(worst.getAmount(), stack.getAmount()) : 0;
        }

        return 0;
    }

    private void append(ItemStack stack) {
        int left = stack.getAmount();

        for (ItemStack stored : this.items) {
            if (stored.isSimilar(stack)) {
                int moved = Math.min(left, Math.max(0, stored.getMaxStackSize() - stored.getAmount()));
                if (moved > 0) {
                    stored.setAmount(stored.getAmount() + moved);
                }

                left -= moved;
                if (left == 0) {
                    return;
                }
            }
        }

        while (left > 0) {
            int part = Math.min(left, Math.max(1, stack.getMaxStackSize()));
            this.items.add(stack.asQuantity(part));
            left -= part;
        }
    }

    ItemStack accept(ItemStack stack, boolean replace) {
        if (!stack.isEmpty() && this.accepts(stack, replace) == stack.getAmount()) {
            ItemStack removed = null;
            if (this.count() == this.cfg().capacity) {
                ItemStack worst = this.worst();
                removed = worst.asQuantity(stack.getAmount());
                this.subtract(worst, stack.getAmount());
            }

            this.append(stack);
            this.save();
            return removed;
        }

        throw new IllegalArgumentException("Invalid deposit");
    }

    private void subtract(ItemStack stack, int amount) {
        if (amount == stack.getAmount()) {
            this.items.remove(stack);
        } else {
            stack.setAmount(stack.getAmount() - amount);
        }
    }

    ItemStack withdraw() {
        if (!this.locked && !this.items.isEmpty()) {
            ItemStack stack = this.items.removeFirst();
            this.save();
            return stack;
        }

        return null;
    }

    int withdrawTo(PlayerInventory inventory) {
        if (!this.locked && !this.items.isEmpty()) {
            ItemStack food = this.items.getFirst();
            ItemStack[] original = inventory.getStorageContents();
            ItemStack[] contents = original.clone();
            int total = food.getAmount();
            int left = total;
            int maxStack = Math.min(inventory.getMaxStackSize(), food.getMaxStackSize());
            if (maxStack <= 0) {
                return 0;
            }

            for (int i = 0; i < contents.length && left > 0; i++) {
                ItemStack slot = contents[i];
                if (slot != null && !slot.isEmpty() && slot.isSimilar(food)) {
                    int moved = Math.min(left, Math.max(0, maxStack - slot.getAmount()));
                    if (moved > 0) {
                        contents[i] = slot.asQuantity(slot.getAmount() + moved);
                        left -= moved;
                    }
                }
            }

            for (int i = 0; i < contents.length && left > 0; i++) {
                ItemStack emptySlot = contents[i];
                if (emptySlot == null || emptySlot.isEmpty()) {
                    int placed = Math.min(maxStack, left);
                    contents[i] = food.asQuantity(placed);
                    left -= placed;
                }
            }

            int withdrawn = total - left;
            if (withdrawn == 0) {
                return 0;
            }

            inventory.setStorageContents(contents);

            try {
                this.subtract(food, withdrawn);
                this.save();
                return withdrawn;
            } catch (RuntimeException ex) {
                if (withdrawn == total) {
                    this.items.addFirst(food);
                } else {
                    food.setAmount(total);
                }

                inventory.setStorageContents(original);
                throw ex;
            }
        } else {
            return 0;
        }
    }

    void eat(long now) {
        if (!this.locked && !this.items.isEmpty() && now >= this.pet.nextMeal && this.pet.wolf.isAdult()) {
            double health = this.pet.wolf.getHealth();
            double maxHealth = this.pet.maxHP();
            double missing = maxHealth - health;
            if (!(missing < this.cfg().missing)) {
                ItemStack best = null;
                double bestValue = Double.NEGATIVE_INFINITY;

                for (ItemStack stack : this.items) {
                    double healing = this.heal(stack);
                    double value = Math.min(healing, missing) - Math.max(0.0, healing - missing) * 0.01;
                    if (healing > 0.0 && value > bestValue) {
                        best = stack;
                        bestValue = value;
                    }
                }

                if (best != null) {
                    double healed = Rules.meal(health, maxHealth, this.cfg().missing, this.heal(best), now, this.pet.nextMeal);
                    if (!(healed <= 0.0)) {
                        this.pet.nextMeal = now + this.cfg().eatTicks;
                        this.pet.wolf.heal(healed, RegainReason.EATING);
                        if (!this.pet.wolf.isDead() && !(this.pet.wolf.getHealth() <= health) && this.items.contains(best)) {
                            Location mouth = this.pet.wolf.getEyeLocation();
                            mouth.add(mouth.getDirection().multiply(0.34)).subtract(0.0, 0.13, 0.0);
                            this.pet.wolf.getWorld().spawnParticle(Particle.ITEM, mouth, 7, 0.08, 0.055, 0.08, 0.025, best.asQuantity(1));
                            this.subtract(best, 1);
                            this.save();
                            this.pet.wolf.getWorld().playSound(this.pet.wolf.getLocation(), Sound.ENTITY_GENERIC_EAT, 0.55F, 1.1F);
                        }
                    }
                }
            }
        }
    }

    /** One piece for a pup, the least nourishing one. */
    void spend() {
        ItemStack worst = this.locked ? null : this.items.stream().filter(s -> this.heal(s) > 0.0).min(Comparator.comparingDouble(this::heal)).orElse(null);
        if (worst != null) {
            this.subtract(worst, 1);
            this.save();
        }
    }

    private void transfer(Pantry to, int amount) {
        while (amount > 0 && !this.items.isEmpty()) {
            ItemStack best = this.items.stream().filter(stack -> this.heal(stack) > 0.0).max(Comparator.comparingDouble(this::heal)).orElse(null);
            if (best != null) {
                int moved = Math.min(amount, best.getAmount());
                to.append(best.asQuantity(moved));
                this.subtract(best, moved);
                amount -= moved;
                continue;
            }
            break;
        }

        this.save();
        to.save();
    }

    /** Wolves share food with their own team, the same collar color. */
    static void balance(List<Companion> pack, int radius) {
        if (pack.size() >= 2) {
            ArrayList<Companion> sharers = new ArrayList<>();

            for (Companion member : pack) {
                if (member.wolf.isAdult() && member.wolf.isTicking() && !member.bag.locked) {
                    sharers.add(member);
                }
            }

            sharers.sort(Comparator.comparingDouble(pet -> pet.wolf.getHealth() / pet.maxHP()));

            for (Companion receiver : sharers) {
                Pantry bag = receiver.bag;
                Companion donor = null;
                int mostFood = bag.usableCount();

                for (Companion candidate : sharers) {
                    if (candidate != receiver
                        && candidate.bag.usableCount() > mostFood
                        && candidate.wolf.getCollarColor() == receiver.wolf.getCollarColor()
                        && candidate.wolf.getWorld() == receiver.wolf.getWorld()
                        && !(receiver.wolf.getLocation().distanceSquared(candidate.wolf.getLocation()) > radius * radius)) {
                        mostFood = candidate.bag.usableCount();
                        donor = candidate;
                    }
                }

                if (donor != null) {
                    boolean weaker = receiver.wolf.getHealth() < receiver.maxHP() && receiver.wolf.getHealth() / receiver.maxHP() < donor.wolf.getHealth() / donor.maxHP();
                    int shared = Math.min(Math.max(0, bag.cfg().capacity - bag.count()), Rules.share(mostFood, bag.usableCount(), bag.cfg().capacity, weaker));
                    if (shared > 0) {
                        donor.bag.transfer(bag, shared);
                    }
                }
            }
        }
    }
}
