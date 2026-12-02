package dev.alex.enchcrack.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.alex.enchcrack.rng.LcgRandom;
import dev.alex.enchcrack.sim.EnchantmentLevel;
import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EphemeralTestServerProvider.class)
class PlannerTest {
    private static final int[] FIXED_15 = {15};

    private static Registry<Enchantment> registry(MinecraftServer server) {
        return server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
    }

    private static Holder<Enchantment> e(Registry<Enchantment> r, ResourceKey<Enchantment> key) {
        return r.getHolderOrThrow(key);
    }

    /** Executes a plan against a simulated server-side player RNG; returns what the item gets. */
    private static List<EnchantmentLevel> execute(Plan plan, LcgRandom server, int[] currentSeed, Registry<Enchantment> registry) {
        server.skip(4L * plan.throwCount());
        if (plan.dummy()) {
            currentSeed[0] = server.nextInt(); // the dummy enchant
        }
        assertEquals(plan.seed(), currentSeed[0], "the target enchant uses the planned seed");
        List<EnchantmentLevel> got = VanillaEnchantSim.simulate(currentSeed[0], plan.item(), plan.bookshelves(), registry)
                .slot(plan.slot()).enchantments();
        currentSeed[0] = server.nextInt(); // the target enchant draws the next seed
        return got;
    }

    @Test
    void chainedPlansGiveExactlyWhatWasAsked(MinecraftServer server) {
        Registry<Enchantment> r = registry(server);
        Random meta = new Random(12);
        for (int trial = 0; trial < 10; trial++) {
            LcgRandom serverRng = LcgRandom.fromSeed(meta.nextLong());
            int[] seed = {serverRng.nextInt()};
            List<Request> chain = List.of(
                    new Request(new ItemStack(Items.DIAMOND_SWORD), List.of(new Request.Clause(Request.Kind.WITH, e(r, Enchantments.SHARPNESS), 4))),
                    new Request(new ItemStack(Items.BOOK), List.of(new Request.Clause(Request.Kind.EXACTLY, e(r, Enchantments.UNBREAKING), 3))),
                    new Request(new ItemStack(Items.DIAMOND_PICKAXE), List.of(
                            new Request.Clause(Request.Kind.WITH, e(r, Enchantments.EFFICIENCY), 4),
                            new Request.Clause(Request.Kind.WITHOUT, e(r, Enchantments.SILK_TOUCH), 0))));
            for (Request request : chain) {
                Optional<Plan> plan = Planner.plan(request, serverRng.state(), seed[0], FIXED_15, 5000, r, () -> false);
                assertTrue(plan.isPresent(), "no plan for " + request);
                List<EnchantmentLevel> got = execute(plan.get(), serverRng, seed, r);
                assertEquals(plan.get().result(), got);
                assertTrue(request.accepts(got), request + " -> " + got);
            }
        }
    }

    @Test
    void fewestThrowsThenCheapest(MinecraftServer server) {
        Registry<Enchantment> r = registry(server);
        LcgRandom serverRng = LcgRandom.fromSeed(99);
        Request request = new Request(new ItemStack(Items.DIAMOND_SWORD), List.of(new Request.Clause(Request.Kind.WITH, e(r, Enchantments.LOOTING), 3)));
        Plan plan = Planner.plan(request, serverRng.state(), null, FIXED_15, 5000, r, () -> false).orElseThrow();
        // No smaller throw count works.
        for (int n = 0; n < plan.throwCount(); n++) {
            LcgRandom copy = serverRng.copy();
            copy.skip(4L * n);
            int s = copy.nextInt();
            for (int slot = 0; slot < 3; slot++) {
                assertFalse(request.accepts(VanillaEnchantSim.simulate(s, request.item(), 15, r).slot(slot).enchantments()), "n=" + n);
            }
        }
    }

    @Test
    void varyingBookshelvesNeedsNoMoreThrows(MinecraftServer server) {
        Registry<Enchantment> r = registry(server);
        int[] all = new int[16];
        for (int i = 0; i < 16; i++) {
            all[i] = i;
        }
        LcgRandom serverRng = LcgRandom.fromSeed(5);
        Request request = new Request(new ItemStack(Items.BOOK), List.of(new Request.Clause(Request.Kind.WITH, e(r, Enchantments.UNBREAKING), 3)));
        Plan fixed = Planner.plan(request, serverRng.state(), null, FIXED_15, 5000, r, () -> false).orElseThrow();
        Plan varied = Planner.plan(request, serverRng.state(), null, all, 5000, r, () -> false).orElseThrow();
        assertTrue(varied.throwCount() <= fixed.throwCount());
    }

    @Test
    void impossibleRequestsAreExplained(MinecraftServer server) {
        Registry<Enchantment> r = registry(server);
        assertTrue(Planner.impossible(new Request(new ItemStack(Items.BOOK), List.of(new Request.Clause(Request.Kind.WITH,
                e(r, Enchantments.MENDING), 1))), r).orElseThrow().contains("never comes from an enchanting table"));
        assertTrue(Planner.impossible(new Request(new ItemStack(Items.DIAMOND_SWORD), List.of(new Request.Clause(Request.Kind.WITH,
                e(r, Enchantments.EFFICIENCY), 1))), r).orElseThrow().contains("can't be put on that item"));
        assertTrue(Planner.impossible(new Request(new ItemStack(Items.DIAMOND_SWORD), List.of(new Request.Clause(Request.Kind.WITH,
                e(r, Enchantments.SHARPNESS), 6))), r).orElseThrow().contains("only goes up to level 5"));
        assertTrue(Planner.impossible(new Request(new ItemStack(Items.DIAMOND_SWORD), List.of(new Request.Clause(Request.Kind.WITH,
                e(r, Enchantments.SHARPNESS), 5))), r).isEmpty());
    }

    @Test
    void requestSemantics(MinecraftServer server) {
        Registry<Enchantment> r = registry(server);
        Holder<Enchantment> sharp = e(r, Enchantments.SHARPNESS);
        Holder<Enchantment> unb = e(r, Enchantments.UNBREAKING);
        List<EnchantmentLevel> got = List.of(new EnchantmentLevel(sharp, 4), new EnchantmentLevel(unb, 2));
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        assertTrue(new Request(sword, List.of(new Request.Clause(Request.Kind.WITH, sharp, 3))).accepts(got));
        assertFalse(new Request(sword, List.of(new Request.Clause(Request.Kind.WITH, sharp, 5))).accepts(got));
        assertFalse(new Request(sword, List.of(new Request.Clause(Request.Kind.WITHOUT, unb, 0))).accepts(got));
        assertFalse(new Request(sword, List.of(new Request.Clause(Request.Kind.EXACTLY, sharp, 4))).accepts(got), "unbreaking extra");
        assertTrue(new Request(sword, List.of(new Request.Clause(Request.Kind.EXACTLY, sharp, 4),
                new Request.Clause(Request.Kind.WITH, unb, 1))).accepts(got));
    }
}
