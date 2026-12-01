package dev.alex.enchcrack.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import dev.alex.enchcrack.EnchCrack;
import dev.alex.enchcrack.config.EnchCrackConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * Registers every client command under one root: {@code /enchcrack ...}.
 * Client commands run locally and are never sent to the server.
 */
public final class EnchCrackCommands {
    public static final String ROOT = EnchCrack.MODID;

    private EnchCrackCommands() {
    }

    public static void register(RegisterClientCommandsEvent event) {
        register(event.getDispatcher());
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(ROOT)
                .executes(EnchCrackCommands::help)
                .then(Commands.literal("help").executes(EnchCrackCommands::help))
                .then(Commands.literal("status").executes(EnchCrackCommands::status)));
    }

    private static int help(CommandContext<CommandSourceStack> ctx) {
        send(ctx, Component.literal("Enchant Cracker commands:").withStyle(ChatFormatting.GOLD));
        send(ctx, Component.literal("/" + ROOT + " status").withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - show mod and cracking state").withStyle(ChatFormatting.GRAY)));
        send(ctx, Component.literal("/" + ROOT + " help").withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - this list").withStyle(ChatFormatting.GRAY)));
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> ctx) {
        String version = ModList.get().getModContainerById(EnchCrack.MODID)
                .map(c -> c.getModInfo().getVersion().toString())
                .orElse("?");
        send(ctx, Component.literal("Enchant Cracker " + version).withStyle(ChatFormatting.GOLD));
        send(ctx, line("Enabled", onOff(EnchCrackConfig.ENABLED.get())));
        send(ctx, line("RNG guard", onOff(EnchCrackConfig.RNG_GUARD.get())));
        send(ctx, line("Throws per tick", String.valueOf(EnchCrackConfig.THROWS_PER_TICK.get())));
        send(ctx, line("Bookshelves", EnchCrackConfig.VARY_BOOKSHELVES.get()
                ? "planner may vary them"
                : "fixed at " + EnchCrackConfig.BOOKSHELF_COUNT.get()));
        return 1;
    }

    private static Component line(String label, String value) {
        return Component.literal(label + ": ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(value).withStyle(ChatFormatting.WHITE));
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private static void send(CommandContext<CommandSourceStack> ctx, Component message) {
        ctx.getSource().sendSuccess(() -> message, false);
    }
}
