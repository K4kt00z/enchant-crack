package dev.alex.enchcrack.client;

import dev.alex.enchcrack.crack.PlayerRngTracker;
import dev.alex.enchcrack.mixin.LocalPlayerAccessor;
import dev.alex.enchcrack.rng.ThrowCrack;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * Pairs the player's item throws with the item entities the server spawns for them, and uses the
 * spawn velocities: to crack the RNG ({@link #startCrack}) and, while it is cracked, to check
 * every throw against the prediction.
 */
final class ThrowWatcher {
    private static final int MATCH_WINDOW_TICKS = 100;

    /** A throw the client asked for, waiting for its item entity. */
    private record Pending(float xRot, float yRot, long knownStepsBefore, long unknownEvents, @Nullable Long predicted, long tick) {
    }

    private final Deque<Pending> pending = new ArrayDeque<>();
    private final Executor background;
    private final Executor main;
    private final Consumer<String> chat;
    /** The current crack session, if any. */
    @Nullable
    private List<ThrowCrack.Observed> session;
    private int sessionTarget;
    private long sessionFirstSteps;
    private long sessionUnknownEvents;
    private long lastSessionSteps;

    ThrowWatcher(Executor background, Executor main, Consumer<String> chat) {
        this.background = background;
        this.main = main;
        this.chat = chat;
    }

    void reset() {
        pending.clear();
        session = null;
    }

    boolean crackRunning() {
        return session != null;
    }

    /** Collects the next {@code throwCount} throws and cracks the RNG from them. */
    void startCrack(int throwCount) {
        session = new ArrayList<>();
        sessionTarget = throwCount;
    }

    /** Called just before the tracker counts a throw. */
    void onThrow(LocalPlayer player, PlayerRngTracker tracker) {
        LocalPlayerAccessor rotation = (LocalPlayerAccessor) player;
        OptionalLong state = tracker.state() == PlayerRngTracker.State.CRACKED ? tracker.rngState() : OptionalLong.empty();
        pending.addLast(new Pending(rotation.enchcrack$getXRotLast(), rotation.enchcrack$getYRotLast(),
                tracker.knownSteps(), tracker.unknownEvents(), state.isPresent() ? state.getAsLong() : null, player.level().getGameTime()));
    }

    void onEntitySpawned(ClientboundAddEntityPacket packet, LocalPlayer player, PlayerRngTracker tracker) {
        if (packet.getType() != EntityType.ITEM || pending.isEmpty()) {
            return;
        }
        // Player#drop spawns the item at the player's feet x/z, 0.3 below the eyes.
        if (Math.abs(packet.getX() - player.getX()) > 1.5 || Math.abs(packet.getZ() - player.getZ()) > 1.5
                || Math.abs(packet.getY() - (player.getEyeY() - 0.3)) > 1.5) {
            return;
        }
        long now = player.level().getGameTime();
        while (!pending.isEmpty() && now - pending.peekFirst().tick() > MATCH_WINDOW_TICKS) {
            pending.removeFirst(); // never answered (the server refused the drop)
        }
        Pending p = pending.pollFirst();
        if (p == null) {
            return;
        }
        ThrowCrack.Observed observed = new ThrowCrack.Observed(p.xRot(), p.yRot(),
                (int) Math.round(packet.getXa() * 8000), (int) Math.round(packet.getYa() * 8000), (int) Math.round(packet.getZa() * 8000));

        if (p.predicted() != null && !ThrowCrack.observe(p.predicted(), p.xRot(), p.yRot()).equals(observed)
                && tracker.state() == PlayerRngTracker.State.CRACKED) {
            tracker.onUnknownUse("a thrown item flew differently than predicted");
        }
        if (session != null) {
            collect(p, observed, tracker);
        }
    }

    private void collect(Pending p, ThrowCrack.Observed observed, PlayerRngTracker tracker) {
        if (session.isEmpty()) {
            sessionFirstSteps = p.knownStepsBefore();
            sessionUnknownEvents = p.unknownEvents();
        } else if (p.knownStepsBefore() != lastSessionSteps + ThrowCrack.STEPS || p.unknownEvents() != sessionUnknownEvents) {
            chat.accept("Something else used the RNG between throws. Starting the throw crack over.");
            session.clear();
            sessionFirstSteps = p.knownStepsBefore();
            sessionUnknownEvents = p.unknownEvents();
        }
        lastSessionSteps = p.knownStepsBefore();
        session.add(observed);
        if (session.size() < sessionTarget) {
            return;
        }
        List<ThrowCrack.Observed> throwsInOrder = List.copyOf(session);
        long firstSteps = sessionFirstSteps;
        long unknown = sessionUnknownEvents;
        session = null;
        chat.accept("Solving the RNG state from " + throwsInOrder.size() + " throws...");
        background.execute(() -> {
            long[] states;
            try {
                states = ThrowCrack.solve(throwsInOrder, 10_000);
            } catch (RuntimeException e) {
                main.execute(() -> chat.accept("Throw crack failed: " + e));
                return;
            }
            main.execute(() -> {
                if (states.length != 1) {
                    String hint = EnchCrackClient.compat().brandWarning()
                            ? " This server's brand suggests a shared random generator for all entities; if this keeps"
                            + " happening, prediction can't work here."
                            : "";
                    chat.accept(states.length == 0
                            ? "No RNG state fits those throws (something else used the RNG, or you turned while throwing)."
                            + hint + " Try again."
                            : states.length + " RNG states fit those throws; throw a few more with /enchcrack rng throw.");
                    return;
                }
                if (!tracker.adoptState(states[0], firstSteps, unknown)) {
                    chat.accept("Something used the RNG while the throws were being solved. Try again.");
                }
            });
        });
    }
}
