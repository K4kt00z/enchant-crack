package dev.alex.enchcrack.sim;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntConsumer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** Rough single-thread timings. Run with: ./gradlew test -Pbenchmarks --tests '*Benchmark' */
@Tag("benchmark")
@ExtendWith(EphemeralTestServerProvider.class)
class SimBenchmark {
    private static final List<ItemStack> ITEMS = List.of(
            new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.BOOK),
            new ItemStack(Items.GOLDEN_HELMET), new ItemStack(Items.BOW));

    static volatile int sink;

    @Test
    void vanillaPath(MinecraftServer server) {
        Registry<Enchantment> registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        for (ItemStack item : ITEMS) {
            report("simulate, 15 shelves, " + item.getItem(), 200_000,
                    seed -> sink += VanillaEnchantSim.simulate(seed, item, 15, registry).slot(2).enchantments().size());
        }
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        report("costs only, diamond sword", 2_000_000, seed -> sink += VanillaEnchantSim.costs(seed, sword, 7)[1]);

        // Planner-style: one seed, every bookshelf count, all three slots, memoized by (slot, cost).
        report("planner seed (all 16 shelf counts), diamond sword", 20_000, seed -> {
            Map<Long, List<EnchantmentLevel>> memo = new HashMap<>();
            for (int shelves = 0; shelves <= 15; shelves++) {
                int[] costs = VanillaEnchantSim.costs(seed, sword, shelves);
                for (int slot = 0; slot < 3; slot++) {
                    int s = slot;
                    if (costs[slot] > 0) {
                        sink += memo.computeIfAbsent(((long) slot << 32) | costs[slot],
                                k -> VanillaEnchantSim.enchantments(seed, sword, s, costs[s], registry)).size();
                    }
                }
            }
        });
    }

    static void report(String name, int iterations, IntConsumer body) {
        Random random = new Random(42);
        for (int i = 0; i < iterations / 4; i++) {
            body.accept(random.nextInt()); // warm-up
        }
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            body.accept(random.nextInt());
        }
        double nsPer = (System.nanoTime() - start) / (double) iterations;
        System.out.printf("[bench] %-55s %10.0f ns/op  (%,.0f ops/s)%n", name, nsPer, 1e9 / nsPer);
    }
}
