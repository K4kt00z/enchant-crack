package dev.alex.enchcrack.rng;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import org.junit.jupiter.api.Test;

class LcgTest {
    private static final Random META = new Random(0xE7C4AC4L);

    private static long randomState() {
        return META.nextLong() & Lcg.MASK;
    }

    @Test
    void multiplierInverseIsCorrect() {
        assertEquals(1L, (Lcg.MULTIPLIER * Lcg.MULTIPLIER_INVERSE) & Lcg.MASK);
    }

    @Test
    void scrambleMatchesSetSeedAndUnscrambleInvertsIt() {
        for (int i = 0; i < 1000; i++) {
            long seed = META.nextLong();
            long state = Lcg.scramble(seed);
            // A generator built from the unscrambled state must behave exactly like the original.
            RandomSource a = new LegacyRandomSource(seed);
            RandomSource b = new LegacyRandomSource(Lcg.unscramble(state));
            for (int j = 0; j < 5; j++) {
                assertEquals(a.nextInt(), b.nextInt());
            }
        }
    }

    @Test
    void previousUndoesNext() {
        for (int i = 0; i < 100_000; i++) {
            long s = randomState();
            assertEquals(s, Lcg.previous(Lcg.next(s)));
            assertEquals(s, Lcg.next(Lcg.previous(s)));
        }
        // Edges of the state space.
        for (long s : new long[] {0, 1, Lcg.MASK, Lcg.MASK - 1, 1L << 47}) {
            assertEquals(s, Lcg.previous(Lcg.next(s)));
        }
    }

    @Test
    void outputsMatchVanilla() {
        for (int i = 0; i < 10_000; i++) {
            long seed = META.nextLong();
            RandomSource vanilla = new LegacyRandomSource(seed);
            long state = Lcg.scramble(seed);

            state = Lcg.next(state);
            assertEquals(vanilla.nextInt(), Lcg.nextIntOutput(state));
            state = Lcg.next(state);
            assertEquals(vanilla.nextFloat(), Lcg.nextFloatOutput(state));
            state = Lcg.next(state);
            assertEquals(vanilla.nextBoolean(), Lcg.output(state, 1) != 0);
        }
    }

    @Test
    void skipMatchesSteppingForwardAndBackward() {
        for (int i = 0; i < 200; i++) {
            long start = randomState();
            long forward = start;
            long backward = start;
            for (int n = 0; n <= 300; n++) {
                assertEquals(forward, Lcg.skip(start, n), "forward " + n);
                assertEquals(backward, Lcg.skip(start, -n), "backward " + n);
                forward = Lcg.next(forward);
                backward = Lcg.previous(backward);
            }
        }
    }

    @Test
    void skipComposesAndHasFullPeriod() {
        for (int i = 0; i < 10_000; i++) {
            long s = randomState();
            long a = META.nextLong() % Lcg.PERIOD;
            long b = META.nextLong() % Lcg.PERIOD;
            assertEquals(Lcg.skip(Lcg.skip(s, a), b), Lcg.skip(s, a + b));
            assertEquals(s, Lcg.skip(Lcg.skip(s, a), -a));
            assertEquals(Lcg.Jump.of(a).andThen(Lcg.Jump.of(b)).apply(s), Lcg.skip(s, a + b));
        }
        long s = randomState();
        assertEquals(s, Lcg.skip(s, Lcg.PERIOD));
        assertEquals(Lcg.previous(s), Lcg.skip(s, Lcg.PERIOD - 1));
        assertEquals(Lcg.next(s), Lcg.skip(s, Lcg.PERIOD + 1));
        assertEquals(Lcg.Jump.IDENTITY, Lcg.Jump.of(0));
        assertEquals(Lcg.Jump.ONE, Lcg.Jump.of(1));
    }

    @Test
    void lcgRandomIsIndistinguishableFromLegacyRandomSource() {
        // A random mix of every call vanilla code makes on the player RNG. Bounds just above 2^30
        // trigger nextInt's rejection loop about half the time, so step-count mistakes show up.
        int[] bounds = {1, 2, 3, 5, 7, 8, 10, 16, 50, 100, 1000, (1 << 30) + 1, (1 << 30) + 12345, Integer.MAX_VALUE};
        for (int i = 0; i < 2_000; i++) {
            long seed = META.nextLong();
            RandomSource vanilla = new LegacyRandomSource(seed);
            LcgRandom ours = LcgRandom.fromSeed(seed);
            for (int j = 0; j < 200; j++) {
                switch (META.nextInt(9)) {
                    case 0 -> assertEquals(vanilla.nextInt(), ours.nextInt());
                    case 1 -> {
                        int bound = bounds[META.nextInt(bounds.length)];
                        assertEquals(vanilla.nextInt(bound), ours.nextInt(bound));
                    }
                    case 2 -> assertEquals(vanilla.nextFloat(), ours.nextFloat());
                    case 3 -> assertEquals(vanilla.nextDouble(), ours.nextDouble());
                    case 4 -> assertEquals(vanilla.nextLong(), ours.nextLong());
                    case 5 -> assertEquals(vanilla.nextBoolean(), ours.nextBoolean());
                    case 6 -> assertEquals(vanilla.nextGaussian(), ours.nextGaussian());
                    case 7 -> assertEquals(vanilla.nextInt(-5, 17), ours.nextInt(-5, 17));
                    case 8 -> assertEquals(vanilla.triangle(0.5, 2.0), ours.triangle(0.5, 2.0));
                    default -> throw new AssertionError();
                }
            }
            // Same state afterwards: the next outputs agree.
            for (int j = 0; j < 4; j++) {
                assertEquals(vanilla.nextInt(), ours.nextInt());
            }
        }
    }

    @Test
    void lcgRandomTracksStateAndSteps() {
        long seed = 12345L;
        LcgRandom r = LcgRandom.fromSeed(seed);
        assertEquals(Lcg.scramble(seed), r.state());

        long before = r.state();
        int value = r.nextInt();
        assertEquals(Lcg.next(before), r.state());
        assertEquals(Lcg.nextIntOutput(r.state()), value);
        assertEquals(1, r.steps());

        r.nextDouble();
        r.nextLong();
        assertEquals(5, r.steps());

        // nextInt(bound) with rejection: replay vanilla's loop by hand to count the steps.
        int bound = (1 << 30) + 1;
        for (int i = 0; i < 1000; i++) {
            long s = r.state();
            long expectedSteps = r.steps();
            int expected;
            while (true) {
                s = Lcg.next(s);
                expectedSteps++;
                int bits = Lcg.output(s, 31);
                int v = bits % bound;
                if (bits - v + (bound - 1) >= 0) {
                    expected = v;
                    break;
                }
            }
            assertEquals(expected, r.nextInt(bound));
            assertEquals(s, r.state());
            assertEquals(expectedSteps, r.steps());
        }

        long state = r.state();
        long steps = r.steps();
        r.skip(-37);
        assertEquals(Lcg.skip(state, -37), r.state());
        assertEquals(steps - 37, r.steps());
        r.skip(37);
        assertEquals(state, r.state());

        LcgRandom copy = r.copy();
        assertEquals(r.nextInt(), copy.nextInt());
    }
}
