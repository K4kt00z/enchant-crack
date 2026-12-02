package dev.alex.enchcrack.crack;

import dev.alex.enchcrack.rng.Lcg;
import dev.alex.enchcrack.rng.RngCrack;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/**
 * Cracks and follows the server-side RNG of the player entity.
 *
 * <p>Cracking: each enchant this session is logged with the RNG steps known to have happened
 * since the previous enchant. Once two enchants in a row have known seeds and nothing unaccounted
 * happened between them, the state is recovered with {@link RngCrack}. After that every known
 * consumer advances the prediction, and each enchant's seed is predicted.
 *
 * <p>Called on the client thread only.
 */
public final class PlayerRngTracker {
    public enum State {
        /** Nothing to work with yet. */
        UNCRACKED,
        /** Collecting enchantment seeds. */
        CRACKING,
        CRACKED,
        /** Was cracked, but something may have used the RNG without being counted. */
        UNCERTAIN
    }

    /** RNG steps of one item throw ({@code Player#drop}: four nextFloat calls). */
    public static final int STEPS_PER_THROW = 4;
    /** RNG steps of one enchant ({@code Player#onEnchantmentPerformed}: one nextInt call). */
    public static final int STEPS_PER_ENCHANT = 1;
    private static final int HISTORY = 8;

    private static final class Enchant {
        @Nullable
        Integer seed;
        /** Known steps between the previous logged enchant and this one. */
        final long stepsBefore;
        /** Nothing uncounted happened between the previous logged enchant and this one. */
        final boolean clean;

        Enchant(long stepsBefore, boolean clean) {
            this.stepsBefore = stepsBefore;
            this.clean = clean;
        }
    }

    private final Consumer<String> messages;
    private final List<Enchant> enchants = new ArrayList<>();
    private long stepsSinceEnchant;
    private boolean cleanSinceEnchant = true;
    private State state = State.UNCRACKED;
    private long rngState;
    private long totalSteps;
    /** Every known step since the session started, cracked or not (a clock for throw cracking). */
    private long knownSteps;
    /** How many times something may have used the RNG uncounted. */
    private long unknownEvents;
    @Nullable
    private String uncertainReason;

    public PlayerRngTracker(Consumer<String> messages) {
        this.messages = messages;
    }

    // ---- events ---------------------------------------------------------------------------

    /** The player entity was replaced (login, death, leaving the End): its RNG is new. */
    public void reset(String reason) {
        boolean wasKnown = state == State.CRACKED || state == State.UNCERTAIN;
        enchants.clear();
        stepsSinceEnchant = 0;
        cleanSinceEnchant = true;
        state = State.UNCRACKED;
        uncertainReason = null;
        if (wasKnown) {
            messages.accept("Player RNG reset (" + reason + "). Enchant twice to crack it again.");
        }
    }

    /**
     * An enchant went through. Returns the seed it should have produced if the RNG is cracked.
     */
    public OptionalLong onEnchant() {
        Enchant e = new Enchant(stepsSinceEnchant, cleanSinceEnchant && !enchants.isEmpty());
        enchants.add(e);
        if (enchants.size() > HISTORY) {
            enchants.removeFirst();
        }
        stepsSinceEnchant = 0;
        cleanSinceEnchant = true;
        knownSteps += STEPS_PER_ENCHANT;
        if (state == State.UNCRACKED) {
            state = State.CRACKING;
        }
        if (state == State.CRACKED || state == State.UNCERTAIN) {
            advance(STEPS_PER_ENCHANT);
            int predicted = Lcg.nextIntOutput(rngState);
            e.seed = predicted;
            return OptionalLong.of(predicted);
        }
        return OptionalLong.empty();
    }

    /** The seed produced by the latest enchant is now known (cracked from the table or sent by the server). */
    public void onSeedKnown(int seed) {
        if (enchants.isEmpty()) {
            return; // drawn before this session: not from this RNG
        }
        Enchant last = enchants.getLast();
        if (last.seed != null) {
            if (last.seed != seed) {
                onPredictionFailed();
                enchants.getLast().seed = seed;
            } else if (state == State.UNCERTAIN) {
                state = State.CRACKED; // the prediction held: re-verified
                uncertainReason = null;
                messages.accept("Player RNG re-verified: the enchantment seed was as predicted.");
            }
            return;
        }
        last.seed = seed;
        tryCrack();
    }

    /** The RNG was used a known number of steps (for example 4 per item thrown). */
    public void onSteps(long steps) {
        stepsSinceEnchant += steps;
        knownSteps += steps;
        if (state == State.CRACKED || state == State.UNCERTAIN) {
            advance(steps);
        }
    }

    /** Something may have used the RNG an unknown number of times. */
    public void onUnknownUse(String reason) {
        cleanSinceEnchant = false;
        unknownEvents++;
        if (state == State.CRACKED) {
            state = State.UNCERTAIN;
            uncertainReason = reason;
            messages.accept("Player RNG uncertain: " + reason + ". The next enchant will check it.");
        }
    }

    /** A predicted enchantment seed was wrong: the prediction is lost. */
    public void onPredictionFailed() {
        unknownEvents++;
        if (state == State.CRACKED || state == State.UNCERTAIN) {
            messages.accept("The enchantment seed was not what the player RNG predicted. Something used the RNG"
                    + " without being counted; enchant twice more to crack it again.");
        }
        boolean hadEnchant = !enchants.isEmpty();
        enchants.clear();
        if (hadEnchant) {
            // The latest enchant still drew a real seed; once it is known it anchors the next pair.
            enchants.add(new Enchant(0, false));
        }
        state = State.CRACKING;
        uncertainReason = null;
    }

    /** Known steps since the session started; increases with every counted RNG use. */
    public long knownSteps() {
        return knownSteps;
    }

    public long unknownEvents() {
        return unknownEvents;
    }

    /**
     * Adopts a state recovered some other way (item throws): {@code state} was the RNG state when
     * {@link #knownSteps()} was {@code atKnownSteps}. Refused if something uncounted happened since.
     */
    public boolean adoptState(long state, long atKnownSteps, long atUnknownEvents) {
        if (atUnknownEvents != unknownEvents) {
            return false;
        }
        rngState = Lcg.skip(state, knownSteps - atKnownSteps);
        totalSteps = 0;
        this.state = State.CRACKED;
        uncertainReason = null;
        messages.accept("Player RNG cracked.");
        return true;
    }

    // ---- state ----------------------------------------------------------------------------

    public State state() {
        return state;
    }

    /** The predicted 48-bit state, when cracked (also while uncertain). */
    public OptionalLong rngState() {
        return state == State.CRACKED || state == State.UNCERTAIN ? OptionalLong.of(rngState) : OptionalLong.empty();
    }

    /** The seed the next enchant would produce, when cracked. */
    public OptionalLong nextSeed() {
        return state == State.CRACKED ? OptionalLong.of(Lcg.nextIntOutput(Lcg.next(rngState))) : OptionalLong.empty();
    }

    @Nullable
    public String uncertainReason() {
        return uncertainReason;
    }

    public String describe() {
        return switch (state) {
            case UNCRACKED -> "not cracked. Use /enchcrack rng throw, or enchant twice";
            case CRACKING -> {
                long known = enchants.stream().filter(e -> e.seed != null).count();
                yield "cracking: " + known + " of the needed 2 enchantment seeds in a row";
            }
            case CRACKED -> String.format("cracked (state 0x%012x, %d steps followed)", rngState, totalSteps);
            case UNCERTAIN -> "uncertain (" + uncertainReason + ")";
        };
    }

    // ---- internals ------------------------------------------------------------------------

    private void advance(long steps) {
        rngState = Lcg.skip(rngState, steps);
        totalSteps += steps;
    }

    private void tryCrack() {
        if (state == State.CRACKED || enchants.size() < 2) {
            return;
        }
        Enchant previous = enchants.get(enchants.size() - 2);
        Enchant last = enchants.getLast();
        if (previous.seed == null || last.seed == null || !last.clean) {
            return;
        }
        long[] states = RngCrack.statesAfter(previous.seed, last.seed, last.stepsBefore);
        if (states.length != 1) {
            messages.accept(states.length == 0
                    ? "Those two enchantment seeds don't fit together; something used the RNG in between. Enchant again."
                    : states.length + " RNG states fit; enchant once more to decide.");
            return;
        }
        if (!cleanSinceEnchant) {
            return; // cracked the past, but the present is unknown; wait for the next pair
        }
        rngState = Lcg.skip(states[0], stepsSinceEnchant);
        totalSteps = 0;
        state = State.CRACKED;
        uncertainReason = null;
        messages.accept("Player RNG cracked.");
    }
}
