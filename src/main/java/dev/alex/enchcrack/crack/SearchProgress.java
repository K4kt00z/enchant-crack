package dev.alex.enchcrack.crack;

import java.util.concurrent.atomic.AtomicLong;

/** Progress of a running search, written by search threads and polled by the UI. */
public final class SearchProgress {
    private final AtomicLong done = new AtomicLong();
    private volatile long total;

    public long done() {
        return done.get();
    }

    public long total() {
        return total;
    }

    /** Fraction in [0, 1]. */
    public double fraction() {
        long t = total;
        return t <= 0 ? 0 : Math.min(1.0, done.get() / (double) t);
    }

    void addTotal(long amount) {
        total += amount; // only the orchestrating thread changes the total
    }

    void addDone(long amount) {
        done.addAndGet(amount);
    }
}
