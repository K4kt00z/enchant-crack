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

    @Test
    void fullSeedSearch(MinecraftServer server) {
        // The fallback when a server falsifies the leaked seed bits: all 2^32 seeds, 3 threads.
        Registry<Enchantment> registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        int seed = 0x13579BDF;
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        java.util.List<dev.alex.enchcrack.crack.Observation> obs = java.util.List.of(
                dev.alex.enchcrack.crack.Observation.of(sword, 15, VanillaEnchantSim.simulate(seed, sword, 15, registry)),
                dev.alex.enchcrack.crack.Observation.of(sword, 4, VanillaEnchantSim.simulate(seed, sword, 4, registry)),
                dev.alex.enchcrack.crack.Observation.of(sword, 9, VanillaEnchantSim.simulate(seed, sword, 9, registry)));
        long start = System.nanoTime();
        dev.alex.enchcrack.crack.SeedSearch.Result r = dev.alex.enchcrack.crack.SeedSearch.search(
                dev.alex.enchcrack.crack.KnownBits.NONE, obs, registry, 3, 4_000_000, new dev.alex.enchcrack.crack.SearchProgress(), () -> false);
        System.out.printf("[bench] full 2^32 seed search, 3 observations, 3 threads: %.1f s, %s, %d cost survivors, %d candidates, found=%s%n",
                (System.nanoTime() - start) / 1e9, r.status(), r.costSurvivors(), r.candidates().length,
                java.util.Arrays.binarySearch(r.candidates(), seed) >= 0);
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
