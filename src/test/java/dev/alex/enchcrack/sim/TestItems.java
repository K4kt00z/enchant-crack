package dev.alex.enchcrack.sim;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Item stacks for simulator tests. */
final class TestItems {
    private TestItems() {
    }

    /** Every item an enchanting table accepts (including ones with enchantability 0, like shears). */
    static List<ItemStack> tableEnchantable() {
        List<ItemStack> stacks = new ArrayList<>();
        BuiltInRegistries.ITEM.stream()
                .map(ItemStack::new)
                .filter(ItemStack::isEnchantable)
                .forEach(stacks::add);
        if (stacks.stream().noneMatch(s -> s.is(Items.BOOK))) {
            throw new IllegalStateException("books should be table-enchantable");
        }
        return stacks;
    }

    /** Items the table rejects: the simulator must report all slots empty. */
    static List<ItemStack> notTableEnchantable() {
        return List.of(
                ItemStack.EMPTY,
                new ItemStack(Items.STONE),
                new ItemStack(Items.BOOK, 2),
                new ItemStack(Items.ENCHANTED_BOOK),
                new ItemStack(Items.DIAMOND));
    }
}
