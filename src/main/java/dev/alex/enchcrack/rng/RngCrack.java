package dev.alex.enchcrack.rng;

import it.unimi.dsi.fastutil.longs.LongArrayList;

/**
 * Recovers the player's 48-bit RNG state from enchantment seeds. Each enchant sets the seed with
 * {@code random.nextInt()}, which is the top 32 bits of the state right after that step; only the
 * low 16 bits are unknown.
 */
public final class RngCrack {
    private RngCrack() {
    }

    /**
     * States consistent with two enchantment seeds.
     *
     * @param first     the seed drawn by one enchant
     * @param second    the seed drawn by a later enchant
     * @param stepsBetween known RNG steps between the two enchants (0 if nothing happened)
     * @return every possible state right after the second enchant's {@code nextInt()}. Almost always
     *         exactly one: a wrong guess survives with probability 2^-32 each.
     */
    public static long[] statesAfter(int first, int second, long stepsBetween) {
        Lcg.Jump jump = Lcg.Jump.of(stepsBetween + 1);
        long high = (first & 0xFFFFFFFFL) << 16;
        LongArrayList found = new LongArrayList(1);
        for (long low = 0; low < 1 << 16; low++) {
            long next = jump.apply(high | low);
            if (Lcg.nextIntOutput(next) == second) {
                found.add(next);
            }
        }
        return found.toLongArray();
    }
}
