package dev.alex.enchcrack.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.IdMap;
import net.minecraft.core.Registry;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.level.levelgen.LegacyRandomSource;

/**
 * The enchanting table, computed by calling vanilla's own helpers with a seeded RNG.
 *
 * <p>This mirrors {@code EnchantmentMenu#slotsChanged} and {@code EnchantmentMenu#getEnchantmentList}
 * (Minecraft 1.21.1, NeoForge 21.1.268) step for step, but needs no level, player or menu: only the
 * seed, the item, the bookshelf power and the enchantment registry. It is the reference
 * implementation that faster code is tested against, and it is itself tested against the real menu.
 *
 * <p>The one thing it leaves out is NeoForge's {@code EnchantmentLevelSetEvent}, which server-side
 * mods can use to change costs. It has no listeners in vanilla or on this client.
 *
 * <p>Thread-safe: every call uses its own RNG and touches no shared mutable state.
 */
public final class VanillaEnchantSim {
    private VanillaEnchantSim() {
    }

    /**
     * Everything the table shows and does for one setup.
     *
     * @param seed        the player's enchantment seed
     * @param item        the item in the table (not modified)
     * @param bookshelves bookshelf power; vanilla clamps it to 15
     * @param registry    the enchantment registry, with tags bound (the client's synced registry in game)
     */
    public static TableResult simulate(int seed, ItemStack item, int bookshelves, Registry<Enchantment> registry) {
        checkBookshelves(bookshelves);
        if (item.isEmpty() || !item.isEnchantable()) {
            return TableResult.EMPTY;
        }
        RandomSource random = new LegacyRandomSource(0L);
        int[] costs = costs(random, seed, item, bookshelves);

        IdMap<Holder<Enchantment>> ids = registry.asHolderIdMap();
        List<SlotResult> slots = new ArrayList<>(TableResult.SLOTS);
        for (int slot = 0; slot < TableResult.SLOTS; slot++) {
            if (costs[slot] <= 0) {
                slots.add(SlotResult.EMPTY);
                continue;
            }
            List<EnchantmentInstance> list = enchantmentList(random, registry, item, seed, slot, costs[slot]);
            Clue clue = null;
            if (!list.isEmpty()) {
                // Continues the RNG right after getEnchantmentList, as slotsChanged does.
                EnchantmentInstance pick = list.get(random.nextInt(list.size()));
                clue = new Clue(pick.enchantment, ids.getId(pick.enchantment), pick.level);
            }
            slots.add(new SlotResult(costs[slot], clue, list.stream().map(EnchantmentLevel::of).toList()));
        }
        return new TableResult(slots);
    }

    /**
     * Only the three costs: cheap, and needs no registry. All zero when the item can't be
     * enchanted at a table.
     */
    public static int[] costs(int seed, ItemStack item, int bookshelves) {
        checkBookshelves(bookshelves);
        if (item.isEmpty() || !item.isEnchantable()) {
            return new int[TableResult.SLOTS];
        }
        return costs(new LegacyRandomSource(0L), seed, item, bookshelves);
    }

    /**
     * What clicking {@code slot} applies for a given cost. Mirrors
     * {@code EnchantmentMenu#getEnchantmentList}, including the random removal for books.
     */
    public static List<EnchantmentLevel> enchantments(int seed, ItemStack item, int slot, int cost, Registry<Enchantment> registry) {
        return enchantmentList(new LegacyRandomSource(0L), registry, item, seed, slot, cost).stream()
                .map(EnchantmentLevel::of)
                .toList();
    }

    private static int[] costs(RandomSource random, int seed, ItemStack item, int bookshelves) {
        int[] costs = new int[TableResult.SLOTS];
        random.setSeed((long) seed);
        for (int slot = 0; slot < TableResult.SLOTS; slot++) {
            costs[slot] = EnchantmentHelper.getEnchantmentCost(random, slot, bookshelves, item);
            if (costs[slot] < slot + 1) {
                costs[slot] = 0;
            }
        }
        return costs;
    }

    private static List<EnchantmentInstance> enchantmentList(
            RandomSource random, Registry<Enchantment> registry, ItemStack item, int seed, int slot, int cost) {
        // int addition first, then widening: wraps around at Integer.MAX_VALUE exactly like the menu.
        random.setSeed((long) (seed + slot));
        Optional<HolderSet.Named<Enchantment>> tag = registry.getTag(EnchantmentTags.IN_ENCHANTING_TABLE);
        if (tag.isEmpty()) {
            return List.of();
        }
        List<EnchantmentInstance> list = EnchantmentHelper.selectEnchantment(random, item, cost, tag.get().stream());
        if (item.is(Items.BOOK) && list.size() > 1) {
            list.remove(random.nextInt(list.size()));
        }
        return list;
    }

    private static void checkBookshelves(int bookshelves) {
        if (bookshelves < 0) {
            throw new IllegalArgumentException("bookshelves must be >= 0, got " + bookshelves);
        }
    }
}
