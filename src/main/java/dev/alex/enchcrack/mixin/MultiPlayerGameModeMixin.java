package dev.alex.enchcrack.mixin;

import dev.alex.enchcrack.client.EnchCrackClient;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notices enchant button clicks (the seed changes after an enchant). NeoForge has no event for them. */
@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {
    @Inject(method = "handleInventoryButtonClick", at = @At("HEAD"))
    private void enchcrack$onButtonClick(int containerId, int buttonId, CallbackInfo ci) {
        EnchCrackClient.onMenuButtonClick(containerId, buttonId);
    }
}
