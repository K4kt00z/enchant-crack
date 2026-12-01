package dev.alex.enchcrack.sim;

import java.util.List;

/** The three slots of the enchanting table for one seed, item and bookshelf count. */
public record TableResult(List<SlotResult> slots) {
    public static final int SLOTS = 3;
    public static final TableResult EMPTY = new TableResult(List.of(SlotResult.EMPTY, SlotResult.EMPTY, SlotResult.EMPTY));

    public TableResult {
        if (slots.size() != SLOTS) {
            throw new IllegalArgumentException("expected " + SLOTS + " slots, got " + slots.size());
        }
        slots = List.copyOf(slots);
    }

    public SlotResult slot(int index) {
        return slots.get(index);
    }

    public int[] costs() {
        return new int[] {slots.get(0).cost(), slots.get(1).cost(), slots.get(2).cost()};
    }
}
