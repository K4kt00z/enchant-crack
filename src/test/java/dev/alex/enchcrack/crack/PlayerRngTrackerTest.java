package dev.alex.enchcrack.crack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.alex.enchcrack.rng.LcgRandom;
import dev.alex.enchcrack.rng.RngCrack;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The tracker against a simulated server-side player RNG ({@link LcgRandom} behaves exactly like
 * the game's LegacyRandomSource): enchants draw nextInt(), throws use four nextFloat().
 */
class PlayerRngTrackerTest {
    private final List<String> messages = new ArrayList<>();

    /** The server's player: what really happens to the RNG. */
    private static final class ServerPlayer {
        final LcgRandom random;

        ServerPlayer(long seed) {
            random = LcgRandom.fromSeed(seed);
        }

        int enchant() {
            return random.nextInt();
        }

        void throwItem() {
            for (int i = 0; i < 4; i++) {
                random.nextFloat();
            }
        }
    }

    @Test
    void twoSeedsGiveExactlyOneState() {
        Random meta = new Random(1);
        for (int t = 0; t < 2_000; t++) {
            LcgRandom r = LcgRandom.fromSeed(meta.nextLong());
            int first = r.nextInt();
            int gap = meta.nextInt(4) * 4; // some item throws in between
            r.skip(gap);
            int second = r.nextInt();
            assertArrayEquals(new long[] {r.state()}, RngCrack.statesAfter(first, second, gap));
        }
    }

    @Test
    void cracksAfterTwoEnchantsAndFollowsThrows() {
        Random meta = new Random(2);
        for (int t = 0; t < 200; t++) {
            messages.clear();
            ServerPlayer server = new ServerPlayer(meta.nextLong());
            PlayerRngTracker tracker = new PlayerRngTracker(messages::add);
            assertEquals(PlayerRngTracker.State.UNCRACKED, tracker.state());

            // Some RNG use before the first enchant doesn't matter.
            server.random.skip(meta.nextInt(100));
            tracker.onEnchant();
            tracker.onSeedKnown(server.enchant());
            assertEquals(PlayerRngTracker.State.CRACKING, tracker.state());

            int throwsBetween = meta.nextInt(3);
            for (int i = 0; i < throwsBetween; i++) {
                server.throwItem();
                tracker.onSteps(PlayerRngTracker.STEPS_PER_THROW);
            }
            tracker.onEnchant();
            int second = server.enchant();
            int throwsAfter = meta.nextInt(3);
            for (int i = 0; i < throwsAfter; i++) {
                server.throwItem();
                tracker.onSteps(PlayerRngTracker.STEPS_PER_THROW);
            }
            // The table/server reveals the second seed only later, after more throws.
            tracker.onSeedKnown(second);
            assertEquals(PlayerRngTracker.State.CRACKED, tracker.state(), messages.toString());
            assertEquals(OptionalLong.of(server.random.state()), tracker.rngState());

            // From now on, seeds are predicted.
            for (int k = 0; k < 5; k++) {
                for (int i = 0; i < meta.nextInt(4); i++) {
                    server.throwItem();
                    tracker.onSteps(PlayerRngTracker.STEPS_PER_THROW);
                }
                OptionalLong predicted = tracker.onEnchant();
                int actual = server.enchant();
                assertEquals(OptionalLong.of(actual), predicted);
                tracker.onSeedKnown(actual);
                assertEquals(PlayerRngTracker.State.CRACKED, tracker.state());
            }
        }
    }

    @Test
    void unknownUseBetweenEnchantsPreventsAWrongCrack() {
        ServerPlayer server = new ServerPlayer(77);
        PlayerRngTracker tracker = new PlayerRngTracker(messages::add);
        tracker.onEnchant();
        tracker.onSeedKnown(server.enchant());
        server.random.nextFloat(); // e.g. the player got hurt
        tracker.onUnknownUse("took damage");
        tracker.onEnchant();
        tracker.onSeedKnown(server.enchant());
        assertEquals(PlayerRngTracker.State.CRACKING, tracker.state(), "must not crack across an unknown gap");
        // The next clean pair cracks it.
        tracker.onEnchant();
        tracker.onSeedKnown(server.enchant());
        assertEquals(PlayerRngTracker.State.CRACKED, tracker.state());
        assertEquals(OptionalLong.of(server.random.state()), tracker.rngState());
    }

    @Test
    void uncountedUseIsCaughtByTheNextPrediction() {
        ServerPlayer server = new ServerPlayer(5);
        PlayerRngTracker tracker = new PlayerRngTracker(messages::add);
        for (int i = 0; i < 2; i++) {
            tracker.onEnchant();
            tracker.onSeedKnown(server.enchant());
        }
        assertEquals(PlayerRngTracker.State.CRACKED, tracker.state());

        server.throwItem(); // the mod didn't see this one
        OptionalLong predicted = tracker.onEnchant();
        int actual = server.enchant();
        assertTrue(predicted.getAsLong() != actual);
        tracker.onSeedKnown(actual); // the table shows the real seed
        assertEquals(PlayerRngTracker.State.CRACKING, tracker.state());
        assertTrue(messages.getLast().contains("not what the player RNG predicted"), messages.toString());

        // The real seed anchors a new crack: one more enchant is enough.
        tracker.onEnchant();
        tracker.onSeedKnown(server.enchant());
        assertEquals(PlayerRngTracker.State.CRACKED, tracker.state());
        assertEquals(OptionalLong.of(server.random.state()), tracker.rngState());
    }

    @Test
    void uncertainIsReVerifiedByACorrectPrediction() {
        ServerPlayer server = new ServerPlayer(9);
        PlayerRngTracker tracker = new PlayerRngTracker(messages::add);
        for (int i = 0; i < 2; i++) {
            tracker.onEnchant();
            tracker.onSeedKnown(server.enchant());
        }
        tracker.onUnknownUse("something happened"); // but it didn't actually use the RNG
        assertEquals(PlayerRngTracker.State.UNCERTAIN, tracker.state());
        OptionalLong predicted = tracker.onEnchant();
        int actual = server.enchant();
        assertEquals(OptionalLong.of(actual), predicted);
        tracker.onSeedKnown(actual);
        assertEquals(PlayerRngTracker.State.CRACKED, tracker.state());
    }

    @Test
    void seedsFromBeforeTheSessionAreIgnoredAndResetForgets() {
        ServerPlayer server = new ServerPlayer(3);
        PlayerRngTracker tracker = new PlayerRngTracker(messages::add);
        tracker.onSeedKnown(12345); // the seed the player logged in with
        assertEquals(PlayerRngTracker.State.UNCRACKED, tracker.state());
        for (int i = 0; i < 2; i++) {
            tracker.onEnchant();
            tracker.onSeedKnown(server.enchant());
        }
        assertEquals(PlayerRngTracker.State.CRACKED, tracker.state());
        tracker.reset("died");
        assertEquals(PlayerRngTracker.State.UNCRACKED, tracker.state());
        assertTrue(tracker.rngState().isEmpty());
    }
}
