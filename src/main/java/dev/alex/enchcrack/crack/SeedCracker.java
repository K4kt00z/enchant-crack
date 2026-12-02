package dev.alex.enchcrack.crack;

import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import org.jetbrains.annotations.Nullable;

/**
 * Cracks the player's enchantment seed from what the enchanting table shows.
 *
 * <p>Feed it the seed bits the server sent ({@link #onSeedBits}) and table observations
 * ({@link #addObservation}). It searches in the background, then tells the player either the seed
 * or what to change next. On NeoForge servers the full seed arrives directly and nothing is
 * searched; observations then only verify it.
 *
 * <p>All public methods must be called on one thread (the client thread). Searches run on
 * {@code background}; their results come back through {@code main}.
 */
public final class SeedCracker {
    public enum State {
        /** No observations to work with yet. */
        WAITING,
        SEARCHING,
        /** Several seeds still fit; waiting for another observation. */
        NARROWING,
        CRACKED,
        /** The server-sent seed doesn't match the table. */
        FAILED
    }

    public enum Source {
        SEARCH,
        SERVER,
        /** Predicted from the cracked player RNG and consistent with the server's seed bits. */
        PREDICTED
    }

    /** Lets the player-RNG tracker follow the seeds. Called on the client thread. */
    public interface Listener {
        /** The current seed is now known. */
        void seedCracked(int seed, Source source);

        /** A predicted seed turned out wrong. */
        void predictionFailed(int predicted);
    }

    public interface Sink {
        void message(Component message);

        void actionBar(Component message);
    }

    /**
     * What the client knew when the observation was made.
     *
     * @param registry       the client's (server-synced) enchantment registry
     * @param inventoryItems items the player carries, for suggesting the next setup
     * @param maxBookshelves the bookshelf power reachable at this table without new bookshelves
     */
    public record Context(Registry<Enchantment> registry, List<ItemStack> inventoryItems, int maxBookshelves) {
    }

    private static final int HISTORY = 16;
    private static final long PROGRESS_AFTER_NANOS = 1_000_000_000L;

    private final Executor background;
    private final Executor main;
    private final Sink sink;
    private Listener listener = new Listener() {
        @Override
        public void seedCracked(int seed, Source source) {
        }

        @Override
        public void predictionFailed(int predicted) {
        }
    };
    @Nullable
    private Integer expected;
    private final int threads;

    @Nullable
    private KnownBits known;
    private boolean fullSearch;
    private boolean enchantPending;
    private int failures;
    private final List<Observation> observations = new ArrayList<>();
    @Nullable
    private int[] candidates;
    private State state = State.WAITING;
    @Nullable
    private Integer seed;
    @Nullable
    private Source source;
    private final List<Integer> previousSeeds = new ArrayList<>();
    @Nullable
    private Job job;
    private int generation;
    private int ticks;

    private static final class Job {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final SearchProgress progress = new SearchProgress();
        final long started = System.nanoTime();
    }

    public SeedCracker(Executor background, Executor main, Sink sink, int threads) {
        this.background = background;
        this.main = main;
        this.sink = sink;
        this.threads = Math.max(1, threads);
    }

    // ---- inputs ---------------------------------------------------------------------------

    /** The seed bits from the menu's seed data slot, read once the server's data has arrived. */
    public void onSeedBits(KnownBits bits) {
        boolean changed = known != null && (enchantPending || known.count() != bits.count() || !known.compatibleWith(bits));
        enchantPending = false;
        if (known != null && !changed) {
            return;
        }
        if (changed) {
            seedChanged();
        }
        known = bits;
        Integer prediction = expected;
        expected = null;
        if (changed && prediction != null) {
            if (bits.admits(prediction)) {
                seed = prediction;
                source = Source.PREDICTED;
                state = State.CRACKED;
                message(Component.literal("Seed (predicted from your RNG): " + seed));
                listener.seedCracked(seed, source);
                return;
            }
            listener.predictionFailed(prediction);
        }
        adoptServerSeed();
    }

    /** The player clicked an enchant button: the seed is about to change. */
    public void onEnchanted() {
        enchantPending = true;
    }

    /** The seed the next enchant should produce, from the cracked player RNG. */
    public void expectSeed(int predicted) {
        expected = predicted;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void addObservation(Observation obs, Context context) {
        if (!obs.isInformative() || known == null) {
            return;
        }
        for (Observation o : observations) {
            if (o.sameAs(obs)) {
                return; // nothing new
            }
            if (o.sameSetup(obs)) {
                // Same item and bookshelves but different numbers: one reading was wrong, or the seed changed.
                message(Component.literal("The table showed something different for the same item and bookshelves. Starting over."));
                clearObservations();
                adoptServerSeed();
                break;
            }
        }
        observations.add(obs);

        if (state == State.CRACKED && seed != null) {
            if (fits(seed, obs, context.registry())) {
                return;
            }
            if (source == Source.SERVER) {
                state = State.FAILED;
                message(Component.literal("The table doesn't match the seed the server sent (" + seed
                        + "). This server may change how enchanting works.").withStyle(ChatFormatting.RED));
                return;
            }
            if (source == Source.PREDICTED) {
                listener.predictionFailed(seed);
            }
            message(Component.literal("The table no longer matches seed " + seed + ". Cracking again."));
            clearObservations();
            observations.add(obs);
        }
        if (state == State.FAILED && source == Source.SERVER) {
            return;
        }
        startSearch(context);
    }

    /** Forget observations and candidates (keeps the seed bits from the server). */
    public void reset() {
        clearObservations();
        failures = 0;
        adoptServerSeed();
    }

    /** Ignore the seed bits the server sends and search all 2^32 seeds. */
    public void setFullSearch(boolean on) {
        fullSearch = on;
        reset();
    }

    public boolean cancel() {
        if (job == null) {
            return false;
        }
        job.cancelled.set(true);
        return true;
    }

    /** Stops any search and ignores its result (on logout). */
    public void dispose() {
        cancelSilently();
        generation++;
    }

    /** Call every client tick: shows progress for long searches. */
    public void tick() {
        ticks++;
        Job j = job;
        if (j != null && ticks % 20 == 0 && System.nanoTime() - j.started > PROGRESS_AFTER_NANOS) {
            sink.actionBar(Component.literal(String.format("Seed search: %d%%", Math.round(j.progress.fraction() * 100)))
                    .withStyle(ChatFormatting.GOLD));
        }
    }

    // ---- state ----------------------------------------------------------------------------

    public State state() {
        return state;
    }

    public Optional<Integer> seed() {
        return state == State.CRACKED ? Optional.ofNullable(seed) : Optional.empty();
    }

    @Nullable
    public Source source() {
        return source;
    }

    @Nullable
    public KnownBits knownBits() {
        return known;
    }

    public boolean fullSearch() {
        return fullSearch;
    }

    public OptionalInt candidateCount() {
        return candidates == null ? OptionalInt.empty() : OptionalInt.of(candidates.length);
    }

    public int observationCount() {
        return observations.size();
    }

    /** Seeds cracked earlier in this session, oldest first (for cracking the player RNG later). */
    public List<Integer> previousSeeds() {
        return List.copyOf(previousSeeds);
    }

    public List<Component> describe() {
        List<Component> lines = new ArrayList<>();
        String status = switch (state) {
            case CRACKED -> "cracked, " + seed + (source == Source.SERVER ? " (sent by the server)"
                    : source == Source.PREDICTED ? " (predicted from your RNG)" : "")
                    + ", matches " + observations.size() + (observations.size() == 1 ? " table reading" : " table readings");
            case SEARCHING -> job == null ? "searching" : String.format("searching (%d%%)", Math.round(job.progress.fraction() * 100));
            case NARROWING -> candidates == null
                    ? "too many candidates, " + observations.size() + " observation(s)"
                    : candidates.length + " candidates from " + observations.size() + " observation(s)";
            case FAILED -> "the table doesn't match the seed the server sent";
            case WAITING -> "no data yet. Open an enchanting table and put in an enchantable item";
        };
        lines.add(line("Enchantment seed", status));
        String bits = known == null ? "unknown yet"
                : fullSearch ? "ignored (full search)"
                : known.count() == 32 ? "all 32 (NeoForge server)"
                : known.count() + " of 32 (vanilla server)";
        lines.add(line("Seed bits sent by the server", bits));
        return lines;
    }

    // ---- internals ------------------------------------------------------------------------

    private void adoptServerSeed() {
        if (known != null && known.count() == 32 && !fullSearch && state != State.CRACKED) {
            seed = known.value();
            source = Source.SERVER;
            state = State.CRACKED;
            message(Component.literal("Seed (sent by the server): " + seed));
            listener.seedCracked(seed, source);
        }
    }

    private void seedChanged() {
        if (state == State.CRACKED && seed != null) {
            previousSeeds.add(seed);
            if (previousSeeds.size() > HISTORY) {
                previousSeeds.removeFirst();
            }
        }
        clearObservations();
        failures = 0;
        boolean fullFromServer = known != null && known.count() == 32 && !fullSearch;
        if (!fullFromServer && expected == null) {
            message(Component.literal("Your enchantment seed changed. Put an item in the table to crack the new one."));
        }
    }

    private void clearObservations() {
        cancelSilently();
        observations.clear();
        candidates = null;
        seed = null;
        source = null;
        state = State.WAITING;
    }

    private void cancelSilently() {
        if (job != null) {
            job.cancelled.set(true);
            job = null; // its result will be ignored
        }
    }

    private void startSearch(Context context) {
        cancelSilently();
        Job j = new Job();
        job = j;
        int gen = ++generation;
        state = State.SEARCHING;
        KnownBits space = fullSearch ? KnownBits.NONE : known;
        int[] previous = candidates;
        List<Observation> obs = List.copyOf(observations);
        Observation last = obs.getLast();
        background.execute(() -> {
            try {
                SeedSearch.Result result;
                if (previous != null) {
                    int[] filtered = SeedSearch.filter(previous, obs, context.registry(), threads, j.progress, j.cancelled::get);
                    result = filtered == null
                            ? new SeedSearch.Result(SeedSearch.Status.CANCELLED, new int[0], 0)
                            : new SeedSearch.Result(SeedSearch.Status.DONE, filtered, filtered.length);
                } else {
                    result = SeedSearch.search(space, obs, context.registry(), threads,
                            SeedSearch.DEFAULT_MAX_COST_SURVIVORS, j.progress, j.cancelled::get);
                }
                Optional<SetupAdvisor.Advice> advice = Optional.empty();
                if (result.status() == SeedSearch.Status.DONE && result.candidates().length > 1 && !j.cancelled.get()) {
                    advice = SetupAdvisor.advise(result.candidates(), context.inventoryItems(), last.item(), last.bookshelves(),
                            context.maxBookshelves(), obs, context.registry(), gen);
                }
                Optional<SetupAdvisor.Advice> finalAdvice = advice;
                main.execute(() -> finish(gen, j, result, finalAdvice));
            } catch (RuntimeException e) {
                main.execute(() -> crashed(gen, e));
            }
        });
    }

    private void finish(int gen, Job j, SeedSearch.Result result, Optional<SetupAdvisor.Advice> advice) {
        if (gen != generation || job != j) {
            return; // superseded by a newer search or a reset
        }
        job = null;
        switch (result.status()) {
            case CANCELLED -> {
                state = observations.isEmpty() ? State.WAITING : State.NARROWING;
                message(Component.literal("Seed search cancelled."));
            }
            case TOO_MANY -> {
                candidates = null;
                state = State.NARROWING;
                message(Component.literal("Too many seeds still fit. Next: change the bookshelf count, then put the item back in."));
            }
            case DONE -> {
                candidates = result.candidates();
                if (candidates.length == 0) {
                    noMatch();
                } else if (candidates.length == 1) {
                    failures = 0;
                    seed = candidates[0];
                    source = Source.SEARCH;
                    state = State.CRACKED;
                    message(Component.literal("Seed cracked: " + seed).withStyle(ChatFormatting.GREEN));
                    listener.seedCracked(seed, source);
                } else {
                    // Not a reason to forget failures: with fake seed bits, wrong seeds can fit early observations.
                    state = State.NARROWING;
                    message(Component.literal(candidates.length + " seed candidates left. " + nextStep(advice)));
                }
            }
        }
    }

    private void crashed(int gen, RuntimeException e) {
        if (gen != generation) {
            return;
        }
        job = null;
        state = observations.isEmpty() ? State.WAITING : State.NARROWING;
        message(Component.literal("Seed search failed: " + e).withStyle(ChatFormatting.RED));
    }

    private void noMatch() {
        failures++;
        clearObservations();
        if (!fullSearch && known != null && known.count() < 32 && failures >= 2) {
            fullSearch = true;
            failures = 0;
            message(Component.literal("Twice now, no seed with the bits this server sends fit the table. The server may be"
                    + " hiding the real seed, so I'll search all 4 billion seeds instead. That needs about three setups with"
                    + " different bookshelf counts and takes a few seconds each. Put an item in again.").withStyle(ChatFormatting.YELLOW));
        } else {
            message(Component.literal("No seed fits what the table showed. Starting over: put an item in again.")
                    .withStyle(ChatFormatting.YELLOW));
        }
    }

    private static String nextStep(Optional<SetupAdvisor.Advice> advice) {
        if (advice.isEmpty()) {
            return "Next: put in a different item or change the bookshelf count.";
        }
        SetupAdvisor.Advice a = advice.get();
        String item = a.item().getHoverName().getString();
        if (a.changesBookshelves()) {
            return "Next: set the bookshelves to " + a.bookshelves() + ", then put "
                    + (a.changesItem() ? "in the " + item : "the " + item + " back in") + ".";
        }
        return "Next: put in the " + item + ".";
    }

    private static boolean fits(int seed, Observation obs, Registry<Enchantment> registry) {
        return obs.costsMatch(seed) && obs.matches(VanillaEnchantSim.simulate(seed, obs.item(), obs.bookshelves(), registry));
    }

    private void message(Component text) {
        MutableComponent prefix = Component.literal("[EnchCrack] ").withStyle(ChatFormatting.GOLD);
        sink.message(prefix.append(text));
    }

    private static Component line(String label, String value) {
        return Component.literal(label + ": ").withStyle(ChatFormatting.GRAY).append(Component.literal(value).withStyle(ChatFormatting.WHITE));
    }
}
