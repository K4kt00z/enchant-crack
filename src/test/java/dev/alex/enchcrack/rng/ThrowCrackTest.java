package dev.alex.enchcrack.rng;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ThrowCrackTest {
    @Test
    void observeReplaysPlayerDrop() {
        // velocity() must use exactly the four floats in order; observe() wires that to the LCG.
        LcgRandom r = LcgRandom.fromState(123456789L);
        float a = r.nextFloat();
        float b = r.nextFloat();
        float c = r.nextFloat();
        float d = r.nextFloat();
        double[] v = ThrowCrack.velocity(10f, 200f, a, b, c, d);
        ThrowCrack.Observed o = ThrowCrack.observe(123456789L, 10f, 200f);
        assertEquals(ThrowCrack.quantize(v[0]), o.qx());
        assertEquals(ThrowCrack.quantize(v[1]), o.qy());
        assertEquals(ThrowCrack.quantize(v[2]), o.qz());
    }

    @Test
    void recoversTheStateFromEightThrows() {
        Random meta = new Random(4);
        int unique = 0;
        int trials = 40;
        long totalMillis = 0;
        for (int t = 0; t < trials; t++) {
            long start = meta.nextLong() & Lcg.MASK;
            float yRot = meta.nextFloat() * 360 - 180;
            float xRot = meta.nextFloat() * 180 - 90;
            List<ThrowCrack.Observed> observed = new ArrayList<>();
            long s = start;
            for (int i = 0; i < 8; i++) {
                observed.add(ThrowCrack.observe(s, xRot, yRot));
                s = Lcg.skip(s, ThrowCrack.STEPS);
            }
            long begin = System.nanoTime();
            long[] states = ThrowCrack.solve(observed, 1000);
            totalMillis += (System.nanoTime() - begin) / 1_000_000;
            assertTrue(contains(states, start), "true state must be found (trial " + t + ", pitch " + xRot + ")");
            if (states.length == 1) {
                unique++;
            }
        }
        System.out.printf("[throw crack] 8 throws: unique in %d of %d trials, %.0f ms average%n", unique, trials, totalMillis / (double) trials);
        assertEquals(trials, unique);
    }

    @Test
    void fitsRejectsAWrongState() {
        long start = 987654321L;
        List<ThrowCrack.Observed> observed = new ArrayList<>();
        long s = start;
        for (int i = 0; i < 3; i++) {
            observed.add(ThrowCrack.observe(s, 0f, 0f));
            s = Lcg.skip(s, 4);
        }
        assertTrue(ThrowCrack.fits(start, observed));
        assertTrue(!ThrowCrack.fits(Lcg.next(start), observed));
        assertArrayEquals(new long[0], new long[0]);
    }

    private static boolean contains(long[] a, long v) {
        for (long x : a) {
            if (x == v) {
                return true;
            }
        }
        return false;
    }
}
