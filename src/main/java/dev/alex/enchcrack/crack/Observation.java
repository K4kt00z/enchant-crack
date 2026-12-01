package dev.alex.enchcrack.crack;

import dev.alex.enchcrack.sim.Clue;
import dev.alex.enchcrack.sim.SlotResult;
import dev.alex.enchcrack.sim.TableResult;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

/**
 * What the enchanting table showed for one setup: the item, the bookshelf power, and each slot's
 * cost and clue as the server sent them (clue id/level are -1 when no clue is shown).
 */
public record Observation(ItemStack item, int bookshelves, List<Slot> slots) {
    public record Slot(int cost, int clueId, int clueLevel) {
    }

    public Observation {
        item = item.copyWithCount(1);
        slots = List.copyOf(slots);
        if (slots.size() != TableResult.SLOTS) {
            throw new IllegalArgumentException("expected 3 slots");
        }
    }

    public static Observation of(ItemStack item, int bookshelves, int[] costs, int[] clueIds, int[] clueLevels) {
        return new Observation(item, bookshelves, List.of(
                new Slot(costs[0], clueIds[0], clueLevels[0]),
                new Slot(costs[1], clueIds[1], clueLevels[1]),
                new Slot(costs[2], clueIds[2], clueLevels[2])));
    }

    /** What the table would show for a simulated result. */
    public static Observation of(ItemStack item, int bookshelves, TableResult result) {
        int[] costs = new int[3];
        int[] ids = new int[3];
        int[] levels = new int[3];
        for (int i = 0; i < 3; i++) {
            SlotResult slot = result.slot(i);
            Clue clue = slot.clue();
            costs[i] = slot.cost();
            ids[i] = clue == null ? -1 : clue.id();
            levels[i] = clue == null ? -1 : clue.level();
        }
        return of(item, bookshelves, costs, ids, levels);
    }

    public int cost(int slot) {
        return slots.get(slot).cost();
    }

    /** Whether this observation carries information: costs are only all zero for items the table can't enchant. */
    public boolean isInformative() {
        return slots.stream().anyMatch(s -> s.cost() > 0);
    }

    /** Cheap check on the costs alone. */
    public boolean costsMatch(int seed) {
        return FastCosts.matches(seed, bookshelves, cost(0), cost(1), cost(2));
    }

    /** Full check of costs and clues against a simulated table. */
    public boolean matches(TableResult result) {
        for (int i = 0; i < 3; i++) {
            Slot observed = slots.get(i);
            SlotResult simulated = result.slot(i);
            Clue clue = simulated.clue();
            if (observed.cost() != simulated.cost()
                    || observed.clueId() != (clue == null ? -1 : clue.id())
                    || observed.clueLevel() != (clue == null ? -1 : clue.level())) {
                return false;
            }
        }
        return true;
    }

    /** Same item (type and components) and same bookshelf power: such a repeat adds no information. */
    public boolean sameSetup(Observation other) {
        return bookshelves == other.bookshelves && ItemStack.isSameItemSameComponents(item, other.item);
    }

    /** Same setup and same values. */
    public boolean sameAs(Observation other) {
        return sameSetup(other) && slots.equals(other.slots);
    }

    @Override
    public String toString() {
        return BuiltInRegistries.ITEM.getKey(item.getItem()) + " @" + bookshelves + " " + slots;
    }
}
