package dev.alex.enchcrack.plan;

import dev.alex.enchcrack.sim.EnchantmentLevel;
import java.util.List;
import net.minecraft.world.item.ItemStack;

/**
 * Steps to get a requested enchantment.
 *
 * @param throwCount  items to throw first (0 for none)
 * @param dummy       whether a dummy enchant (any item, any slot) is needed to draw the next seed;
 *                    false when the current seed already gives the result
 * @param seed        the enchantment seed the target enchant will use
 * @param slot        target slot, 0-based (shown to the player 1-based)
 * @param bookshelves bookshelf power for the target enchant
 * @param cost        the level cost shown in that slot
 * @param result      what the item will get
 */
public record Plan(ItemStack item, int throwCount, boolean dummy, int seed, int slot, int bookshelves, int cost,
        List<EnchantmentLevel> result) {
    /** Lines for chat, numbered. */
    public List<String> steps() {
        List<String> steps = new java.util.ArrayList<>();
        if (throwCount > 0) {
            steps.add("Throw " + throwCount + " item" + (throwCount == 1 ? "" : "s") + ".");
        }
        if (dummy) {
            steps.add("Enchant any other item in slot 1 (it only advances the seed).");
        }
        steps.add("Enchant the " + item.getHoverName().getString() + " in slot " + (slot + 1) + " with "
                + bookshelves + " bookshelves (" + cost + " levels).");
        List<String> numbered = new java.util.ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            numbered.add((i + 1) + ". " + steps.get(i));
        }
        return numbered;
    }
}
