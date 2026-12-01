package dev.alex.enchcrack.crack;

/**
 * The low {@code count} bits of the enchantment seed that the client was sent directly.
 * Vanilla servers send 16 (the seed data slot is truncated to a short), NeoForge servers all 32.
 * {@code count == 0} means nothing is trusted and every seed is a candidate.
 */
public record KnownBits(int count, int value) {
    public static final KnownBits NONE = new KnownBits(0, 0);

    public KnownBits {
        if (count < 0 || count > 32) {
            throw new IllegalArgumentException("count must be 0..32, got " + count);
        }
        value &= mask(count);
    }

    /** From the seed data slot of a vanilla server: a sign-extended short. */
    public static KnownBits low16(int slotValue) {
        return new KnownBits(16, slotValue);
    }

    public static KnownBits full(int seed) {
        return new KnownBits(32, seed);
    }

    private static int mask(int count) {
        return count == 32 ? -1 : (1 << count) - 1;
    }

    public int mask() {
        return mask(count);
    }

    /** How many seeds are consistent with these bits. */
    public long spaceSize() {
        return 1L << (32 - count);
    }

    /** The {@code index}-th consistent seed, for {@code index} in {@code [0, spaceSize())}. */
    public int seedAt(long index) {
        return (int) ((index << count) | (value & 0xFFFFFFFFL));
    }

    public boolean admits(int seed) {
        return (seed & mask()) == value;
    }

    /** Whether both describe possibly the same seed (agree on the bits both know). */
    public boolean compatibleWith(KnownBits other) {
        int common = mask(Math.min(count, other.count));
        return (value & common) == (other.value & common);
    }
}
