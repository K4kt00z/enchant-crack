package dev.alex.enchcrack.crack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ServerCompatTest {
    @Test
    void brandsAreOnlyHints() {
        ServerCompat c = new ServerCompat();
        assertTrue(c.onBrand("vanilla").isEmpty());
        assertTrue(c.onBrand("neoforge").isEmpty());
        assertTrue(c.onBrand("fabric").isEmpty());
        assertTrue(c.onBrand("Paper").orElseThrow().contains("share one random generator"));
        assertTrue(c.onBrand("Purpur").orElseThrow().contains("Purpur can turn that off"));
        assertTrue(c.onBrand("BungeeCord (git:...) <- Paper").orElseThrow().contains("proxy"));
        assertTrue(c.onBrand("Velocity").orElseThrow().contains("proxy"));
        assertEquals(ServerCompat.State.UNVERIFIED, c.state(), "a brand never decides");
    }

    @Test
    void firstPredictionDecides() {
        ServerCompat ok = new ServerCompat();
        assertTrue(ok.onPredictionConfirmed());
        assertEquals(ServerCompat.State.VERIFIED, ok.state());
        assertFalse(ok.onPredictionFailed(true), "once verified, a miss is just something uncounted");
        assertEquals(ServerCompat.State.VERIFIED, ok.state());

        ServerCompat bad = new ServerCompat();
        assertFalse(bad.onPredictionFailed(false), "a detected event explains the miss");
        assertEquals(ServerCompat.State.UNVERIFIED, bad.state());
        assertTrue(bad.onPredictionFailed(true));
        assertEquals(ServerCompat.State.INCOMPATIBLE, bad.state());
    }
}
