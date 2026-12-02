package dev.alex.enchcrack.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The screen's own test for "clicked outside the window" (which drops the carried item). */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenInvoker {
    @Invoker("hasClickedOutside")
    boolean enchcrack$hasClickedOutside(double mouseX, double mouseY, int guiLeft, int guiTop, int mouseButton);
}
