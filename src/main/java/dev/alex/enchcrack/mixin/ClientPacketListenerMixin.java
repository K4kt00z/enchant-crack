package dev.alex.enchcrack.mixin;

import dev.alex.enchcrack.client.EnchCrackClient;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAwardStatsPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the table watcher when a statistics response has been applied. NeoForge has no event for
 * this packet. TAIL is only reached on the client thread: on the network thread the method
 * throws to re-queue itself before getting there.
 */
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
    @Inject(method = "handleAwardStats", at = @At("TAIL"))
    private void enchcrack$onAwardStats(ClientboundAwardStatsPacket packet, CallbackInfo ci) {
        EnchCrackClient.onStatsReceived();
    }

    /** Spawn velocities of items the player threw (TAIL: client thread only, see above). */
    @Inject(method = "handleAddEntity", at = @At("TAIL"))
    private void enchcrack$onAddEntity(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        EnchCrackClient.onEntitySpawned(packet);
    }
}
