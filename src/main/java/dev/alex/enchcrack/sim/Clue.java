package dev.alex.enchcrack.sim;

import net.minecraft.core.Holder;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * The hint the enchanting table shows for a slot: one enchantment from the slot's list.
 *
 * @param enchantment the enchantment
 * @param id          its network id in the enchantment registry, as sent in the menu's clue data slot
 * @param level       its level
 */
public record Clue(Holder<Enchantment> enchantment, int id, int level) {
    @Override
    public String toString() {
        return enchantment.unwrapKey().map(k -> k.location().toString()).orElse("?") + " " + level + " (id " + id + ")";
    }
}
