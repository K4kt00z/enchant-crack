package dev.alex.enchcrack.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Client config, stored in {@code config/enchcrack-client.toml}.
 */
public final class EnchCrackConfig {
    public static final int MAX_BOOKSHELF_POWER = 15;

    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue ENABLED;
    public static final ModConfigSpec.BooleanValue RNG_GUARD;
    public static final ModConfigSpec.IntValue THROWS_PER_TICK;
    public static final ModConfigSpec.BooleanValue VARY_BOOKSHELVES;
    public static final ModConfigSpec.IntValue BOOKSHELF_COUNT;
    public static final ModConfigSpec.IntValue MAX_THROWS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        ENABLED = builder
                .comment("Master switch. When off, the mod does nothing: no cracking, no planning, no RNG guard.")
                .translation("enchcrack.configuration.enabled")
                .define("enabled", true);

        builder.push("guard");
        RNG_GUARD = builder
                .comment("While the player RNG is cracked, block your own actions that would consume it",
                        "(dropping items, sprinting, ...), so the prediction stays valid.")
                .translation("enchcrack.configuration.rngGuard")
                .define("rngGuard", true);
        builder.pop();

        builder.push("planner");
        THROWS_PER_TICK = builder
                .comment("How many items to throw per game tick when a plan is executed automatically.")
                .translation("enchcrack.configuration.throwsPerTick")
                .defineInRange("throwsPerTick", 1, 1, 20);
        VARY_BOOKSHELVES = builder
                .comment("Allow plans that ask you to change the number of bookshelves.",
                        "When off, every plan assumes 'bookshelfCount' bookshelves.")
                .translation("enchcrack.configuration.varyBookshelves")
                .define("varyBookshelves", false);
        BOOKSHELF_COUNT = builder
                .comment("Bookshelf count the planner assumes when 'varyBookshelves' is off.")
                .translation("enchcrack.configuration.bookshelfCount")
                .defineInRange("bookshelfCount", MAX_BOOKSHELF_POWER, 0, MAX_BOOKSHELF_POWER);
        MAX_THROWS = builder
                .comment("The most item throws a plan may ask for.")
                .translation("enchcrack.configuration.maxThrows")
                .defineInRange("maxThrows", 2000, 0, 100_000);
        builder.pop();

        SPEC = builder.build();
    }

    private EnchCrackConfig() {
    }
}
