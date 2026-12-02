package dev.alex.enchcrack.client;

import dev.alex.enchcrack.config.EnchCrackConfig;
import dev.alex.enchcrack.crack.PlayerRngTracker;
import dev.alex.enchcrack.mixin.AbstractContainerScreenInvoker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ChorusFruitItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.jetbrains.annotations.Nullable;

/**
 * While the player RNG is known, stops the player's own actions that would use it, before the
 * client applies them (so client and server never disagree), and notices world events that may
 * have used it (marking the RNG uncertain). See docs/MECHANICS.md section 5.
 */
public final class RngGuard {
    private static final int MESSAGE_COOLDOWN_TICKS = 20;

    private static boolean bypass;
    private static long lastMessageTick = -1000;
    private static int lastHurtTime;
    private static float lastHealth = -1;

    private RngGuard() {
    }

    public static boolean bypassed() {
        return bypass;
    }

    public static void setBypass(boolean on) {
        bypass = on;
    }

    /** The RNG is being followed and the guard is switched on. */
    private static boolean watching() {
        return EnchCrackConfig.ENABLED.get() && EnchCrackConfig.RNG_GUARD.get() && EnchCrackClient.rng()
                .map(r -> r.state() == PlayerRngTracker.State.CRACKED || r.state() == PlayerRngTracker.State.UNCERTAIN)
                .orElse(false);
    }

    /**
     * Decides about one RNG-using action. Returns true to block it. With the bypass on, the action
     * goes ahead and the RNG becomes uncertain instead.
     */
    private static boolean check(String what) {
        return check(what, false);
    }

    /** @param counted the mod counts this action's RNG use exactly (item throws), so bypassing it is harmless */
    private static boolean check(String what, boolean counted) {
        if (!watching()) {
            return false;
        }
        if (bypass) {
            if (!counted) {
                EnchCrackClient.rng().ifPresent(r -> r.onUnknownUse(what + " while the guard was bypassed"));
            }
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        long now = mc.level == null ? 0 : mc.level.getGameTime();
        if (mc.player != null && now - lastMessageTick >= MESSAGE_COOLDOWN_TICKS) {
            lastMessageTick = now;
            mc.player.displayClientMessage(Component.literal("Blocked: " + what + " would change your RNG. ")
                    .withStyle(ChatFormatting.GOLD)
                    .append(Component.literal("/enchcrack guard bypass").withStyle(ChatFormatting.GRAY)), true);
        }
        return true;
    }

    // ---- hooks ------------------------------------------------------------------------------

    /** Drop key. Throws the mod makes itself (planned or for cracking) are counted, not blocked. */
    public static boolean blockDropKey() {
        return !EnchCrackClient.throwing() && check("dropping items", true);
    }

    /** Starting to sprint (stopping is always allowed). */
    public static boolean blockSprint(boolean sprinting) {
        return sprinting && check("sprinting");
    }

    /** A click in a container screen, before the client applies it. */
    public static boolean blockClick(AbstractContainerMenu menu, int slotId, int button, ClickType type, Player player) {
        boolean outside = slotId == -999 && (type == ClickType.PICKUP || type == ClickType.QUICK_MOVE) && !menu.getCarried().isEmpty();
        @Nullable Slot slot = slotId >= 0 && slotId < menu.slots.size() ? menu.getSlot(slotId) : null;
        if (outside || (type == ClickType.THROW && slot != null && slot.hasItem() && menu.getCarried().isEmpty())) {
            return !EnchCrackClient.throwing() && check("throwing items", true);
        }
        if (menu instanceof AnvilMenu && slotId == 2 && slot != null && slot.hasItem() && !player.getAbilities().instabuild) {
            return check("using the anvil");
        }
        if (menu instanceof InventoryMenu && slot != null && equips(menu, slot, slotId, button, type, player)) {
            return check("equipping armor");
        }
        return false;
    }

    /** Whether this click in the player's inventory would put an equippable item into its slot. */
    private static boolean equips(AbstractContainerMenu menu, Slot slot, int slotId, int button, ClickType type, Player player) {
        boolean armorSlot = slotId >= InventoryMenu.ARMOR_SLOT_START && slotId < InventoryMenu.ARMOR_SLOT_END
                || slotId == InventoryMenu.SHIELD_SLOT;
        if (armorSlot) {
            ItemStack incoming = switch (type) {
                case PICKUP -> menu.getCarried();
                case SWAP -> button == 40 ? player.getOffhandItem() : player.getInventory().getItem(button);
                default -> ItemStack.EMPTY;
            };
            return Equipable.get(incoming) != null;
        }
        // Shift-clicking armor in the inventory moves it straight into its armor slot.
        return type == ClickType.QUICK_MOVE && slot.hasItem() && Equipable.get(slot.getItem()) != null
                && Equipable.get(slot.getItem()).getEquipmentSlot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR;
    }

    /** Right-click with an item: eating, equipping, shooting a crossbow, wind charges. */
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        ItemStack stack = player.getItemInHand(event.getHand());
        String what = null;
        if (stack.has(DataComponents.FOOD) || stack.getItem() instanceof ChorusFruitItem) {
            what = "eating";
        } else if (Equipable.get(stack) != null && Equipable.get(stack).getEquipmentSlot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR) {
            what = "equipping armor";
        } else if (stack.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(stack)) {
            what = "shooting a crossbow";
        } else if (stack.is(Items.WIND_CHARGE)) {
            what = "throwing a wind charge";
        }
        if (what != null && check(what)) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    /** Creative inventory: it drops items itself, so its throws are stopped at the screen. */
    public static void onScreenKey(ScreenEvent.KeyPressed.Pre event) {
        if (event.getScreen() instanceof CreativeModeInventoryScreen screen
                && Minecraft.getInstance().options.keyDrop.matches(event.getKeyCode(), event.getScanCode())
                && screen.getSlotUnderMouse() != null && screen.getSlotUnderMouse().hasItem()
                && !EnchCrackClient.throwing() && check("throwing items")) {
            event.setCanceled(true);
        }
    }

    public static void onScreenClick(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getScreen() instanceof CreativeModeInventoryScreen screen && !screen.getMenu().getCarried().isEmpty()
                && screen.getSlotUnderMouse() == null
                && ((AbstractContainerScreenInvoker) screen).enchcrack$hasClickedOutside(event.getMouseX(), event.getMouseY(),
                        screen.getGuiLeft(), screen.getGuiTop(), event.getButton())
                && check("throwing items")) {
            event.setCanceled(true);
        }
    }

    // ---- world events (not the player's choice) ------------------------------------------------

    /** Once per client tick: things the server does to the player that use its RNG. */
    public static void tick() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        PlayerRngTracker rng = EnchCrackClient.rng().orElse(null);
        boolean hurt = player.hurtTime > lastHurtTime || (lastHealth >= 0 && player.getHealth() < lastHealth);
        lastHurtTime = player.hurtTime;
        lastHealth = player.getHealth();
        if (rng == null || rng.state() != PlayerRngTracker.State.CRACKED || !EnchCrackConfig.ENABLED.get()) {
            return;
        }
        String reason = null;
        if (hurt) {
            reason = "you took damage";
        } else if (player.isInWater() || player.isSwimming()) {
            reason = "you were in water";
        } else if (player.isInLava() || player.isOnFire()) {
            reason = "you were burning";
        } else if (player.getActiveEffects().stream().anyMatch(e -> e.isVisible())) {
            reason = "a potion effect with particles is active";
        } else if (player.onGround() && player.level().getBlockState(player.getOnPos()).is(BlockTags.CRYSTAL_SOUND_BLOCKS)) {
            reason = "you walked on amethyst";
        }
        if (reason != null) {
            rng.onUnknownUse(reason);
        }
    }
}
