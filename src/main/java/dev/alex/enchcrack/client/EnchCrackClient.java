package dev.alex.enchcrack.client;

import dev.alex.enchcrack.config.EnchCrackConfig;
import dev.alex.enchcrack.crack.PlayerRngTracker;
import dev.alex.enchcrack.crack.SeedCracker;
import dev.alex.enchcrack.crack.ServerCompat;
import dev.alex.enchcrack.plan.Plan;
import dev.alex.enchcrack.plan.Planner;
import dev.alex.enchcrack.plan.Request;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.WinScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;

/** Client-side state for one server connection, and the event and mixin entry points. */
public final class EnchCrackClient {
    private static final ExecutorService BACKGROUND = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "enchcrack-cracker");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final TableWatcher WATCHER = new TableWatcher();
    @Nullable
    private static SeedCracker cracker;
    @Nullable
    private static PlayerRngTracker rng;
    private static ServerCompat compat = new ServerCompat();
    private static final ThrowWatcher THROWS = new ThrowWatcher(BACKGROUND, r -> Minecraft.getInstance().execute(r), EnchCrackClient::chat);
    private static final AutoThrower THROWER = new AutoThrower(EnchCrackClient::chat);
    @Nullable
    private static Plan lastPlan;
    private static AtomicBoolean planning = new AtomicBoolean();

    private EnchCrackClient() {
    }

    public static void register(IEventBus gameBus) {
        gameBus.addListener(EnchCrackClient::onLoggingIn);
        gameBus.addListener(EnchCrackClient::onLoggingOut);
        gameBus.addListener(EnchCrackClient::onClientTick);
        gameBus.addListener(EnchCrackClient::onRightClickBlock);
        gameBus.addListener(EnchCrackClient::onClone);
        gameBus.addListener(EnchCrackClient::onScreenOpening);
        gameBus.addListener(RngGuard::onInteraction);
        gameBus.addListener(RngGuard::onScreenKey);
        gameBus.addListener(RngGuard::onScreenClick);
    }

    /** The player-RNG tracker for the current connection, if connected. */
    public static Optional<PlayerRngTracker> rng() {
        return Optional.ofNullable(rng);
    }

    /** The seed cracker for the current connection, if connected. */
    public static Optional<SeedCracker> cracker() {
        return Optional.ofNullable(cracker);
    }

    private static boolean enabled() {
        return EnchCrackConfig.ENABLED.get();
    }

    private static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (cracker != null) {
            cracker.dispose();
        }
        cracker = new SeedCracker(BACKGROUND, Minecraft.getInstance()::execute, new Sink(),
                Math.max(1, Runtime.getRuntime().availableProcessors() - 1));
        PlayerRngTracker tracker = new PlayerRngTracker(EnchCrackClient::chat);
        rng = tracker;
        ServerCompat serverCompat = new ServerCompat();
        compat = serverCompat;
        cracker.setListener(new SeedCracker.Listener() {
            @Override
            public void seedCracked(int seed, SeedCracker.Source source) {
                tracker.onSeedKnown(seed);
                if (source == SeedCracker.Source.PREDICTED && serverCompat.onPredictionConfirmed()) {
                    chat("The enchantment seed came out as predicted: prediction works on this server.");
                }
            }

            @Override
            public void predictionFailed(int predicted) {
                // Nothing detected since the crack: the miss is the server's doing, not ours.
                boolean clean = tracker.state() == PlayerRngTracker.State.CRACKED;
                tracker.onPredictionFailed();
                if (serverCompat.onPredictionFailed(clean)) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null) {
                        mc.player.displayClientMessage(Component.literal("[EnchCrack] ").withStyle(ChatFormatting.GOLD)
                                .append(Component.literal("The first predicted enchantment seed was wrong although nothing else used"
                                        + " your RNG. This server doesn't behave like vanilla (for example a shared random"
                                        + " generator for all entities), so planning is off until you reconnect.")
                                        .withStyle(ChatFormatting.RED)), false);
                    }
                }
            }
        });
        WATCHER.reset();
        THROWS.reset();
        THROWER.stop();
        lastPlan = null;
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (cracker != null) {
            cracker.dispose();
            cracker = null;
        }
        rng = null;
        WATCHER.reset();
        THROWS.reset();
        THROWER.stop();
        lastPlan = null;
        planning.set(true); // makes a running plan search stop
        planning = new AtomicBoolean();
    }

    /** Respawning after death creates a new server-side player with a new RNG. */
    private static void onClone(ClientPlayerNetworkEvent.Clone event) {
        if (rng != null && event.getOldPlayer().isDeadOrDying()) {
            rng.reset("you died");
        }
    }

    /** Leaving the End shows the credits, then respawns the player as a new entity. */
    private static void onScreenOpening(ScreenEvent.Opening event) {
        if (rng != null && event.getNewScreen() instanceof WinScreen) {
            rng.reset("you left the End");
        }
    }

    /** An enchant went through: predict its seed if the player RNG is cracked. */
    static void onEnchantConfirmed(SeedCracker seedCracker) {
        if (rng != null) {
            rng.onEnchant().ifPresent(seed -> seedCracker.expectSeed((int) seed));
        }
    }

    /** Mixin entry point: the client asked the server to drop one item entity (4 RNG steps). */
    public static void onItemThrown() {
        Minecraft mc = Minecraft.getInstance();
        if (rng != null && enabled() && mc.player != null) {
            THROWS.onThrow(mc.player, rng);
            rng.onSteps(PlayerRngTracker.STEPS_PER_THROW);
        }
    }

    /** Mixin entry point: an entity spawn packet was handled on the client thread. */
    public static void onEntitySpawned(ClientboundAddEntityPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (rng != null && enabled() && mc.player != null) {
            THROWS.onEntitySpawned(packet, mc.player, rng);
        }
    }

    /** Throws {@code count} items from the selected slot and cracks the RNG from their velocities. */
    public static boolean startThrowCrack(int count) {
        if (rng == null || THROWER.running()) {
            return false;
        }
        THROWS.startCrack(count);
        THROWER.start(count, () -> {
        });
        return true;
    }

    public static ServerCompat compat() {
        return compat;
    }

    public static Optional<Plan> lastPlan() {
        return Optional.ofNullable(lastPlan);
    }

    public static boolean throwing() {
        return THROWER.running();
    }

    /** Plans in the background; prints the plan and, unless {@code simulate}, starts throwing. */
    public static void want(Request request, boolean simulate) {
        Minecraft mc = Minecraft.getInstance();
        if (rng == null || cracker == null || mc.getConnection() == null) {
            chat("Not connected to a world.");
            return;
        }
        if (compat.state() == ServerCompat.State.INCOMPATIBLE) {
            chat("Planning is off: prediction failed on this server. Reconnect to try again.");
            return;
        }
        if (rng.state() != PlayerRngTracker.State.CRACKED) {
            chat(rng.state() == PlayerRngTracker.State.UNCERTAIN
                    ? "The player RNG needs re-verifying first (" + rng.uncertainReason() + "): enchant once, or run /enchcrack rng throw."
                    : "Crack the player RNG first: /enchcrack rng throw (or enchant twice).");
            return;
        }
        if (THROWER.running()) {
            chat("Still throwing items for the previous plan.");
            return;
        }
        long state = rng.rngState().getAsLong();
        long stepsAtStart = rng.knownSteps();
        Integer seed = cracker.seed().orElse(null);
        int[] shelves;
        if (EnchCrackConfig.VARY_BOOKSHELVES.get()) {
            shelves = new int[16];
            for (int i = 0; i < 16; i++) {
                shelves[i] = i;
            }
        } else {
            shelves = new int[] {EnchCrackConfig.BOOKSHELF_COUNT.get()};
        }
        int maxThrows = EnchCrackConfig.MAX_THROWS.get();
        var registry = mc.getConnection().registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        AtomicBoolean cancelled = planning;
        PlayerRngTracker tracker = rng;
        chat("Planning...");
        BACKGROUND.execute(() -> {
            Optional<Plan> plan = Planner.plan(request, state, seed, shelves, maxThrows, registry, cancelled::get);
            mc.execute(() -> {
                if (cancelled.get() || tracker != rng) {
                    return;
                }
                if (plan.isEmpty()) {
                    chat("No plan within " + maxThrows + " throws" + (EnchCrackConfig.VARY_BOOKSHELVES.get() ? "" : " at "
                            + shelves[0] + " bookshelves") + ". Ask for less, or allow more throws or other bookshelf counts in the config.");
                    return;
                }
                if (tracker.knownSteps() != stepsAtStart || tracker.state() != PlayerRngTracker.State.CRACKED) {
                    chat("The player RNG moved while planning. Run the command again.");
                    return;
                }
                Plan p = plan.get();
                lastPlan = p;
                chat("Plan for the " + p.item().getHoverName().getString() + ": " + p.result());
                p.steps().forEach(EnchCrackClient::chat);
                if (simulate) {
                    chat("(--simulate: nothing was thrown.)");
                } else if (p.throwCount() > 0) {
                    THROWER.start(p.throwCount(), () -> chat("Done throwing. Now do step " + 2 + "."));
                }
            });
        });
    }

    private static void chat(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal("[EnchCrack] ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(text)), false);
        }
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        if (cracker == null || !enabled()) {
            return;
        }
        cracker.tick();
        WATCHER.tick(cracker);
        Minecraft mc = Minecraft.getInstance();
        if (compat.brand() == null && mc.getConnection() != null && mc.getConnection().serverBrand() != null) {
            compat.onBrand(mc.getConnection().serverBrand()).ifPresent(EnchCrackClient::chat);
        }
        THROWER.tick();
        RngGuard.tick();
    }

    private static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide()) {
            WATCHER.onRightClickBlock(event.getPos(), event.getLevel().getGameTime());
        }
    }

    /** Mixin entry point: a statistics response was handled on the client thread. */
    public static void onStatsReceived() {
        if (cracker != null && enabled()) {
            WATCHER.onBarrierAnswered(cracker);
        }
    }

    /** Mixin entry point: the client is sending a menu button click. */
    public static void onMenuButtonClick(int containerId, int buttonId) {
        if (cracker != null && enabled()) {
            WATCHER.onButtonClick(containerId, buttonId);
        }
    }

    private static final class Sink implements SeedCracker.Sink {
        @Override
        public void message(Component message) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.displayClientMessage(message, false);
            }
        }

        @Override
        public void actionBar(Component message) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.displayClientMessage(message, true);
            }
        }
    }
}
