package dev.alex.enchcrack.devharness;

import java.util.ArrayList;
import java.util.List;

/** Chat lines seen since the last {@code run} step. Only touched on the render thread. */
public final class HarnessChat {
    private static final List<String> LINES = new ArrayList<>();

    private HarnessChat() {
    }

    public static void record(String line) {
        LINES.add(line);
    }

    static List<String> lines() {
        return LINES;
    }

    static void clear() {
        LINES.clear();
    }
}
