package dev.alex.enchcrack.sim;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * What one enchanting-table slot shows and does.
 *
 * @param cost         the displayed level cost; 0 means the slot is unavailable
 * @param clue         the displayed hint, or null when none is shown
 * @param enchantments everything clicking the slot applies, in selection order
 */
public record SlotResult(int cost, @Nullable Clue clue, List<EnchantmentLevel> enchantments) {
    public static final SlotResult EMPTY = new SlotResult(0, null, List.of());

    public SlotResult {
        enchantments = List.copyOf(enchantments);
    }
}
