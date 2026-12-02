package dev.alex.enchcrack.plan;

import dev.alex.enchcrack.sim.EnchantmentLevel;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * What the player wants on an item.
 * <ul>
 *   <li>{@code with E [L]}: E at level L or higher (default 1).</li>
 *   <li>{@code without E}: no E.</li>
 *   <li>{@code exactly E [L]}: E at exactly level L (any level if L is left out), and nothing besides
 *       the enchantments named with {@code with} or {@code exactly}.</li>
 * </ul>
 */
public record Request(ItemStack item, List<Clause> clauses) {
    public enum Kind {
        WITH, WITHOUT, EXACTLY
    }

    /** @param level minimum (WITH) or exact (EXACTLY) level; 0 means any */
    public record Clause(Kind kind, Holder<Enchantment> enchantment, int level) {
    }

    public Request {
        item = item.copyWithCount(1);
        clauses = List.copyOf(clauses);
    }

    public boolean accepts(List<EnchantmentLevel> result) {
        boolean exact = false;
        for (Clause c : clauses) {
            int level = levelOf(result, c.enchantment());
            switch (c.kind()) {
                case WITH -> {
                    if (level < Math.max(1, c.level())) {
                        return false;
                    }
                }
                case WITHOUT -> {
                    if (level > 0) {
                        return false;
                    }
                }
                case EXACTLY -> {
                    exact = true;
                    if (level == 0 || (c.level() > 0 && level != c.level())) {
                        return false;
                    }
                }
            }
        }
        if (exact) {
            for (EnchantmentLevel e : result) {
                boolean named = clauses.stream().anyMatch(c -> c.kind() != Kind.WITHOUT && c.enchantment().equals(e.enchantment()));
                if (!named) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int levelOf(List<EnchantmentLevel> result, Holder<Enchantment> enchantment) {
        for (EnchantmentLevel e : result) {
            if (e.enchantment().equals(enchantment)) {
                return e.level();
            }
        }
        return 0;
    }
}
