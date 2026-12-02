package dev.alex.enchcrack.sim;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentInstance;

/** One enchantment at one level. Unlike vanilla's {@link EnchantmentInstance}, compares by value. */
public record EnchantmentLevel(Holder<Enchantment> enchantment, int level) {
    public static EnchantmentLevel of(EnchantmentInstance instance) {
        return new EnchantmentLevel(instance.enchantment, instance.level);
    }

    public ResourceKey<Enchantment> key() {
        return enchantment.unwrapKey().orElseThrow();
    }

    @Override
    public String toString() {
        return enchantment.unwrapKey().map(k -> k.location().toString()).orElse("?") + " " + level;
    }
}
