package dev.alex.enchcrack.mixin;

import dev.alex.enchcrack.client.EnchCrackClient;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Notices enchant button clicks (the seed changes after an enchant) and item throws from screens
 * (each makes the server call Player#drop once: 4 player-RNG steps). NeoForge has no events for these.
 */
@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {
    /** Mirrors the throw cases of AbstractContainerMenu#doClick, before the client applies the click. */
    @Inject(method = "handleInventoryMouseClick", at = @At("HEAD"), cancellable = true)
    private void enchcrack$onClick(int containerId, int slotId, int button, ClickType clickType, Player player, CallbackInfo ci) {
        AbstractContainerMenu menu = player.containerMenu;
        if (containerId != menu.containerId) {
            return;
        }
        // Cancelled before the client applies the click and before the packet is sent: no desync.
        if (dev.alex.enchcrack.client.RngGuard.blockClick(menu, slotId, button, clickType, player)) {
            ci.cancel();
            return;
        }
        boolean outside = slotId == -999 && (clickType == ClickType.PICKUP || clickType == ClickType.QUICK_MOVE)
                && (button == 0 || button == 1) && !menu.getCarried().isEmpty();
        boolean thrownFromSlot = false;
        if (clickType == ClickType.THROW && menu.getCarried().isEmpty() && slotId >= 0 && slotId < menu.slots.size()) {
            Slot slot = menu.getSlot(slotId);
            thrownFromSlot = slot.hasItem() && slot.mayPickup(player);
        }
        if (outside || thrownFromSlot) {
            EnchCrackClient.onItemThrown();
        }
    }

    @Inject(method = "handleCreativeModeItemDrop", at = @At("HEAD"))
    private void enchcrack$onCreativeDrop(ItemStack stack, CallbackInfo ci) {
        if (!stack.isEmpty() && ((MultiPlayerGameMode) (Object) this).getPlayerMode().isCreative()) {
            EnchCrackClient.onItemThrown();
        }
    }

    @Inject(method = "handleInventoryButtonClick", at = @At("HEAD"))
    private void enchcrack$onButtonClick(int containerId, int buttonId, CallbackInfo ci) {
        EnchCrackClient.onMenuButtonClick(containerId, buttonId);
    }
}
