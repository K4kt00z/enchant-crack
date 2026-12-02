package dev.alex.enchcrack.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The real oracle: drives vanilla's {@link EnchantmentMenu} in a running server, with real
 * bookshelves around a real enchanting table, and checks that {@link VanillaEnchantSim} predicts
 * exactly what the menu shows and what clicking a slot applies.
 */
@ExtendWith(EphemeralTestServerProvider.class)
class VanillaEnchantSimMenuTest {
    private static final int SEED_DATA_SLOT = 3;
    private static final int SEEDS_PER_CASE = 12;
    private static final int[] BOOKSHELF_COUNTS = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 20, 32};
    private static final int[] EDGE_SEEDS = {0, 1, -1, Integer.MAX_VALUE, Integer.MAX_VALUE - 1, Integer.MIN_VALUE};

    /** One menu observation. */
    private record Observed(int[] costs, int[] clueIds, int[] clueLevels, int clickedSlot, Map<ResourceKey<Enchantment>, Integer> applied) {
    }

    private record Case(int bookshelves, ItemStack item, int seed, Observed observed) {
    }

    @Test
    void simulatorMatchesTheRealMenu(MinecraftServer server) {
        List<Case> cases = server.submit(() -> runMenu(server)).join();
        Registry<Enchantment> registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);

        int clicks = 0;
        int nonEmptyClues = 0;
        for (Case c : cases) {
            String where = "item=" + c.item + " bookshelves=" + c.bookshelves + " seed=" + c.seed;
            // The world setup really reached the menu: vanilla's slot-3 cost is exactly 30 at full
            // power and at most 8 with no bookshelves.
            if (c.item.getEnchantmentValue() > 0 && c.bookshelves >= 15) {
                assertEquals(30, c.observed.costs[2], "menu did not see 15 bookshelves: " + where);
            }
            if (c.item.getEnchantmentValue() > 0 && c.bookshelves == 0) {
                assertTrue(c.observed.costs[2] <= 8, "menu saw bookshelves that aren't there: " + where);
            }
            TableResult sim = VanillaEnchantSim.simulate(c.seed, c.item, c.bookshelves, registry);
            for (int slot = 0; slot < TableResult.SLOTS; slot++) {
                SlotResult s = sim.slot(slot);
                assertEquals(c.observed.costs[slot], s.cost(), "cost slot " + slot + " " + where);
                assertEquals(c.observed.clueIds[slot], s.clue() == null ? -1 : s.clue().id(), "clue id slot " + slot + " " + where);
                assertEquals(c.observed.clueLevels[slot], s.clue() == null ? -1 : s.clue().level(), "clue level slot " + slot + " " + where);
                if (s.clue() != null) {
                    nonEmptyClues++;
                    assertTrue(s.enchantments().contains(new EnchantmentLevel(s.clue().enchantment(), s.clue().level())),
                            "the clue must be one of the slot's enchantments " + where);
                }
            }
            assertEquals(sim.costs()[0], VanillaEnchantSim.costs(c.seed, c.item, c.bookshelves)[0]);
            if (c.observed.clickedSlot >= 0) {
                clicks++;
                List<EnchantmentLevel> predicted = sim.slot(c.observed.clickedSlot).enchantments();
                Map<ResourceKey<Enchantment>, Integer> predictedMap = new HashMap<>();
                predicted.forEach(e -> predictedMap.put(e.key(), e.level()));
                assertEquals(predicted.size(), predictedMap.size(), "no enchantment twice " + where);
                assertEquals(predictedMap, c.observed.applied, "applied enchantments slot " + c.observed.clickedSlot + " " + where);
            }
        }
        System.out.printf("[menu oracle] %d cases, %d clicks, %d clues compared%n", cases.size(), clicks, nonEmptyClues);
        // Guard against a vacuous pass.
        assertTrue(cases.size() > 10_000, "cases: " + cases.size());
        assertTrue(clicks > 5_000, "clicks: " + clicks);
        assertTrue(nonEmptyClues > 10_000, "clues: " + nonEmptyClues);
    }

    @Test
    void itemsTheTableRejectsGiveEmptySlots(MinecraftServer server) {
        Registry<Enchantment> registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        for (ItemStack item : TestItems.notTableEnchantable()) {
            assertEquals(TableResult.EMPTY, VanillaEnchantSim.simulate(1234, item, 15, registry), item.toString());
        }
    }

    /** Runs on the server thread. */
    private static List<Case> runMenu(MinecraftServer server) {
        ServerLevel level = TestLevels.overworld(server);
        BlockPos table = new BlockPos(0, 100, 0);
        for (BlockPos p : BlockPos.betweenClosed(table.offset(-2, 0, -2), table.offset(2, 1, 2))) {
            level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
        }
        level.setBlock(table, Blocks.ENCHANTING_TABLE.defaultBlockState(), 3);

        FakePlayer player = FakePlayerFactory.getMinecraft(level);
        player.getAbilities().instabuild = true; // click slots without XP or lapis

        Random random = new Random(0x0B5E7);
        List<ItemStack> items = TestItems.tableEnchantable();
        List<Case> cases = new ArrayList<>();
        for (int bookshelves : BOOKSHELF_COUNTS) {
            List<BlockPos> offsets = EnchantingTableBlock.BOOKSHELF_OFFSETS;
            for (int i = 0; i < offsets.size(); i++) {
                level.setBlock(table.offset(offsets.get(i)), (i < bookshelves ? Blocks.BOOKSHELF : Blocks.AIR).defaultBlockState(), 3);
            }
            EnchantmentMenu menu = new EnchantmentMenu(0, player.getInventory(), ContainerLevelAccess.create(level, table));
            for (ItemStack item : items) {
                for (int n = 0; n < SEEDS_PER_CASE + EDGE_SEEDS.length; n++) {
                    int seed = n < EDGE_SEEDS.length ? EDGE_SEEDS[n] : random.nextInt();
                    cases.add(new Case(bookshelves, item, seed, observe(menu, player, item, seed, random)));
                }
            }
        }
        return cases;
    }

    private static Observed observe(EnchantmentMenu menu, FakePlayer player, ItemStack item, int seed, Random random) {
        menu.getSlot(0).set(ItemStack.EMPTY);
        menu.setData(SEED_DATA_SLOT, seed);
        menu.getSlot(0).set(item.copy()); // fires slotsChanged
        if (menu.getEnchantmentSeed() != seed) {
            throw new IllegalStateException("seed data slot not applied");
        }
        int[] costs = menu.costs.clone();
        int[] clueIds = menu.enchantClue.clone();
        int[] clueLevels = menu.levelClue.clone();

        // Click one random available slot and record what the item ends up with.
        List<Integer> available = new ArrayList<>();
        for (int slot = 0; slot < TableResult.SLOTS; slot++) {
            if (costs[slot] > 0) {
                available.add(slot);
            }
        }
        int clicked = -1;
        Map<ResourceKey<Enchantment>, Integer> applied = Map.of();
        if (!available.isEmpty()) {
            clicked = available.get(random.nextInt(available.size()));
            if (!menu.clickMenuButton(player, clicked)) {
                throw new IllegalStateException("menu refused click on slot " + clicked);
            }
            applied = new HashMap<>();
            for (Object2IntMap.Entry<Holder<Enchantment>> e : EnchantmentHelper.getEnchantmentsForCrafting(menu.getSlot(0).getItem()).entrySet()) {
                applied.put(e.getKey().unwrapKey().orElseThrow(), e.getIntValue());
            }
        }
        return new Observed(costs, clueIds, clueLevels, clicked, applied);
    }
}
