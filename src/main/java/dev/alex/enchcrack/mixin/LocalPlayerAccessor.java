package dev.alex.enchcrack.mixin;

import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The rotation the client last sent: what the server uses when it computes a thrown item's velocity. */
@Mixin(LocalPlayer.class)
public interface LocalPlayerAccessor {
    @Accessor("yRotLast")
    float enchcrack$getYRotLast();

    @Accessor("xRotLast")
    float enchcrack$getXRotLast();
}
