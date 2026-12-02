package dev.alex.enchcrack.mixin;

import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the 48-bit LCG state of {@link LegacyRandomSource}. No NeoForge event or public API
 * gives access to it. Used by the singleplayer-only debug oracle (Phase 7) to read the real
 * player RNG state from the integrated server.
 */
@Mixin(LegacyRandomSource.class)
public interface LegacyRandomSourceAccessor {
    @Accessor("seed")
    AtomicLong enchcrack$getSeed();
}
