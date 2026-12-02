package dev.alex.enchcrack.mixin;

import dev.alex.enchcrack.client.RngGuard;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stops the local player from starting to sprint while the RNG guard is on. The client then never
 * sends START_SPRINTING, so the server never sprints either. NeoForge has no event for this.
 */
@Mixin(LivingEntity.class)
public class LivingEntityMixin {
    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void enchcrack$onSetSprinting(boolean sprinting, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer && RngGuard.blockSprint(sprinting)) {
            ci.cancel();
        }
    }
}
