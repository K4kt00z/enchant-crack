package dev.alex.enchcrack.client;

import dev.alex.enchcrack.crack.KnownBits;
import dev.alex.enchcrack.crack.Observation;
import dev.alex.enchcrack.crack.SeedCracker;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Watches the open enchanting table and turns what it shows into {@link Observation}s.
 *
 * <p>When the player changes the table's slots, the client shows the new item at once, but the
 * server's new costs and clues arrive one round trip later. Reading in between would pair the new
 * item with stale clues, which can rule out the true seed. So after every change this sends a
 * statistics request: the server answers it on its main thread after it has processed the click,
 * and the client handles packets in order, so when the answer arrives the table data is current.
 * (A ping would not do: the server answers pings straight from the network thread.)
 */
final class TableWatcher {
    private static final ResourceLocation FULL_DATA_CHANNEL = ResourceLocation.fromNamespaceAndPath("neoforge", "advanced_container_set_data");
    private static final int RIGHT_CLICK_WINDOW_TICKS = 100;
    private static final int BARRIER_TIMEOUT_TICKS = 200;
    private static final int ENCHANT_CONFIRM_TICKS = 100;
    private static final int MAX_POWER = 15;

    @Nullable
    private BlockPos lastClicked;
    private long lastClickedTick;
    private int containerId = -1;
    @Nullable
    private BlockPos tablePos;
    private ItemStack lastItem = ItemStack.EMPTY;
    private int lastLapis;
    private int pendingBarriers;
    private long barrierSentTick;
    private boolean dirty;
    private int powerAtChange;
    private long enchantClickTick = -1;
    private boolean warnedNoTable;

    void reset() {
        containerId = -1;
        tablePos = null;
        lastItem = ItemStack.EMPTY;
        lastLapis = 0;
        pendingBarriers = 0;
        dirty = false;
        enchantClickTick = -1;
        warnedNoTable = false;
    }

    void onRightClickBlock(BlockPos pos, long gameTime) {
        lastClicked = pos.immutable();
        lastClickedTick = gameTime;
    }

    void onButtonClick(int clickedContainerId, int buttonId) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof EnchantmentMenu menu && menu.containerId == clickedContainerId
                && buttonId >= 0 && buttonId < 3) {
            enchantClickTick = player.level().getGameTime();
        }
    }

    void tick(SeedCracker cracker) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.getConnection() == null) {
            return;
        }
        if (!(player.containerMenu instanceof EnchantmentMenu menu)) {
            if (containerId != -1) {
                reset();
            }
            return;
        }
        long now = player.level().getGameTime();
        if (menu.containerId != containerId) {
            containerId = menu.containerId;
            tablePos = locateTable(player.level(), player.blockPosition(), now);
            lastItem = ItemStack.EMPTY;
            lastLapis = 0;
            warnedNoTable = false;
            requestSnapshot(mc, now); // reads the seed bits once the menu's initial data is in
        }
        ItemStack item = menu.getSlot(0).getItem();
        int lapis = menu.getSlot(1).getItem().getCount();
        if (!ItemStack.matches(item, lastItem) || lapis != lastLapis) {
            lastItem = item.copy();
            lastLapis = lapis;
            requestSnapshot(mc, now);
        }
        if (pendingBarriers > 0 && now - barrierSentTick > BARRIER_TIMEOUT_TICKS) {
            pendingBarriers = 0;
            requestSnapshot(mc, now);
        }
        if (enchantClickTick >= 0 && now - enchantClickTick > ENCHANT_CONFIRM_TICKS) {
            enchantClickTick = -1; // the server refused the enchant
        }
    }

    /** The server answered a statistics request: everything it sent before is now applied. */
    void onBarrierAnswered(SeedCracker cracker) {
        if (pendingBarriers == 0) {
            return;
        }
        if (--pendingBarriers > 0 || !dirty) {
            return;
        }
        dirty = false;
        snapshot(cracker);
    }

    private void requestSnapshot(Minecraft mc, long now) {
        dirty = true;
        powerAtChange = power(mc.level);
        pendingBarriers++;
        barrierSentTick = now;
        ClientPacketListener connection = mc.getConnection();
        if (connection != null) {
            connection.send(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.REQUEST_STATS));
        }
    }

    private void snapshot(SeedCracker cracker) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientPacketListener connection = mc.getConnection();
        if (player == null || connection == null || !(player.containerMenu instanceof EnchantmentMenu menu) || menu.containerId != containerId) {
            return;
        }
        ItemStack item = menu.getSlot(0).getItem();
        if (enchantClickTick >= 0 && (item.is(Items.ENCHANTED_BOOK) || EnchantmentHelper.hasAnyEnchantments(item))) {
            enchantClickTick = -1;
            cracker.onEnchanted();
            EnchCrackClient.onEnchantConfirmed(cracker);
        }
        int slotValue = menu.getEnchantmentSeed();
        cracker.onSeedBits(connection.hasChannel(FULL_DATA_CHANNEL) ? KnownBits.full(slotValue) : KnownBits.low16(slotValue));

        if (item.isEmpty()) {
            return;
        }
        if (tablePos == null) {
            if (!warnedNoTable) {
                warnedNoTable = true;
                chat(player, "I can't tell which enchanting table this is, so I can't count its bookshelves. Right-click the table directly to open it.");
            }
            return;
        }
        int power = power(player.level());
        if (power != powerAtChange) {
            chat(player, "The bookshelves changed while I was reading the table. Put the item in again.");
            return;
        }
        Observation obs = Observation.of(item, Math.min(power, MAX_POWER), menu.costs, menu.enchantClue, menu.levelClue);
        cracker.addObservation(obs, new SeedCracker.Context(
                connection.registryAccess().registryOrThrow(Registries.ENCHANTMENT),
                inventoryItems(player.getInventory()),
                Math.max(Math.min(power, MAX_POWER), potentialPower(player.level()))));
    }

    @Nullable
    private BlockPos locateTable(Level level, BlockPos playerPos, long now) {
        if (lastClicked != null && now - lastClickedTick <= RIGHT_CLICK_WINDOW_TICKS) {
            return lastClicked;
        }
        // Opened some other way: use the nearest enchanting table in reach.
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(playerPos.offset(-6, -6, -6), playerPos.offset(6, 6, 6))) {
            if (level.getBlockState(p).getBlock() instanceof EnchantingTableBlock) {
                double d = p.distSqr(playerPos);
                if (d < bestDistance) {
                    bestDistance = d;
                    best = p.immutable();
                }
            }
        }
        return best;
    }

    /** Bookshelf power exactly as EnchantmentMenu#slotsChanged computes it, on the client's world. */
    private int power(@Nullable Level level) {
        if (level == null || tablePos == null) {
            return 0;
        }
        float power = 0;
        for (BlockPos offset : EnchantingTableBlock.BOOKSHELF_OFFSETS) {
            if (EnchantingTableBlock.isValidBookShelf(level, tablePos, offset)) {
                BlockPos p = tablePos.offset(offset);
                power += level.getBlockState(p).getEnchantPowerBonus(level, p);
            }
        }
        return (int) power;
    }

    /** Power if every bookshelf around the table were unblocked: what the advisor may ask for. */
    private int potentialPower(Level level) {
        if (tablePos == null) {
            return 0;
        }
        float power = 0;
        for (BlockPos offset : EnchantingTableBlock.BOOKSHELF_OFFSETS) {
            BlockPos p = tablePos.offset(offset);
            BlockState state = level.getBlockState(p);
            power += state.getEnchantPowerBonus(level, p);
        }
        return Math.min(MAX_POWER, (int) power);
    }

    private static List<ItemStack> inventoryItems(Inventory inventory) {
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()) {
                items.add(stack.copyWithCount(1));
            }
        }
        return items;
    }

    private static void chat(LocalPlayer player, String text) {
        player.displayClientMessage(Component.literal("[EnchCrack] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text).withStyle(ChatFormatting.YELLOW)), false);
    }
}
