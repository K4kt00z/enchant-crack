package dev.alex.enchcrack.crack;

import dev.alex.enchcrack.rng.Lcg;

/**
 * Allocation-free version of the enchanting table's three level costs, for brute-forcing seeds.
 *
 * <p>Costs only depend on the seed, the bookshelf power and whether the item's enchantability is
 * positive, not on which item it is. This mirrors {@code EnchantmentMenu#slotsChanged}'s cost
 * loop and {@code EnchantmentHelper#getEnchantmentCost} for an item with enchantability &gt; 0.
 * {@code FastCostsTest} checks it against the vanilla-path simulator.
 */
public final class FastCosts {
    private static final int MAX_POWER = 15;

    private FastCosts() {
    }

    /** Writes the three costs for {@code seed} at bookshelf power {@code power} into {@code out}. */
    public static void costs(int seed, int power, int[] out) {
        power = Math.min(power, MAX_POWER);
        int bound = power + 1;
        boolean powerOfTwo = (bound & (bound - 1)) == 0;
        long state = Lcg.scramble(seed);
        for (int slot = 0; slot < 3; slot++) {
            // random.nextInt(8): bound is a power of two, one step.
            state = Lcg.next(state);
            int r8 = (int) ((8L * (state >>> 17)) >> 31);
            // random.nextInt(power + 1)
            int r;
            if (powerOfTwo) {
                state = Lcg.next(state);
                r = (int) ((bound * (state >>> 17)) >> 31);
            } else {
                while (true) {
                    state = Lcg.next(state);
                    int bits = (int) (state >>> 17);
                    r = bits % bound;
                    if (bits - r + (bound - 1) >= 0) {
                        break;
                    }
                }
            }
            int j = r8 + 1 + (power >> 1) + r;
            int cost = slot == 0 ? Math.max(j / 3, 1) : slot == 1 ? j * 2 / 3 + 1 : Math.max(j, power * 2);
            out[slot] = cost < slot + 1 ? 0 : cost;
        }
    }

    /** Whether {@code seed} at {@code power} produces exactly these costs. Stops at the first mismatch. */
    public static boolean matches(int seed, int power, int cost0, int cost1, int cost2) {
        power = Math.min(power, MAX_POWER);
        int bound = power + 1;
        boolean powerOfTwo = (bound & (bound - 1)) == 0;
        long state = Lcg.scramble(seed);
        for (int slot = 0; slot < 3; slot++) {
            state = Lcg.next(state);
            int r8 = (int) ((8L * (state >>> 17)) >> 31);
            int r;
            if (powerOfTwo) {
                state = Lcg.next(state);
                r = (int) ((bound * (state >>> 17)) >> 31);
            } else {
                while (true) {
                    state = Lcg.next(state);
                    int bits = (int) (state >>> 17);
                    r = bits % bound;
                    if (bits - r + (bound - 1) >= 0) {
                        break;
                    }
                }
            }
            int j = r8 + 1 + (power >> 1) + r;
            int cost = slot == 0 ? Math.max(j / 3, 1) : slot == 1 ? j * 2 / 3 + 1 : Math.max(j, power * 2);
            if (cost < slot + 1) {
                cost = 0;
            }
            int expected = slot == 0 ? cost0 : slot == 1 ? cost1 : cost2;
            if (cost != expected) {
                return false;
            }
        }
        return true;
    }
}
