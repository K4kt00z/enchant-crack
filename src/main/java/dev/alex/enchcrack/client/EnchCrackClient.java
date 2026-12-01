package dev.alex.enchcrack.client;

import dev.alex.enchcrack.config.EnchCrackConfig;
import dev.alex.enchcrack.crack.SeedCracker;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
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

    private EnchCrackClient() {
    }

    public static void register(IEventBus gameBus) {
        gameBus.addListener(EnchCrackClient::onLoggingIn);
        gameBus.addListener(EnchCrackClient::onLoggingOut);
        gameBus.addListener(EnchCrackClient::onClientTick);
        gameBus.addListener(EnchCrackClient::onRightClickBlock);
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
        WATCHER.reset();
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (cracker != null) {
            cracker.dispose();
            cracker = null;
        }
        WATCHER.reset();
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
