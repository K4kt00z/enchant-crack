package dev.alex.enchcrack.crack;

import dev.alex.enchcrack.sim.VanillaEnchantSim;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import net.minecraft.core.Registry;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Brute-forces the enchantment seed against observations. Stage 1 checks costs only (cheap,
 * {@link FastCosts}) over every seed the {@link KnownBits} allow; stage 2 checks costs and clues
 * with the vanilla-path simulator on the survivors. Large spaces are split across threads.
 *
 * <p>Pure computation: no game state, safe to run off the render thread.
 */
public final class SeedSearch {
    public enum Status {
        /** {@link Result#candidates()} holds every consistent seed. */
        DONE,
        /** More than the allowed number of seeds survived stage 1; more observations are needed. */
        TOO_MANY,
        CANCELLED
    }

    /**
     * @param candidates     every seed consistent with all observations, sorted (only for {@link Status#DONE})
     * @param costSurvivors  seeds that passed the cost check (a lower bound when {@link Status#TOO_MANY})
     */
    public record Result(Status status, int[] candidates, long costSurvivors) {
    }

    public static final int DEFAULT_MAX_COST_SURVIVORS = 4_000_000;
    private static final int CHUNK = 1 << 20;

    private SeedSearch() {
    }

    public static Result search(KnownBits known, List<Observation> observations, Registry<Enchantment> registry,
            int threads, int maxCostSurvivors, SearchProgress progress, BooleanSupplier cancelled) {
        if (observations.isEmpty()) {
            throw new IllegalArgumentException("need at least one observation");
        }
        List<Observation> obs = List.copyOf(observations);
        long total = known.spaceSize();
        progress.addTotal(total);
        int workers = total <= CHUNK ? 1 : Math.max(1, threads);

        // Stage 1: costs.
        AtomicLong nextStart = new AtomicLong();
        AtomicInteger survivors = new AtomicInteger();
        AtomicBoolean tooMany = new AtomicBoolean();
        List<IntArrayList> found = new ArrayList<>();
        List<Runnable> jobs = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            IntArrayList mine = new IntArrayList();
            found.add(mine);
            jobs.add(() -> {
                long start;
                while ((start = nextStart.getAndAdd(CHUNK)) < total) {
                    if (tooMany.get() || cancelled.getAsBoolean()) {
                        return;
                    }
                    long end = Math.min(start + CHUNK, total);
                    for (long index = start; index < end; index++) {
                        int seed = known.seedAt(index);
                        if (costsMatch(seed, obs)) {
                            mine.add(seed);
                            if (survivors.incrementAndGet() > maxCostSurvivors) {
                                tooMany.set(true);
                                return;
                            }
                        }
                    }
                    progress.addDone(end - start);
                }
            });
        }
        runAll(jobs, workers);
        if (cancelled.getAsBoolean()) {
            return new Result(Status.CANCELLED, new int[0], survivors.get());
        }
        if (tooMany.get()) {
            return new Result(Status.TOO_MANY, new int[0], survivors.get());
        }

        // Stage 2: costs and clues.
        IntArrayList all = new IntArrayList(survivors.get());
        found.forEach(all::addAll);
        int[] costSurvivors = all.toIntArray();
        progress.addTotal(costSurvivors.length);
        int[] result = filterFully(costSurvivors, obs, registry, threads, progress, cancelled);
        if (result == null) {
            return new Result(Status.CANCELLED, new int[0], costSurvivors.length);
        }
        return new Result(Status.DONE, result, costSurvivors.length);
    }

    /**
     * Keeps the candidates consistent with every observation (costs and clues). For adding a new
     * observation to an existing candidate list. Returns null if cancelled.
     */
    public static int[] filter(int[] candidates, List<Observation> observations, Registry<Enchantment> registry,
            int threads, SearchProgress progress, BooleanSupplier cancelled) {
        List<Observation> obs = List.copyOf(observations);
        progress.addTotal(candidates.length);
        IntArrayList cheap = new IntArrayList();
        for (int seed : candidates) {
            if (costsMatch(seed, obs)) {
                cheap.add(seed);
            } else {
                progress.addDone(1);
            }
        }
        return filterFully(cheap.toIntArray(), obs, registry, threads, progress, cancelled);
    }

    private static boolean costsMatch(int seed, List<Observation> observations) {
        for (int i = 0, n = observations.size(); i < n; i++) {
            if (!observations.get(i).costsMatch(seed)) {
                return false;
            }
        }
        return true;
    }

    private static boolean fullyMatches(int seed, List<Observation> observations, Registry<Enchantment> registry) {
        for (Observation o : observations) {
            if (!o.costsMatch(seed) || !o.matches(VanillaEnchantSim.simulate(seed, o.item(), o.bookshelves(), registry))) {
                return false;
            }
        }
        return true;
    }

    private static int[] filterFully(int[] seeds, List<Observation> obs, Registry<Enchantment> registry,
            int threads, SearchProgress progress, BooleanSupplier cancelled) {
        int workers = seeds.length < 20_000 ? 1 : Math.max(1, threads);
        AtomicInteger next = new AtomicInteger();
        int chunk = 1024;
        List<IntArrayList> found = new ArrayList<>();
        List<Runnable> jobs = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            IntArrayList mine = new IntArrayList();
            found.add(mine);
            jobs.add(() -> {
                int start;
                while ((start = next.getAndAdd(chunk)) < seeds.length) {
                    if (cancelled.getAsBoolean()) {
                        return;
                    }
                    int end = Math.min(start + chunk, seeds.length);
                    for (int i = start; i < end; i++) {
                        if (fullyMatches(seeds[i], obs, registry)) {
                            mine.add(seeds[i]);
                        }
                    }
                    progress.addDone(end - start);
                }
            });
        }
        runAll(jobs, workers);
        if (cancelled.getAsBoolean()) {
            return null;
        }
        IntArrayList all = new IntArrayList();
        found.forEach(all::addAll);
        int[] result = all.toIntArray();
        Arrays.sort(result);
        return result;
    }

    private static void runAll(List<Runnable> jobs, int workers) {
        if (workers == 1) {
            jobs.getFirst().run();
            return;
        }
        AtomicInteger id = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, "enchcrack-search-" + id.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Runnable job : jobs) {
                futures.add(pool.submit(job));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("seed search interrupted", e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException("seed search failed", e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }
}
