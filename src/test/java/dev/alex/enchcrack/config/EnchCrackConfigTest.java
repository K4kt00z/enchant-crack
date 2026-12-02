package dev.alex.enchcrack.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EnchCrackConfigTest {
    @Test
    void defaultsMatchTheSpec() {
        assertTrue(EnchCrackConfig.ENABLED.getDefault());
        assertTrue(EnchCrackConfig.RNG_GUARD.getDefault());
        assertEquals(1, EnchCrackConfig.THROWS_PER_TICK.getDefault());
        assertFalse(EnchCrackConfig.VARY_BOOKSHELVES.getDefault());
        assertEquals(15, EnchCrackConfig.BOOKSHELF_COUNT.getDefault());
    }

    @Test
    void pathsAreStable() {
        // Paths are what users see in enchcrack-client.toml; renaming them silently resets settings.
        assertEquals("enabled", String.join(".", EnchCrackConfig.ENABLED.getPath()));
        assertEquals("guard.rngGuard", String.join(".", EnchCrackConfig.RNG_GUARD.getPath()));
        assertEquals("planner.throwsPerTick", String.join(".", EnchCrackConfig.THROWS_PER_TICK.getPath()));
        assertEquals("planner.varyBookshelves", String.join(".", EnchCrackConfig.VARY_BOOKSHELVES.getPath()));
        assertEquals("planner.bookshelfCount", String.join(".", EnchCrackConfig.BOOKSHELF_COUNT.getPath()));
    }
}
