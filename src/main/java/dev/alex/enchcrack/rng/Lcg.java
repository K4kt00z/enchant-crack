package dev.alex.enchcrack.rng;

/**
 * Arithmetic for the 48-bit linear congruential generator behind {@code java.util.Random} and
 * Minecraft's {@code LegacyRandomSource}:
 * <pre>state' = (state * 0x5DEECE66D + 0xB) mod 2^48</pre>
 * One <em>step</em> is one call of {@code next(bits)}. {@code nextInt()}, {@code nextFloat()},
 * {@code nextBoolean()} and {@code nextInt(powerOfTwo)} take one step each; {@code nextLong()} and
 * {@code nextDouble()} take two; {@code nextInt(n)} for other {@code n} takes one or more
 * (see docs/MECHANICS.md section 4).
 *
 * <p>All methods are pure functions on {@code long} states in {@code [0, 2^48)}.
 */
public final class Lcg {
    public static final long MULTIPLIER = 0x5DEECE66DL;
    public static final long ADDEND = 0xBL;
    public static final long MASK = (1L << 48) - 1;
    /** {@code MULTIPLIER^-1 mod 2^48}. */
    public static final long MULTIPLIER_INVERSE = 0xDFE05BCB1365L;
    /** The generator has full period: every state recurs after exactly 2^48 steps. */
    public static final long PERIOD = 1L << 48;

    private Lcg() {
    }

    /** The state {@code setSeed(seed)} produces. */
    public static long scramble(long seed) {
        return (seed ^ MULTIPLIER) & MASK;
    }

    /** The seed to pass to {@code setSeed} so the generator ends up in {@code state}. */
    public static long unscramble(long state) {
        return (state & MASK) ^ MULTIPLIER;
    }

    /** One step forward. */
    public static long next(long state) {
        return (state * MULTIPLIER + ADDEND) & MASK;
    }

    /** One step backward: {@code previous(next(s)) == s}. */
    public static long previous(long state) {
        return ((state - ADDEND) * MULTIPLIER_INVERSE) & MASK;
    }

    /**
     * The value {@code next(bits)} returns when it moves the generator <em>into</em> {@code state}.
     */
    public static int output(long state, int bits) {
        return (int) (state >>> (48 - bits));
    }

    /** The value of {@code nextInt()} that moved the generator into {@code state}. */
    public static int nextIntOutput(long state) {
        return output(state, 32);
    }

    /** The value of {@code nextFloat()} that moved the generator into {@code state}. */
    public static float nextFloatOutput(long state) {
        // Same expression as BitRandomSource#nextFloat.
        return (float) output(state, 24) * 5.9604645E-8F;
    }

    /** Moves {@code steps} steps; negative values move backward. O(log steps). */
    public static long skip(long state, long steps) {
        return Jump.of(steps).apply(state);
    }

    /**
     * A precomputed jump of a fixed number of steps, as the affine map
     * {@code state -> multiplier * state + addend (mod 2^48)}. Jumps compose, so a planner can
     * advance by "one item throw" (4 steps) repeatedly without recomputing.
     */
    public record Jump(long multiplier, long addend) {
        public static final Jump IDENTITY = new Jump(1, 0);
        public static final Jump ONE = new Jump(MULTIPLIER, ADDEND);

        /** The jump of {@code steps} steps; negative values jump backward (the period is 2^48). */
        public static Jump of(long steps) {
            long n = steps & MASK; // two's complement: -k becomes 2^48 - k, which is the same as -k mod 2^48
            long a = 1;
            long c = 0;
            long stepA = MULTIPLIER;
            long stepC = ADDEND;
            while (n != 0) {
                if ((n & 1) != 0) {
                    // Powers of one affine map commute, so composition order doesn't matter.
                    a = (stepA * a) & MASK;
                    c = (stepA * c + stepC) & MASK;
                }
                stepC = ((stepA + 1) * stepC) & MASK;
                stepA = (stepA * stepA) & MASK;
                n >>>= 1;
            }
            return new Jump(a, c);
        }

        public long apply(long state) {
            return (multiplier * state + addend) & MASK;
        }

        /** This jump followed by {@code then}. */
        public Jump andThen(Jump then) {
            return new Jump((then.multiplier * multiplier) & MASK, (then.multiplier * addend + then.addend) & MASK);
        }
    }
}
