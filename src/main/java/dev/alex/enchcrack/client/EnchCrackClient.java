package dev.alex.enchcrack.client;

import dev.alex.enchcrack.config.EnchCrackConfig;
import dev.alex.enchcrack.crack.PlayerRngTracker;
import dev.alex.enchcrack.crack.SeedCracker;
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

    private EnchCrackClient() {
    }

    public static void register(IEventBus gameBus) {
        gameBus.addListener(EnchCrackClient::onLoggingIn);
        gameBus.addListener(EnchCrackClient::onLoggingOut);
        gameBus.addListener(EnchCrackClient::onClientTick);
        gameBus.addListener(EnchCrackClient::onRightClickBlock);
        gameBus.addListener(EnchCrackClient::onClone);
        gameBus.addListener(EnchCrackClient::onScreenOpening);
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
        cracker.setListener(new SeedCracker.Listener() {
            @Override
            public void seedCracked(int seed) {
                tracker.onSeedKnown(seed);
            }

            @Override
            public void predictionFailed(int predicted) {
                tracker.onPredictionFailed();
            }
        });
        WATCHER.reset();
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (cracker != null) {
            cracker.dispose();
            cracker = null;
        }
        rng = null;
        WATCHER.reset();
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
        if (rng != null && enabled()) {
            rng.onSteps(PlayerRngTracker.STEPS_PER_THROW);
        }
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
