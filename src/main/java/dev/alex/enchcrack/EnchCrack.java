package dev.alex.enchcrack;

import com.mojang.logging.LogUtils;
import dev.alex.enchcrack.client.EnchCrackClient;
import dev.alex.enchcrack.command.EnchCrackCommands;
import dev.alex.enchcrack.config.EnchCrackConfig;
import dev.alex.enchcrack.mixin.LegacyRandomSourceAccessor;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Entry point. {@code dist = Dist.CLIENT} means this class is never constructed on a dedicated
 * server, and the mod registers no network payloads, so servers never need it.
 */
@Mod(value = EnchCrack.MODID, dist = Dist.CLIENT)
public final class EnchCrack {
    public static final String MODID = "enchcrack";
    public static final Logger LOGGER = LogUtils.getLogger();

    public EnchCrack(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, EnchCrackConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);

        modBus.addListener(EnchCrack::onClientSetup);
        NeoForge.EVENT_BUS.addListener(EnchCrackCommands::register);
        EnchCrackClient.register(NeoForge.EVENT_BUS);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        // Cheap startup check that the mixin config was picked up and applied.
        Object random = new LegacyRandomSource(0L);
        if (random instanceof LegacyRandomSourceAccessor) {
            LOGGER.info("[{}] Mixins applied", MODID);
        } else {
            LOGGER.error("[{}] Mixins were NOT applied; RNG oracle features will not work", MODID);
        }
    }
}
