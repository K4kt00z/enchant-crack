package dev.alex.enchcrack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/**
 * Checks that unit tests run in a bootstrapped game environment. The Phase 2 simulation tests
 * rely on real vanilla items.
 */
class GameEnvironmentTest {
    @Test
    void vanillaItemsAreBootstrapped() {
        assertEquals(10, new ItemStack(Items.DIAMOND_SWORD).getEnchantmentValue());
        assertEquals(1, new ItemStack(Items.BOOK).getEnchantmentValue());
        assertTrue(new ItemStack(Items.DIAMOND_PICKAXE).isEnchantable());
    }
}
