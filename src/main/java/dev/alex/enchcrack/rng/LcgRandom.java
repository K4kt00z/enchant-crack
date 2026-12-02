package dev.alex.enchcrack.rng;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.BitRandomSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.MarsagliaPolarGaussian;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;

/**
 * A drop-in replacement for Minecraft's {@link LegacyRandomSource} whose 48-bit state can be read,
 * set, and moved forward or backward. All derived calls ({@code nextInt(bound)}, {@code nextFloat()},
 * {@code nextDouble()}, ...) are vanilla's own {@link BitRandomSource} defaults, so this produces exactly
 * the same values as {@code LegacyRandomSource} for the same state.
 *
 * <p>Not thread-safe. Unlike {@code LegacyRandomSource} it doesn't detect concurrent use.
 */
public final class LcgRandom implements BitRandomSource {
    private long state;
    private long steps;
    private final MarsagliaPolarGaussian gaussian = new MarsagliaPolarGaussian(this);

    private LcgRandom(long state) {
        this.state = state & Lcg.MASK;
    }

    /** Same as {@code new LegacyRandomSource(seed)}. */
    public static LcgRandom fromSeed(long seed) {
        return new LcgRandom(Lcg.scramble(seed));
    }

    /** A generator in the given raw 48-bit state. */
    public static LcgRandom fromState(long state) {
        return new LcgRandom(state);
    }

    public long state() {
        return state;
    }

    /** Sets the raw state and clears the cached Gaussian, like {@link #setSeed}. */
    public void setState(long state) {
        this.state = state & Lcg.MASK;
        gaussian.reset();
    }

    /** Steps taken since creation, including {@link #skip} (negative skips subtract). */
    public long steps() {
        return steps;
    }

    /** Moves {@code n} steps without producing output; negative values move backward. */
    public void skip(long n) {
        state = Lcg.skip(state, n);
        steps += n;
    }

    @Override
    public void setSeed(long seed) {
        state = Lcg.scramble(seed);
        gaussian.reset();
    }

    @Override
    public int next(int bits) {
        state = Lcg.next(state);
        steps++;
        return Lcg.output(state, bits);
    }

    @Override
    public double nextGaussian() {
        return gaussian.nextGaussian();
    }

    @Override
    public RandomSource fork() {
        return fromSeed(nextLong());
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return new LegacyRandomSource.LegacyPositionalRandomFactory(nextLong());
    }

    /** A copy with the same state and step count. A cached second Gaussian value is not copied. */
    public LcgRandom copy() {
        LcgRandom copy = new LcgRandom(state);
        copy.steps = steps;
        return copy;
    }

    @Override
    public String toString() {
        return String.format("LcgRandom[state=0x%012x, steps=%d]", state, steps);
    }
}
