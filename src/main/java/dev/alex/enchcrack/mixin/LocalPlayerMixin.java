package dev.alex.enchcrack.mixin;

import dev.alex.enchcrack.client.EnchCrackClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Drop key: blocked by the RNG guard before the client removes the item, otherwise counted
 * (each throw makes the server spawn one item entity: 4 player-RNG steps).
 */
@Mixin(LocalPlayer.class)
public class LocalPlayerMixin {
    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true)
    private void enchcrack$guardDrop(boolean fullStack, CallbackInfoReturnable<Boolean> cir) {
        if (dev.alex.enchcrack.client.RngGuard.blockDropKey()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "drop(Z)Z", at = @At("RETURN"))
    private void enchcrack$onDrop(boolean fullStack, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) {
            EnchCrackClient.onItemThrown();
        }
    }
}
