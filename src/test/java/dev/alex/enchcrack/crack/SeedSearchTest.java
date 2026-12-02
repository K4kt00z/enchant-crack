package dev.alex.enchcrack.crack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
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
class SeedSearchTest {
    private static final ItemStack SWORD = new ItemStack(Items.DIAMOND_SWORD);
    private static final ItemStack BOOK = new ItemStack(Items.BOOK);
    private static final ItemStack PICKAXE = new ItemStack(Items.IRON_PICKAXE);

    private static Registry<Enchantment> registry(MinecraftServer server) {
        return server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
    }

    /** What the table shows for the true seed (the simulator is verified against the real menu). */
    private static Observation observe(int seed, ItemStack item, int shelves, Registry<Enchantment> registry) {
        return Observation.of(item, shelves, VanillaEnchantSim.simulate(seed, item, shelves, registry));
    }

    private static SeedSearch.Result search(KnownBits known, List<Observation> obs, Registry<Enchantment> registry) {
        return SeedSearch.search(known, obs, registry, 3, SeedSearch.DEFAULT_MAX_COST_SURVIVORS, new SearchProgress(), () -> false);
    }

    @Test
    void vanillaServerLowBitsFindTheSeed(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        Random random = new Random(3);
        int afterOne = 0;
        int afterThree = 0;
        int trials = 60;
        for (int t = 0; t < trials; t++) {
            int seed = random.nextInt();
            KnownBits known = KnownBits.low16((short) seed); // what a vanilla client receives
            List<Observation> obs = new ArrayList<>();
            obs.add(observe(seed, SWORD, 15, registry));
            SeedSearch.Result first = search(known, obs, registry);
            assertEquals(SeedSearch.Status.DONE, first.status());
            assertTrue(Arrays.binarySearch(first.candidates(), seed) >= 0, "true seed must survive");
            afterOne += first.candidates().length;

            obs.add(observe(seed, BOOK, 7, registry));
            obs.add(observe(seed, PICKAXE, 11, registry));
            SeedSearch.Result third = search(known, obs, registry);
            assertTrue(Arrays.binarySearch(third.candidates(), seed) >= 0);
            afterThree += third.candidates().length;
            for (int c : third.candidates()) {
                assertTrue(known.admits(c));
            }
        }
        System.out.printf("[seed search] 2^16 space: avg %.2f candidates after 1 observation, %.2f after 3%n",
                afterOne / (double) trials, afterThree / (double) trials);
        assertEquals(trials, afterThree, "three observations should always pin the seed down");
    }

    @Test
    void incrementalFilterEqualsFreshSearch(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        int seed = 0x1234ABCD;
        KnownBits known = KnownBits.low16(seed);
        List<Observation> obs = new ArrayList<>(List.of(observe(seed, BOOK, 2, registry)));
        int[] before = search(known, obs, registry).candidates();
        obs.add(observe(seed, SWORD, 9, registry));
        int[] filtered = SeedSearch.filter(before, obs, registry, 3, new SearchProgress(), () -> false);
        assertArrayEquals(search(known, obs, registry).candidates(), filtered);
        assertTrue(Arrays.binarySearch(filtered, seed) >= 0);
    }

    @Test
    void neoForgeFullSeedIsVerifiedOrRejected(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        int seed = -987654321;
        List<Observation> obs = List.of(observe(seed, SWORD, 15, registry));
        assertArrayEquals(new int[] {seed}, search(KnownBits.full(seed), obs, registry).candidates());
        // The server claims a different seed than the table behaves like: no candidate.
        assertEquals(0, search(KnownBits.full(seed + 1), obs, registry).candidates().length);
    }

    @Test
    void staleObservationsRuleOutTheTrueSeed(MinecraftServer server) {
        // Why snapshots must wait for the server: a stale observation (real costs, clue left over
        // from the previous item) does not just fail. It removes the true seed and can leave
        // other, wrong seeds that happen to fit, i.e. a confident wrong answer.
        Registry<Enchantment> registry = registry(server);
        Random random = new Random(8);
        int wrongAnswers = 0;
        for (int t = 0; t < 40; t++) {
            int seed = random.nextInt();
            Observation sword = observe(seed, SWORD, 15, registry);
            Observation book = observe(seed, BOOK, 15, registry);
            Observation stale = new Observation(SWORD, 15, List.of(
                    new Observation.Slot(sword.cost(0), book.slots().get(0).clueId(), book.slots().get(0).clueLevel()),
                    sword.slots().get(1), sword.slots().get(2)));
            if (stale.sameAs(sword)) {
                continue; // the book happened to show the same clue
            }
            int[] candidates = search(KnownBits.low16(seed), List.of(stale), registry).candidates();
            assertTrue(Arrays.binarySearch(candidates, seed) < 0, "stale data must not fit the true seed");
            if (candidates.length > 0) {
                wrongAnswers++;
            }
        }
        System.out.printf("[seed search] stale observation left only wrong candidates in %d of 40 trials%n", wrongAnswers);
    }

    @Test
    void parallelSearchOverALargeSpace(MinecraftServer server) {
        // 2^24 candidates (8 known bits) exercises the multi-threaded path quickly.
        Registry<Enchantment> registry = registry(server);
        int seed = 0x5EED5EED;
        KnownBits known = new KnownBits(8, seed);
        List<Observation> obs = List.of(
                observe(seed, SWORD, 15, registry), observe(seed, BOOK, 4, registry),
                observe(seed, PICKAXE, 10, registry), observe(seed, SWORD, 1, registry));
        SearchProgress progress = new SearchProgress();
        SeedSearch.Result result = SeedSearch.search(known, obs, registry, 3, SeedSearch.DEFAULT_MAX_COST_SURVIVORS, progress, () -> false);
        assertEquals(SeedSearch.Status.DONE, result.status());
        assertTrue(Arrays.binarySearch(result.candidates(), seed) >= 0);
        assertEquals(progress.total(), progress.done());
        assertEquals(1.0, progress.fraction());
    }

    @Test
    void tooManySurvivorsStopsEarly(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        int seed = 7;
        // One observation at full power, nothing known: millions of seeds share these costs.
        SeedSearch.Result result = SeedSearch.search(KnownBits.NONE, List.of(observe(seed, SWORD, 15, registry)), registry,
                3, 1000, new SearchProgress(), () -> false);
        assertEquals(SeedSearch.Status.TOO_MANY, result.status());
        assertTrue(result.costSurvivors() > 1000);
    }

    @Test
    void searchCanBeCancelled(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        AtomicInteger polls = new AtomicInteger();
        SearchProgress progress = new SearchProgress();
        SeedSearch.Result result = SeedSearch.search(KnownBits.NONE, List.of(observe(1, SWORD, 3, registry)), registry,
                3, SeedSearch.DEFAULT_MAX_COST_SURVIVORS, progress, () -> polls.incrementAndGet() > 5);
        assertEquals(SeedSearch.Status.CANCELLED, result.status());
        assertFalse(progress.done() >= progress.total(), "cancelled long before the end");
    }

    @Test
    void knownBitsMapping() {
        KnownBits low = KnownBits.low16((short) 0xBEEF);
        assertEquals(65536, low.spaceSize());
        assertEquals(0xBEEF, low.seedAt(0) & 0xFFFF);
        assertEquals(0xFFFFBEEF, low.seedAt(0xFFFF));
        assertTrue(low.admits(0x1234BEEF));
        assertFalse(low.admits(0x1234BEEE));
        assertEquals(1, KnownBits.full(-5).spaceSize());
        assertEquals(-5, KnownBits.full(-5).seedAt(0));
        assertEquals(1L << 32, KnownBits.NONE.spaceSize());
        assertEquals(-1, KnownBits.NONE.seedAt(0xFFFFFFFFL));
        assertTrue(KnownBits.full(0x1234BEEF).compatibleWith(low));
        assertFalse(KnownBits.low16(0x0001).compatibleWith(low));
    }
}
