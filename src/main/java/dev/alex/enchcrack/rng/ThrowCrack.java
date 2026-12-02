package dev.alex.enchcrack.rng;

import com.seedfinding.latticg.reversal.DynamicProgram;
import com.seedfinding.latticg.reversal.calltype.java.JavaCalls;
import java.util.List;
import java.util.stream.LongStream;
import net.minecraft.util.Mth;

/**
 * Recovers the player's RNG state from the velocities of items the player threw.
 *
 * <p>{@code Player#drop(stack, false, ...)} draws four floats per throw: an angle {@code u1} and a
 * radius {@code u2} for a small horizontal kick, and {@code u3 - u4} for a vertical one. The client
 * sees the spawn velocity in {@code ClientboundAddEntityPacket}, truncated to 1/8000. Subtracting
 * the part that depends only on the player's rotation leaves the kick, which bounds {@code u1} and
 * {@code u2}; LattiCG finds the LCG states that satisfy those bounds, and each candidate is then
 * checked by recomputing every velocity exactly.
 */
public final class ThrowCrack {
    /** Steps per throw: four nextFloat calls. */
    public static final int STEPS = 4;
    private static final double QUANTUM = 1.0 / 8000.0;
    private static final float TWO_PI = (float) (Math.PI * 2);
    private static final float DEG = (float) (Math.PI / 180.0);
    /** Below this kick length the angle is too poorly known to use. */
    private static final double MIN_RADIUS_FOR_ANGLE = 4 * QUANTUM;

    /**
     * One throw as the client saw it.
     *
     * @param xRot pitch the server used (the last one the client sent)
     * @param yRot yaw the server used
     * @param qx   spawn velocity x as sent, in 1/8000 units
     */
    public record Observed(float xRot, float yRot, int qx, int qy, int qz) {
    }

    private ThrowCrack() {
    }

    /** The spawn velocity the server computes for one throw (Player#drop with dropAround = false). */
    public static double[] velocity(float xRot, float yRot, float u1, float u2, float u3, float u4) {
        float f8 = Mth.sin(xRot * DEG);
        float f2 = Mth.cos(xRot * DEG);
        float f3 = Mth.sin(yRot * DEG);
        float f4 = Mth.cos(yRot * DEG);
        float f5 = u1 * TWO_PI;
        float f6 = 0.02F * u2;
        return new double[] {
                (double) (-f3 * f2 * 0.3F) + Math.cos(f5) * (double) f6,
                (double) (-f8 * 0.3F + 0.1F + (u3 - u4) * 0.1F),
                (double) (f4 * f2 * 0.3F) + Math.sin(f5) * (double) f6};
    }

    /** ClientboundAddEntityPacket's encoding of one velocity component. */
    public static int quantize(double v) {
        return (int) (Mth.clamp(v, -3.9, 3.9) * 8000.0);
    }

    /** What the client would see for a throw made from {@code state} (the state before its four calls). */
    public static Observed observe(long state, float xRot, float yRot) {
        LcgRandom r = LcgRandom.fromState(state);
        double[] v = velocity(xRot, yRot, r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat());
        return new Observed(xRot, yRot, quantize(v[0]), quantize(v[1]), quantize(v[2]));
    }

    /**
     * States the RNG could have been in right before the first throw, given consecutive throws
     * with nothing else using the RNG in between. Usually exactly one with 8 or more throws.
     */
    public static long[] solve(List<Observed> throwsInOrder, int maxResults) {
        DynamicProgram program = DynamicProgram.create(com.seedfinding.latticg.util.LCG.JAVA);
        for (Observed t : throwsInOrder) {
            float f2 = Mth.cos(t.xRot() * DEG);
            double baseX = (double) (-Mth.sin(t.yRot() * DEG) * f2 * 0.3F);
            double baseZ = (double) (Mth.cos(t.yRot() * DEG) * f2 * 0.3F);
            double[] xs = range(t.qx());
            double[] zs = range(t.qz());
            double x0 = xs[0] - baseX;
            double x1 = xs[1] - baseX;
            double z0 = zs[0] - baseZ;
            double z1 = zs[1] - baseZ;
            double rMax = Math.max(Math.hypot(x0, z0), Math.max(Math.hypot(x0, z1), Math.max(Math.hypot(x1, z0), Math.hypot(x1, z1))));
            double dx = x0 > 0 ? x0 : x1 < 0 ? -x1 : 0;
            double dz = z0 > 0 ? z0 : z1 < 0 ? -z1 : 0;
            double rMin = Math.hypot(dx, dz);

            // u1: the angle, when the kick is long enough and the box doesn't straddle the wrap-around.
            boolean angleAdded = false;
            if (rMin > MIN_RADIUS_FOR_ANGLE) {
                double[] a = {angle(x0, z0), angle(x0, z1), angle(x1, z0), angle(x1, z1)};
                double lo = Math.min(Math.min(a[0], a[1]), Math.min(a[2], a[3]));
                double hi = Math.max(Math.max(a[0], a[1]), Math.max(a[2], a[3]));
                if (hi - lo < Math.PI) {
                    float uLo = (float) Math.max(0, lo / (2 * Math.PI) - 1e-6);
                    float uHi = (float) Math.min(1, hi / (2 * Math.PI) + 1e-6);
                    program.add(JavaCalls.nextFloat().betweenII(uLo, uHi));
                    angleAdded = true;
                }
            }
            if (!angleAdded) {
                program.skip(1);
            }
            // u2: the kick length.
            float rLo = (float) Math.max(0, rMin / 0.02 - 1e-6);
            float rHi = (float) Math.min(1, rMax / 0.02 + 1e-6);
            program.add(JavaCalls.nextFloat().betweenII(rLo, rHi));
            program.skip(2);
        }
        LongStream found = program.reverse();
        return found.limit(maxResults).filter(state -> fits(state, throwsInOrder)).distinct().toArray();
    }

    /** Whether replaying the throws from {@code state} reproduces every observed velocity exactly. */
    public static boolean fits(long state, List<Observed> throwsInOrder) {
        long s = state;
        for (Observed t : throwsInOrder) {
            if (!observe(s, t.xRot(), t.yRot()).equals(t)) {
                return false;
            }
            s = Lcg.skip(s, STEPS);
        }
        return true;
    }

    /** Velocities that encode to {@code q} (truncation toward zero), widened slightly for rounding. */
    private static double[] range(int q) {
        double eps = 1e-9;
        if (q > 0) {
            return new double[] {q * QUANTUM - eps, (q + 1) * QUANTUM + eps};
        }
        if (q < 0) {
            return new double[] {(q - 1) * QUANTUM - eps, q * QUANTUM + eps};
        }
        return new double[] {-QUANTUM - eps, QUANTUM + eps};
    }

    private static double angle(double x, double z) {
        double a = Math.atan2(z, x);
        return a < 0 ? a + 2 * Math.PI : a;
    }
}
