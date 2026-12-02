package dev.alex.enchcrack.crack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.List;
import java.util.Random;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** Differential test: FastCosts against the vanilla-path simulator (itself checked against the real menu). */
class FastCostsTest {
    // Enchantabilities 1 (book, bow), 10 (diamond), 15 (netherite/gold armor 25)... costs don't depend on which.
    private static final List<ItemStack> ITEMS = List.of(
            new ItemStack(Items.BOOK), new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.GOLDEN_HELMET),
            new ItemStack(Items.BOW), new ItemStack(Items.NETHERITE_PICKAXE));

    @Test
    void matchesVanillaCosts() {
        Random random = new Random(77);
        int[] fast = new int[3];
        int checked = 0;
        for (int i = 0; i < 200_000; i++) {
            int seed = i < 8 ? new int[] {0, 1, -1, Integer.MAX_VALUE, Integer.MIN_VALUE, 65535, 65536, -65536}[i] : random.nextInt();
            int power = random.nextInt(21); // includes > 15, which vanilla clamps
            ItemStack item = ITEMS.get(random.nextInt(ITEMS.size()));
            int[] vanilla = VanillaEnchantSim.costs(seed, item, power);
            FastCosts.costs(seed, power, fast);
            assertArrayEquals(vanilla, fast, "seed=" + seed + " power=" + power + " item=" + item);
            assertTrue(FastCosts.matches(seed, power, vanilla[0], vanilla[1], vanilla[2]));
            assertFalse(FastCosts.matches(seed, power, vanilla[0], vanilla[1] + 1, vanilla[2]));
            checked++;
        }
        assertTrue(checked == 200_000);
    }

    @Test
    void everyPowerAndManySeedsAgree() {
        // Exhaustive over powers, dense over a seed range that crosses sign and 16-bit boundaries.
        int[] fast = new int[3];
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        for (int power = 0; power <= 16; power++) {
            for (int seed = -20_000; seed <= 70_000; seed += 7) {
                FastCosts.costs(seed, power, fast);
                assertArrayEquals(VanillaEnchantSim.costs(seed, sword, power), fast, "seed=" + seed + " power=" + power);
            }
        }
    }
}
