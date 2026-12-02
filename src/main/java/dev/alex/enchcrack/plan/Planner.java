package dev.alex.enchcrack.plan;

import dev.alex.enchcrack.rng.Lcg;
import dev.alex.enchcrack.sim.SlotResult;
import dev.alex.enchcrack.sim.TableResult;
import dev.alex.enchcrack.sim.VanillaEnchantSim;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import net.minecraft.core.Registry;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.enchantment.Enchantment;
import org.jetbrains.annotations.Nullable;

/**
 * Finds the plan with the fewest item throws (then the lowest level cost) that gives the
 * requested enchantments.
 *
 * <p>Throwing an item uses 4 RNG steps and doesn't change the seed. A dummy enchant then draws
 * the next seed with nextInt(). So after {@code n} throws the dummy draws
 * {@code nextInt} from {@code skip(state, 4n)}, and the target enchant uses that seed. Before any of
 * that, the current seed is tried on its own: if it already gives the result, nothing needs to happen first.
 */
public final class Planner {
    public static final int STEPS_PER_THROW = 4;

    private Planner() {
    }

    /** Why the table can never give this, if it can't: names an enchantment and the reason. */
    public static Optional<String> impossible(Request request, Registry<Enchantment> registry) {
        var tag = registry.getTag(EnchantmentTags.IN_ENCHANTING_TABLE);
        for (Request.Clause c : request.clauses()) {
            if (c.kind() == Request.Kind.WITHOUT) {
                continue;
            }
            String name = c.enchantment().unwrapKey().map(k -> k.location().toString()).orElse("?");
            if (tag.isEmpty() || !tag.get().contains(c.enchantment())) {
                return Optional.of(name + " never comes from an enchanting table (treasure or curse enchantments don't).");
            }
            if (!request.item().isPrimaryItemFor(c.enchantment())) {
                return Optional.of(name + " can't be put on that item at an enchanting table.");
            }
            if (c.level() > c.enchantment().value().getMaxLevel()) {
                return Optional.of(name + " only goes up to level " + c.enchantment().value().getMaxLevel() + ".");
            }
        }
        return Optional.empty();
    }

    /**
     * @param rngState     the player's current RNG state
     * @param currentSeed  the current enchantment seed, if known
     * @param bookshelfOptions bookshelf powers allowed for the target enchant
     * @param maxThrows    give up after this many throws
     */
    public static Optional<Plan> plan(Request request, long rngState, @Nullable Integer currentSeed, int[] bookshelfOptions,
            int maxThrows, Registry<Enchantment> registry, BooleanSupplier cancelled) {
        if (!request.item().isEnchantable() || request.item().getEnchantmentValue() <= 0) {
            return Optional.empty();
        }
        if (currentSeed != null) {
            Optional<Plan> now = best(request, currentSeed, 0, false, bookshelfOptions, registry);
            if (now.isPresent()) {
                return now;
            }
        }
        Lcg.Jump perThrow = Lcg.Jump.of(STEPS_PER_THROW);
        long state = rngState;
        for (int n = 0; n <= maxThrows; n++) {
            if ((n & 63) == 0 && cancelled.getAsBoolean()) {
                return Optional.empty();
            }
            int seed = Lcg.nextIntOutput(Lcg.next(state)); // the dummy enchant's nextInt()
            Optional<Plan> plan = best(request, seed, n, true, bookshelfOptions, registry);
            if (plan.isPresent()) {
                return plan;
            }
            state = perThrow.apply(state);
        }
        return Optional.empty();
    }

    private static Optional<Plan> best(Request request, int seed, int throwCount, boolean dummy, int[] bookshelfOptions,
            Registry<Enchantment> registry) {
        Plan best = null;
        for (int shelves : bookshelfOptions) {
            TableResult table = VanillaEnchantSim.simulate(seed, request.item(), shelves, registry);
            for (int slot = 0; slot < TableResult.SLOTS; slot++) {
                SlotResult s = table.slot(slot);
                if (s.cost() <= 0 || s.enchantments().isEmpty() || !request.accepts(s.enchantments())) {
                    continue;
                }
                if (best == null || s.cost() < best.cost()) {
                    best = new Plan(request.item(), throwCount, dummy, seed, slot, shelves, s.cost(), s.enchantments());
                }
            }
        }
        return Optional.ofNullable(best);
    }
}
