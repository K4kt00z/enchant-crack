package dev.alex.enchcrack.client;

import dev.alex.enchcrack.config.EnchCrackConfig;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;

/** Throws items one at a time from the selected hotbar slot, like pressing the drop key. */
final class AutoThrower {
    private final Consumer<String> chat;
    private int remaining;
    private int thrown;
    private Runnable onDone = () -> {
    };

    AutoThrower(Consumer<String> chat) {
        this.chat = chat;
    }

    void start(int count, Runnable whenDone) {
        remaining = count;
        thrown = 0;
        onDone = whenDone;
        if (count == 0) {
            whenDone.run();
        }
    }

    void stop() {
        remaining = 0;
    }

    boolean running() {
        return remaining > 0;
    }

    int remaining() {
        return remaining;
    }

    void tick() {
        if (remaining <= 0) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            remaining = 0;
            return;
        }
        int perTick = EnchCrackConfig.THROWS_PER_TICK.get();
        for (int i = 0; i < perTick && remaining > 0; i++) {
            // LocalPlayer#drop goes through the throw-counting mixin, like the real drop key.
            if (!player.drop(false)) {
                chat.accept("Ran out of items to throw in the selected hotbar slot (" + remaining
                        + " left). Select a stack and run the command again.");
                remaining = 0;
                return;
            }
            player.swing(InteractionHand.MAIN_HAND);
            remaining--;
            thrown++;
        }
        if (remaining == 0) {
            chat.accept("Threw " + thrown + " item" + (thrown == 1 ? "" : "s") + ".");
            onDone.run();
        }
    }
}
