package dev.alex.enchcrack.command;

import dev.alex.enchcrack.plan.Request;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Parses {@code <item> (with|without|exactly) <enchantment> [<level>] ... [--simulate]}.
 * Ids may leave out the {@code minecraft:} namespace.
 */
public final class WantSpec {
    public static final String SIMULATE = "--simulate";

    public record Parsed(Request request, boolean simulate) {
    }

    /** Either a request or a message saying what's wrong. */
    public record Result(Optional<Parsed> parsed, String error) {
        static Result error(String message) {
            return new Result(Optional.empty(), message);
        }
    }

    private WantSpec() {
    }

    public static Result parse(String input, Function<ResourceLocation, Optional<Holder<Enchantment>>> enchantments) {
        List<String> tokens = new ArrayList<>(List.of(input.trim().split("\\s+")));
        boolean simulate = tokens.remove(SIMULATE);
        if (tokens.isEmpty() || tokens.getFirst().isEmpty()) {
            return Result.error("Name an item, e.g. /enchcrack want diamond_sword with sharpness 5");
        }
        ResourceLocation itemId = ResourceLocation.tryParse(tokens.getFirst());
        if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)) {
            return Result.error("Unknown item: " + tokens.getFirst());
        }
        Item item = BuiltInRegistries.ITEM.get(itemId);
        ItemStack stack = new ItemStack(item);
        if (!stack.isEnchantable() || stack.getEnchantmentValue() <= 0) {
            return Result.error("The enchanting table can't enchant " + itemId + ".");
        }
        List<Request.Clause> clauses = new ArrayList<>();
        int i = 1;
        while (i < tokens.size()) {
            Request.Kind kind;
            try {
                kind = Request.Kind.valueOf(tokens.get(i).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return Result.error("Expected with, without or exactly, got: " + tokens.get(i));
            }
            if (++i >= tokens.size()) {
                return Result.error("Name an enchantment after " + kind.name().toLowerCase(Locale.ROOT) + ".");
            }
            ResourceLocation enchId = ResourceLocation.tryParse(tokens.get(i));
            Optional<Holder<Enchantment>> enchantment = enchId == null ? Optional.empty() : enchantments.apply(enchId);
            if (enchantment.isEmpty()) {
                return Result.error("Unknown enchantment: " + tokens.get(i));
            }
            i++;
            int level = 0;
            if (kind != Request.Kind.WITHOUT && i < tokens.size() && tokens.get(i).matches("\\d+")) {
                level = Integer.parseInt(tokens.get(i));
                i++;
            }
            clauses.add(new Request.Clause(kind, enchantment.get(), level));
        }
        if (clauses.isEmpty()) {
            return Result.error("Say what you want, e.g. with sharpness 5.");
        }
        return new Result(Optional.of(new Parsed(new Request(stack, clauses), simulate)), "");
    }
}
