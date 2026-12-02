package dev.alex.enchcrack.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.alex.enchcrack.plan.Request;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EphemeralTestServerProvider.class)
class WantSpecTest {
    private static WantSpec.Result parse(MinecraftServer server, String input) {
        Registry<Enchantment> r = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        return WantSpec.parse(input, id -> r.getHolder(ResourceKey.create(Registries.ENCHANTMENT, id)).map(h -> (Holder<Enchantment>) h));
    }

    @Test
    void parsesClausesLevelsAndSimulate(MinecraftServer server) {
        WantSpec.Parsed p = parse(server, "diamond_pickaxe with efficiency 4 without silk_touch exactly minecraft:unbreaking --simulate")
                .parsed().orElseThrow();
        assertTrue(p.simulate());
        assertTrue(p.request().item().is(Items.DIAMOND_PICKAXE));
        Request.Clause c0 = p.request().clauses().get(0);
        assertEquals(Request.Kind.WITH, c0.kind());
        assertTrue(c0.enchantment().is(Enchantments.EFFICIENCY));
        assertEquals(4, c0.level());
        assertEquals(Request.Kind.WITHOUT, p.request().clauses().get(1).kind());
        assertEquals(Request.Kind.EXACTLY, p.request().clauses().get(2).kind());
        assertEquals(0, p.request().clauses().get(2).level());
    }

    @Test
    void reportsMistakes(MinecraftServer server) {
        assertEquals(Optional.empty(), parse(server, "stone with sharpness").parsed());
        assertTrue(parse(server, "stone with sharpness").error().contains("can't enchant"));
        assertTrue(parse(server, "diamond_sword with nope").error().contains("Unknown enchantment"));
        assertTrue(parse(server, "diamond_sword sharpness").error().contains("Expected with"));
        assertTrue(parse(server, "diamond_sword").error().contains("Say what you want"));
    }
}
