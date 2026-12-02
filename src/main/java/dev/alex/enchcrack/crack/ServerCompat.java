package dev.alex.enchcrack.crack;

import java.util.Locale;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;

/**
 * Whether prediction works on this server. The server brand is only a hint; the first predicted
 * enchantment seed after a crack decides.
 */
public final class ServerCompat {
    public enum State {
        /** No prediction has been checked yet. */
        UNVERIFIED,
        /** A predicted seed came out right. */
        VERIFIED,
        /** A predicted seed came out wrong with nothing detected in between; planning is off until reconnect. */
        INCOMPATIBLE
    }

    private State state = State.UNVERIFIED;
    @Nullable
    private String brand;
    private boolean brandWarning;

    /** Whether the brand suggested prediction may not work (Paper-based or a proxy). */
    public boolean brandWarning() {
        return brandWarning;
    }

    public State state() {
        return state;
    }

    @Nullable
    public String brand() {
        return brand;
    }

    /**
     * Records the brand and returns a warning for the player if it suggests trouble.
     * Paper's "use a shared random for entities" makes every entity draw from one generator, so
     * the player RNG advances with everything else; Purpur and other forks inherit it (Purpur
     * can turn it off), and proxies don't show the backend's brand at all.
     */
    public Optional<String> onBrand(String serverBrand) {
        brand = serverBrand;
        Optional<String> warning = warningFor(serverBrand);
        brandWarning = warning.isPresent();
        return warning;
    }

    private static Optional<String> warningFor(String serverBrand) {
        String b = serverBrand.toLowerCase(Locale.ROOT);
        if (b.contains("bungeecord") || b.contains("waterfall") || b.contains("velocity")) {
            return Optional.of("You're connected through a proxy (" + serverBrand + "), so the real server's type is unknown."
                    + " The first predicted enchantment will tell whether prediction works here.");
        }
        for (String fork : new String[] {"paper", "purpur", "pufferfish", "folia", "leaf", "gale", "leaves", "spigot", "bukkit"}) {
            if (b.contains(fork)) {
                return Optional.of("This server runs " + serverBrand + ". Paper-based servers can share one random generator"
                        + " between all entities, which makes your RNG unpredictable (Purpur can turn that off)."
                        + " The first predicted enchantment will tell whether prediction works here.");
            }
        }
        return Optional.empty();
    }

    /** A predicted seed was confirmed. */
    public boolean onPredictionConfirmed() {
        boolean first = state == State.UNVERIFIED;
        if (first) {
            state = State.VERIFIED;
        }
        return first;
    }

    /**
     * A predicted seed was wrong. {@code clean}: nothing that could use the RNG was detected
     * since the crack. Before the server has ever been verified, that means the server doesn't
     * behave like vanilla; afterwards it just means something went uncounted.
     *
     * @return true if the server was just marked incompatible
     */
    public boolean onPredictionFailed(boolean clean) {
        if (state == State.UNVERIFIED && clean) {
            state = State.INCOMPATIBLE;
            return true;
        }
        return false;
    }
}
