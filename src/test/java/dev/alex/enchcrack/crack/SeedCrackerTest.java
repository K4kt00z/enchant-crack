package dev.alex.enchcrack.crack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** The cracker driven like a player would, with the simulator standing in for the server. */
@ExtendWith(EphemeralTestServerProvider.class)
class SeedCrackerTest {
    private static final Pattern NEXT_SHELVES = Pattern.compile("Next: set the bookshelves to (\\d+), then put (?:in the|the) (.+?)(?: back in)?\\.$");
    private static final Pattern NEXT_ITEM = Pattern.compile("Next: put in the (.+)\\.$");

    private final List<String> messages = new ArrayList<>();

    private SeedCracker cracker() {
        Runnable[] noop = {};
        return new SeedCracker(Runnable::run, Runnable::run, new SeedCracker.Sink() {
            @Override
            public void message(Component message) {
                messages.add(message.getString());
            }

            @Override
            public void actionBar(Component message) {
            }
        }, 2);
    }

    private static Registry<Enchantment> registry(MinecraftServer server) {
        return server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
    }

    private static Observation table(int seed, ItemStack item, int shelves, Registry<Enchantment> registry) {
        return Observation.of(item, shelves, VanillaEnchantSim.simulate(seed, item, shelves, registry));
    }

    private String last() {
        return messages.getLast();
    }

    @Test
    void followingTheAdviceCracksTheSeed(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        List<ItemStack> inventory = List.of(new ItemStack(Items.BOOK), new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.GOLDEN_HELMET));
        Random random = new Random(21);
        int totalSteps = 0;
        int trials = 40;
        for (int t = 0; t < trials; t++) {
            messages.clear();
            int seed = random.nextInt();
            SeedCracker cracker = cracker();
            cracker.onSeedBits(KnownBits.low16((short) seed));
            ItemStack item = new ItemStack(Items.DIAMOND_SWORD);
            int shelves = 15;
            int steps = 0;
            while (cracker.state() != SeedCracker.State.CRACKED) {
                assertTrue(++steps <= 6, "too many steps: " + messages);
                cracker.addObservation(table(seed, item, shelves, registry), new SeedCracker.Context(registry, inventory, 15));
                if (cracker.state() == SeedCracker.State.CRACKED) {
                    break;
                }
                // Do what the cracker says.
                Matcher m = NEXT_SHELVES.matcher(last());
                Matcher i = NEXT_ITEM.matcher(last());
                String itemName;
                if (m.find()) {
                    shelves = Integer.parseInt(m.group(1));
                    itemName = m.group(2);
                } else {
                    assertTrue(i.find(), "unexpected message: " + last());
                    itemName = i.group(1);
                }
                item = byName(itemName, inventory, item);
            }
            assertEquals(Optional.of(seed), cracker.seed());
            assertEquals(SeedCracker.Source.SEARCH, cracker.source());
            assertTrue(last().endsWith("Seed cracked: " + seed), last());
            totalSteps += steps;
        }
        System.out.printf("[cracker] vanilla server: %.2f table setups on average to crack the seed%n", totalSteps / (double) trials);
    }

    private static ItemStack byName(String name, List<ItemStack> inventory, ItemStack current) {
        for (ItemStack s : inventory) {
            if (s.getHoverName().getString().equals(name)) {
                return s;
            }
        }
        if (current.getHoverName().getString().equals(name)) {
            return current;
        }
        throw new AssertionError("no item named " + name);
    }

    @Test
    void neoForgeServerSeedNeedsNoCracking(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        SeedCracker cracker = cracker();
        int seed = 1_234_567_890;
        cracker.onSeedBits(KnownBits.full(seed));
        assertEquals(SeedCracker.State.CRACKED, cracker.state());
        assertEquals(SeedCracker.Source.SERVER, cracker.source());
        assertEquals("[EnchCrack] Seed (sent by the server): " + seed, last());

        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        SeedCracker.Context ctx = new SeedCracker.Context(registry, List.of(), 15);
        int before = messages.size();
        cracker.addObservation(table(seed, sword, 15, registry), ctx);
        assertEquals(before, messages.size(), "a matching table is silent");
        assertEquals(Optional.of(seed), cracker.seed());

        // A table that doesn't match the server's seed: the server changes enchanting somehow.
        cracker.addObservation(table(seed + 1, sword, 7, registry), ctx);
        assertEquals(SeedCracker.State.FAILED, cracker.state());
        assertTrue(last().contains("doesn't match the seed the server sent"), last());
    }

    @Test
    void enchantingStartsANewCrackAndRemembersTheOldSeed(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        SeedCracker cracker = cracker();
        SeedCracker.Context ctx = new SeedCracker.Context(registry, List.of(new ItemStack(Items.BOOK), new ItemStack(Items.IRON_AXE)), 15);
        int first = 0x0BADF00D;
        cracker.onSeedBits(KnownBits.low16((short) first));
        for (ItemStack item : List.of(new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.BOOK), new ItemStack(Items.IRON_AXE))) {
            for (int shelves : new int[] {15, 6}) {
                if (cracker.state() != SeedCracker.State.CRACKED) {
                    cracker.addObservation(table(first, item, shelves, registry), ctx);
                }
            }
        }
        assertEquals(Optional.of(first), cracker.seed());

        // The player enchants; the new seed happens to share its low 16 bits (rare, but possible).
        cracker.onEnchanted();
        int second = (first & 0xFFFF) | 0x7E570000;
        cracker.onSeedBits(KnownBits.low16((short) second));
        assertEquals(SeedCracker.State.WAITING, cracker.state());
        assertEquals(List.of(first), cracker.previousSeeds());
        assertEquals(0, cracker.observationCount());
        assertTrue(last().contains("seed changed"), last());
    }

    @Test
    void fakeSeedBitsFallBackToAFullSearchThatFindsTheRealSeed(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        SeedCracker cracker = cracker();
        List<ItemStack> inventory = List.of(new ItemStack(Items.BOOK), new ItemStack(Items.IRON_PICKAXE));
        SeedCracker.Context ctx = new SeedCracker.Context(registry, inventory, 15);
        int real = 0x600DCAFE;
        // A server that sends fake seed bits. Wrong seeds may fit the first observations, but the
        // true one never does, so eventually nothing fits; after two such failures, search everything.
        cracker.onSeedBits(KnownBits.low16((short) (real ^ 0x5555)));
        List<ItemStack> items = List.of(new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.BOOK), new ItemStack(Items.IRON_PICKAXE));
        int[] shelves = {15, 4, 9, 12, 1};
        int n = 0;
        while (!cracker.fullSearch()) {
            assertTrue(n < 30, "never switched to a full search: " + messages);
            cracker.addObservation(table(real, items.get(n % 3), shelves[n % 5], registry), ctx);
            n++;
        }
        assertEquals(2, messages.stream().filter(m -> m.contains("No seed fits") || m.contains("search all 4 billion seeds")).count(), messages.toString());
        assertTrue(last().contains("search all 4 billion seeds"), last());

        // Now the full search: setups with different bookshelf counts until it is cracked.
        long start = System.nanoTime();
        int setups = 0;
        for (int s : new int[] {15, 3, 10, 6, 13, 1}) {
            if (cracker.state() == SeedCracker.State.CRACKED) {
                break;
            }
            cracker.addObservation(table(real, items.get(setups % 3), s, registry), ctx);
            setups++;
        }
        System.out.printf("[cracker] full-search fallback cracked the seed after %d setups in %.1f s%n", setups, (System.nanoTime() - start) / 1e9);
        assertEquals(Optional.of(real), cracker.seed());
    }

    @Test
    void duplicateObservationsAreIgnored(MinecraftServer server) {
        Registry<Enchantment> registry = registry(server);
        SeedCracker cracker = cracker();
        SeedCracker.Context ctx = new SeedCracker.Context(registry, List.of(), 15);
        int seed = 99;
        cracker.onSeedBits(KnownBits.low16(seed));
        ItemStack book = new ItemStack(Items.BOOK);
        cracker.addObservation(table(seed, book, 3, registry), ctx);
        int count = messages.size();
        cracker.addObservation(table(seed, book, 3, registry), ctx);
        assertEquals(count, messages.size());
        assertEquals(1, cracker.observationCount());
        assertTrue(BuiltInRegistries.ITEM.getKey(book.getItem()).getPath().equals("book"));
    }
}
