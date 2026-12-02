package dev.alex.enchcrack.mixin;

import dev.alex.enchcrack.client.EnchCrackClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Counts drop-key throws: each makes the server spawn one item entity (4 player-RNG steps). */
@Mixin(LocalPlayer.class)
public class LocalPlayerMixin {
    @Inject(method = "drop(Z)Z", at = @At("RETURN"))
    private void enchcrack$onDrop(boolean fullStack, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) {
            EnchCrackClient.onItemThrown();
        }
    }
}
