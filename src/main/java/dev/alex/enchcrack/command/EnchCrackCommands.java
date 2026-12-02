package dev.alex.enchcrack.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import com.mojang.brigadier.context.CommandContext;
import dev.alex.enchcrack.EnchCrack;
import dev.alex.enchcrack.client.EnchCrackClient;
import dev.alex.enchcrack.config.EnchCrackConfig;
import dev.alex.enchcrack.crack.PlayerRngTracker;
import dev.alex.enchcrack.crack.SeedCracker;
import dev.alex.enchcrack.mixin.LegacyRandomSourceAccessor;
import dev.alex.enchcrack.rng.Lcg;
import java.util.OptionalLong;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.Optional;
import java.util.function.Function;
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
                .then(Commands.literal("status").executes(EnchCrackCommands::status))
                .then(Commands.literal("seed")
                        .executes(EnchCrackCommands::seed)
                        .then(Commands.literal("reset").executes(ctx -> withCracker(ctx, c -> {
                            c.reset();
                            return "Seed observations cleared.";
                        })))
                        .then(Commands.literal("cancel").executes(ctx -> withCracker(ctx,
                                c -> c.cancel() ? "Cancelling the seed search." : "No seed search is running.")))
                        .then(Commands.literal("fullsearch")
                                .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(ctx -> {
                                    boolean on = BoolArgumentType.getBool(ctx, "enabled");
                                    return withCracker(ctx, c -> {
                                        c.setFullSearch(on);
                                        return on
                                                ? "Full search on: ignoring the seed bits the server sends. Collecting again."
                                                : "Full search off: using the seed bits the server sends. Collecting again.";
                                    });
                                }))))
                .then(Commands.literal("rng").executes(EnchCrackCommands::rng)
                        .then(Commands.literal("throw")
                                .executes(ctx -> throwCrack(ctx, 8))
                                .then(Commands.argument("count", IntegerArgumentType.integer(4, 64))
                                        .executes(ctx -> throwCrack(ctx, IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.literal("guard")
                        .executes(ctx -> {
                            send(ctx, line("RNG guard", !EnchCrackConfig.RNG_GUARD.get() ? "off in the config"
                                    : dev.alex.enchcrack.client.RngGuard.bypassed() ? "bypassed (actions go through and make the RNG uncertain)"
                                    : "on (blocks your own RNG-using actions while the RNG is known)"));
                            return 1;
                        })
                        .then(Commands.literal("bypass").executes(ctx -> {
                            boolean on = !dev.alex.enchcrack.client.RngGuard.bypassed();
                            dev.alex.enchcrack.client.RngGuard.setBypass(on);
                            send(ctx, Component.literal(on
                                    ? "RNG guard bypassed. Blocked actions now go through, and the RNG becomes uncertain when you use one."
                                    : "RNG guard active again."));
                            return 1;
                        })))
                .then(Commands.literal("want")
                        .then(Commands.argument("spec", StringArgumentType.greedyString())
                                .suggests(EnchCrackCommands::suggestWant)
                                .executes(EnchCrackCommands::want)))
                // Test oracle: reads the real state from the integrated server. Singleplayer only.
                .then(Commands.literal("debug")
                        .requires(source -> Minecraft.getInstance().hasSingleplayerServer())
                        .then(Commands.literal("rng").executes(EnchCrackCommands::debugRng))
                        .then(Commands.literal("consume")
                                .then(Commands.argument("steps", IntegerArgumentType.integer(1, 1000))
                                        .executes(EnchCrackCommands::debugConsume)))));
    }

    private static int throwCrack(CommandContext<CommandSourceStack> ctx, int count) {
        if (!EnchCrackClient.startThrowCrack(count)) {
            send(ctx, Component.literal("Can't start: not connected, or already throwing.").withStyle(ChatFormatting.RED));
            return 0;
        }
        send(ctx, Component.literal("Throwing " + count + " items from the selected hotbar slot. Stand still and don't"
                + " turn until they're all thrown."));
        return 1;
    }

    private static Optional<Registry<Enchantment>> enchantmentRegistry() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getConnection() == null ? Optional.empty()
                : Optional.of(mc.getConnection().registryAccess().registryOrThrow(Registries.ENCHANTMENT));
    }

    private static int want(CommandContext<CommandSourceStack> ctx) {
        Optional<Registry<Enchantment>> registry = enchantmentRegistry();
        if (registry.isEmpty()) {
            send(ctx, Component.literal("Not connected to a world.").withStyle(ChatFormatting.RED));
            return 0;
        }
        WantSpec.Result result = WantSpec.parse(StringArgumentType.getString(ctx, "spec"),
                id -> registry.get().getHolder(ResourceKey.create(Registries.ENCHANTMENT, id)).map(h -> (Holder<Enchantment>) h));
        if (result.parsed().isEmpty()) {
            send(ctx, Component.literal(result.error()).withStyle(ChatFormatting.RED));
            return 0;
        }
        Optional<String> impossible = dev.alex.enchcrack.plan.Planner.impossible(result.parsed().get().request(), registry.get());
        if (impossible.isPresent()) {
            send(ctx, Component.literal(impossible.get()).withStyle(ChatFormatting.RED));
            return 0;
        }
        EnchCrackClient.want(result.parsed().get().request(), result.parsed().get().simulate());
        return 1;
    }

    /** Suggests the next token of a want spec: item, mode word, enchantment or level. */
    private static CompletableFuture<Suggestions> suggestWant(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        String text = builder.getRemaining();
        int lastSpace = text.lastIndexOf(' ');
        SuggestionsBuilder b = builder.createOffset(builder.getStart() + lastSpace + 1);
        String[] done = text.substring(0, Math.max(0, lastSpace)).trim().isEmpty() ? new String[0]
                : text.substring(0, lastSpace).trim().split("\\s+");
        String prefix = text.substring(lastSpace + 1).toLowerCase(java.util.Locale.ROOT);
        java.util.function.Consumer<String> offer = s -> {
            if (s.startsWith(prefix) || s.startsWith("minecraft:" + prefix)) {
                b.suggest(s);
            }
        };
        if (done.length == 0) {
            BuiltInRegistries.ITEM.stream().map(ItemStack::new).filter(s -> s.isEnchantable() && s.getEnchantmentValue() > 0)
                    .map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getPath()).sorted().forEach(offer);
            return b.buildFuture();
        }
        String previous = done[done.length - 1];
        boolean afterMode = previous.equals("with") || previous.equals("without") || previous.equals("exactly");
        if (afterMode) {
            enchantmentRegistry().flatMap(r -> r.getTag(EnchantmentTags.IN_ENCHANTING_TABLE)).ifPresent(tag ->
                    tag.stream().forEach(h -> h.unwrapKey().ifPresent(k -> offer.accept(
                            k.location().getNamespace().equals("minecraft") ? k.location().getPath() : k.location().toString()))));
            return b.buildFuture();
        }
        if (done.length >= 2 && !done[done.length - 2].equals("without")) {
            String mode = done[done.length - 2];
            if (mode.equals("with") || mode.equals("exactly")) {
                ResourceLocation id = ResourceLocation.tryParse(previous);
                enchantmentRegistry().flatMap(r -> id == null ? Optional.empty()
                        : r.getOptional(id)).ifPresent(e -> {
                            for (int level = e.getMinLevel(); level <= e.getMaxLevel(); level++) {
                                offer.accept(String.valueOf(level));
                            }
                        });
            }
        }
        for (String word : new String[] {"with", "without", "exactly", WantSpec.SIMULATE}) {
            offer.accept(word);
        }
        return b.buildFuture();
    }

    private static int rng(CommandContext<CommandSourceStack> ctx) {
        Optional<PlayerRngTracker> rng = EnchCrackClient.rng();
        if (rng.isEmpty()) {
            send(ctx, Component.literal("Not connected to a world.").withStyle(ChatFormatting.RED));
            return 0;
        }
        send(ctx, line("Player RNG", rng.get().describe()));
        var compat = EnchCrackClient.compat();
        send(ctx, line("Server", switch (compat.state()) {
            case UNVERIFIED -> "not verified yet (the first predicted enchant checks it)";
            case VERIFIED -> "verified: a predicted seed came out right";
            case INCOMPATIBLE -> "incompatible: prediction failed, planning is off until you reconnect";
        } + (compat.brand() == null ? "" : " [" + compat.brand() + "]")));
        rng.get().nextSeed().ifPresent(seed -> send(ctx, line("Next enchantment seed", String.valueOf((int) seed))));
        return 1;
    }

    /** Singleplayer test hook: uses the real player RNG without the mod knowing, to force a misprediction. */
    private static int debugConsume(CommandContext<CommandSourceStack> ctx) {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            send(ctx, Component.literal("Only available in singleplayer.").withStyle(ChatFormatting.RED));
            return 0;
        }
        int steps = IntegerArgumentType.getInteger(ctx, "steps");
        UUID id = mc.player.getUUID();
        server.submit(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            for (int i = 0; player != null && i < steps; i++) {
                player.getRandom().nextInt();
            }
        }).join();
        send(ctx, Component.literal("Used the server-side player RNG " + steps + " times."));
        return 1;
    }

    private static int debugRng(CommandContext<CommandSourceStack> ctx) {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            send(ctx, Component.literal("Only available in singleplayer.").withStyle(ChatFormatting.RED));
            return 0;
        }
        UUID id = mc.player.getUUID();
        long[] real = server.submit(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                return null;
            }
            long state = ((LegacyRandomSourceAccessor) (Object) player.getRandom()).enchcrack$getSeed().get();
            return new long[] {state, player.getEnchantmentSeed()};
        }).join();
        if (real == null) {
            send(ctx, Component.literal("Server player not found.").withStyle(ChatFormatting.RED));
            return 0;
        }
        send(ctx, line("Server RNG state", String.format("0x%012x", real[0])));
        send(ctx, line("Server enchantment seed", String.valueOf((int) real[1])));
        OptionalLong predicted = EnchCrackClient.rng().flatMap(r -> r.rngState().isPresent()
                ? Optional.of(r.rngState()) : Optional.empty()).orElse(OptionalLong.empty());
        if (predicted.isEmpty()) {
            send(ctx, line("Predicted RNG state", "none (not cracked)"));
        } else {
            boolean match = predicted.getAsLong() == real[0];
            send(ctx, line("Predicted RNG state", String.format("0x%012x, %s", predicted.getAsLong(),
                    match ? "matches the server" : "DIFFERS from the server")));
            send(ctx, line("Server's next enchantment seed", String.valueOf(Lcg.nextIntOutput(Lcg.next(real[0])))));
        }
        return 1;
    }

    private static int help(CommandContext<CommandSourceStack> ctx) {
        send(ctx, Component.literal("Enchant Cracker commands:").withStyle(ChatFormatting.GOLD));
        send(ctx, Component.literal("/" + ROOT + " status").withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - show mod and cracking state").withStyle(ChatFormatting.GRAY)));
        send(ctx, Component.literal("/" + ROOT + " seed [reset|cancel|fullsearch <true|false>]").withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - enchantment seed cracking").withStyle(ChatFormatting.GRAY)));
        send(ctx, Component.literal("/" + ROOT + " rng [throw [count]]").withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - player RNG state; throw items to crack it").withStyle(ChatFormatting.GRAY)));
        send(ctx, Component.literal("/" + ROOT + " guard [bypass]").withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - RNG guard status; toggle the bypass").withStyle(ChatFormatting.GRAY)));
        send(ctx, Component.literal("/" + ROOT + " want <item> (with|without|exactly) <enchantment> [level] ... [--simulate]")
                .withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" - plan an enchant").withStyle(ChatFormatting.GRAY)));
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
        EnchCrackClient.cracker().ifPresent(c -> c.describe().forEach(line -> send(ctx, line)));
        EnchCrackClient.rng().ifPresent(r -> send(ctx, line("Player RNG", r.describe())));
        return 1;
    }

    private static int seed(CommandContext<CommandSourceStack> ctx) {
        Optional<SeedCracker> cracker = EnchCrackClient.cracker();
        if (cracker.isEmpty()) {
            send(ctx, Component.literal("Not connected to a world.").withStyle(ChatFormatting.RED));
            return 0;
        }
        cracker.get().describe().forEach(line -> send(ctx, line));
        return 1;
    }

    private static int withCracker(CommandContext<CommandSourceStack> ctx, Function<SeedCracker, String> action) {
        Optional<SeedCracker> cracker = EnchCrackClient.cracker();
        if (cracker.isEmpty()) {
            send(ctx, Component.literal("Not connected to a world.").withStyle(ChatFormatting.RED));
            return 0;
        }
        send(ctx, Component.literal(action.apply(cracker.get())));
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
