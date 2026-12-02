package dev.alex.enchcrack.crack;

import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import net.minecraft.core.Registry;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Picks the next table setup (item and bookshelf count) that best splits the remaining seed
 * candidates, i.e. minimizes the expected number of candidates left after observing it.
 * Changing bookshelves takes more effort than swapping the item, so it is slightly penalized.
 */
public final class SetupAdvisor {
    private static final int SAMPLE = 64;
    private static final double BOOKSHELF_PENALTY = 1.5;

    /**
     * @param item               what to put in
     * @param bookshelves        bookshelf power to use
     * @param expectedCandidates expected candidates left after observing this setup
     */
    public record Advice(ItemStack item, int bookshelves, double expectedCandidates, boolean changesItem, boolean changesBookshelves) {
    }

    private SetupAdvisor() {
    }

    /**
     * @param candidates     remaining seeds
     * @param items          items the player has that the table can enchant
     * @param currentItem    the item last observed
     * @param currentShelves the table's bookshelf power now
     * @param maxShelves     the highest power the player can reach without new bookshelves
     * @param observations   setups already observed (repeating one gives no information)
     */
    public static Optional<Advice> advise(int[] candidates, List<ItemStack> items, ItemStack currentItem, int currentShelves,
            int maxShelves, List<Observation> observations, Registry<Enchantment> registry, long sampleSeed) {
        if (candidates.length < 2) {
            return Optional.empty();
        }
        int[] sample = sample(candidates, sampleSeed);
        List<ItemStack> distinct = distinctItems(items, currentItem);
        int top = Math.max(currentShelves, Math.min(maxShelves, 15));

        Advice best = null;
        double bestScore = Double.MAX_VALUE;
        for (ItemStack item : distinct) {
            for (int shelves = 0; shelves <= top; shelves++) {
                int s = shelves;
                if (observations.stream().anyMatch(o -> o.bookshelves() == s && ItemStack.isSameItemSameComponents(o.item(), item))) {
                    continue;
                }
                double expected = expectedRemaining(sample, item, shelves, registry) * candidates.length;
                boolean changesShelves = shelves != currentShelves;
                double score = expected * (changesShelves ? BOOKSHELF_PENALTY : 1.0);
                if (score < bestScore - 1e-9) {
                    bestScore = score;
                    best = new Advice(item, shelves, expected, !ItemStack.isSameItemSameComponents(item, currentItem), changesShelves);
                }
            }
        }
        if (best == null || best.expectedCandidates() >= candidates.length - 1e-9) {
            return Optional.empty(); // nothing the player can do tells the candidates apart
        }
        return Optional.of(best);
    }

    /** Expected fraction of the sample left after observing this setup. */
    private static double expectedRemaining(int[] sample, ItemStack item, int shelves, Registry<Enchantment> registry) {
        Map<List<Observation.Slot>, Integer> groups = new HashMap<>();
        for (int seed : sample) {
            Observation predicted = Observation.of(item, shelves, VanillaEnchantSim.simulate(seed, item, shelves, registry));
            groups.merge(predicted.slots(), 1, Integer::sum);
        }
        double sum = 0;
        for (int size : groups.values()) {
            sum += (double) size * size;
        }
        return sum / ((double) sample.length * sample.length);
    }

    private static int[] sample(int[] candidates, long seed) {
        if (candidates.length <= SAMPLE) {
            return candidates;
        }
        int[] copy = candidates.clone();
        Random random = new Random(seed);
        for (int i = 0; i < SAMPLE; i++) {
            int j = i + random.nextInt(copy.length - i);
            int tmp = copy[i];
            copy[i] = copy[j];
            copy[j] = tmp;
        }
        int[] out = new int[SAMPLE];
        System.arraycopy(copy, 0, out, 0, SAMPLE);
        return out;
    }

    private static List<ItemStack> distinctItems(List<ItemStack> items, ItemStack currentItem) {
        List<ItemStack> out = new ArrayList<>();
        // The current item first, so ties prefer not swapping.
        if (usable(currentItem)) {
            out.add(currentItem.copyWithCount(1));
        }
        for (ItemStack item : items) {
            if (!usable(item)) {
                continue;
            }
            if (out.stream().noneMatch(o -> ItemStack.isSameItemSameComponents(o, item))) {
                out.add(item.copyWithCount(1));
            }
        }
        return out;
    }

    /** Whether the table shows anything for this item. */
    static boolean usable(ItemStack item) {
        return !item.isEmpty() && item.isEnchantable() && item.getEnchantmentValue() > 0;
    }
}
