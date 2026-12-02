package dev.alex.enchcrack.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EphemeralTestServerProvider.class)
class VanillaEnchantSimTest {
    private static Registry<Enchantment> registry(MinecraftServer server) {
        return server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
    }

    @Test
    void zeroEnchantabilityShowsNothing(MinecraftServer server) {
        // Shears are accepted by the table but have enchantability 0: every slot stays empty.
        ItemStack shears = new ItemStack(Items.SHEARS);
        assertTrue(shears.isEnchantable());
        assertEquals(TableResult.EMPTY, VanillaEnchantSim.simulate(99, shears, 15, registry(server)));
        assertArrayEquals(new int[3], VanillaEnchantSim.costs(99, shears, 15));
    }

    @Test
    void doesNotModifyTheItem(MinecraftServer server) {
        ItemStack book = new ItemStack(Items.BOOK);
        ItemStack before = book.copy();
        VanillaEnchantSim.simulate(7, book, 15, registry(server));
        assertTrue(ItemStack.matches(before, book));
    }

    @Test
    void rejectsNegativeBookshelves(MinecraftServer server) {
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        assertThrows(IllegalArgumentException.class, () -> VanillaEnchantSim.simulate(1, sword, -1, registry(server)));
        assertThrows(IllegalArgumentException.class, () -> VanillaEnchantSim.costs(1, sword, -1));
    }

    @Test
    void enchantmentsMatchesTheSlotList(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        Random random = new Random(5);
        for (ItemStack item : TestItems.tableEnchantable()) {
            for (int i = 0; i < 50; i++) {
                int seed = random.nextInt();
                int shelves = random.nextInt(16);
                TableResult table = VanillaEnchantSim.simulate(seed, item, shelves, registry);
                for (int slot = 0; slot < TableResult.SLOTS; slot++) {
                    int cost = table.slot(slot).cost();
                    if (cost > 0) {
                        assertEquals(table.slot(slot).enchantments(), VanillaEnchantSim.enchantments(seed, item, slot, cost, registry));
                    }
                }
            }
        }
    }

    @Test
    void isSafeToCallFromManyThreads(MinecraftServer server) throws Exception {
        // The cracker and planner search off the render thread, possibly in parallel.
        Registry<Enchantment> registry = registry(server);
        List<ItemStack> items = TestItems.tableEnchantable();
        Random random = new Random(11);
        int n = 20_000;
        int[] seeds = new int[n];
        int[] itemIndex = new int[n];
        int[] shelves = new int[n];
        TableResult[] expected = new TableResult[n];
        for (int i = 0; i < n; i++) {
            seeds[i] = random.nextInt();
            itemIndex[i] = random.nextInt(items.size());
            shelves[i] = random.nextInt(16);
            expected[i] = VanillaEnchantSim.simulate(seeds[i], items.get(itemIndex[i]), shelves[i], registry);
        }
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int offset = t;
                futures.add(pool.submit(() -> {
                    // All threads share the same ItemStack instances and registry.
                    for (int i = offset; i < n; i += 1) {
                        int k = (i + offset * 997) % n;
                        assertEquals(expected[k], VanillaEnchantSim.simulate(seeds[k], items.get(itemIndex[k]), shelves[k], registry));
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
