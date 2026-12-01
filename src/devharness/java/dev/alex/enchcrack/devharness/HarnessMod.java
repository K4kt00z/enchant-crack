package dev.alex.enchcrack.devharness;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.FileUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Development-only test driver. When {@code -Denchcrack.harness.script=<file>} is set, it:
 * <ol>
 *   <li>creates a fresh flat creative world (cheats on, peaceful), or, when
 *       {@code -Denchcrack.harness.server=<host:port>} is set, joins that server instead,</li>
 *   <li>runs the script one step per tick,</li>
 *   <li>writes {@code harness-result.txt} to the game directory and quits.</li>
 * </ol>
 * Script steps, one per line ({@code #} starts a comment):
 * <pre>
 * wait &lt;ticks&gt;          pause
 * run &lt;command&gt;         send a command without the leading slash (client commands run locally)
 * expect &lt;regex&gt;        a chat line since the last 'run' must match (waits up to 100 ticks)
 * expect-not &lt;regex&gt;    no chat line since the last 'run' may match (checked immediately)
 * log &lt;text&gt;            write to the log
 * </pre>
 */
@Mod(value = "enchcrack_devharness", dist = Dist.CLIENT)
public final class HarnessMod {
    static final Logger LOGGER = LogUtils.getLogger();
    private static final int WORLD_LOAD_TIMEOUT_TICKS = 20 * 120;
    private static final int EXPECT_TIMEOUT_TICKS = 100;

    private enum Phase { BOOT, LOADING, SETTLE, RUNNING, DONE }

    private final List<String> steps = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private final Path scriptPath;
    private Phase phase = Phase.BOOT;
    private int stepIndex;
    private int timer;
    private int checks;

    public HarnessMod() {
        String script = System.getProperty("enchcrack.harness.script");
        this.scriptPath = script == null || script.isBlank() ? null : Path.of(script);
        if (scriptPath == null) {
            LOGGER.info("[harness] no script given; idle");
            return;
        }
        try {
            for (String raw : Files.readAllLines(scriptPath)) {
                String line = raw.strip();
                if (!line.isEmpty() && !line.startsWith("#")) {
                    steps.add(line);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read harness script " + scriptPath, e);
        }
        LOGGER.info("[harness] loaded {} steps from {}", steps.size(), scriptPath);
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
    }

    private void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (phase != Phase.BOOT && phase != Phase.DONE && mc.screen instanceof DisconnectedScreen screen) {
            fail("disconnected: " + screen.getTitle().getString() + " / " + screen.getNarrationMessage().getString());
            finish(mc);
            return;
        }
        switch (phase) {
            case BOOT -> boot(mc);
            case LOADING -> {
                if (mc.player != null && mc.level != null && mc.screen == null) {
                    LOGGER.info("[harness] world loaded; server brand = {}", mc.player.connection.serverBrand());
                    phase = Phase.SETTLE;
                    timer = 40;
                } else if (++timer > WORLD_LOAD_TIMEOUT_TICKS) {
                    fail("world did not load within " + WORLD_LOAD_TIMEOUT_TICKS + " ticks");
                    finish(mc);
                }
            }
            case SETTLE -> {
                if (--timer <= 0) {
                    phase = Phase.RUNNING;
                    timer = 0;
                }
            }
            case RUNNING -> step(mc);
            case DONE -> {
            }
        }
    }

    private void boot(Minecraft mc) {
        if (mc.getOverlay() != null) {
            return;
        }
        if (mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.options.onboardingAccessibilityFinished();
            mc.setScreen(new TitleScreen());
            return;
        }
        if (!(mc.screen instanceof TitleScreen)) {
            return;
        }
        // The game must keep ticking while the Xvfb window has no focus.
        mc.options.pauseOnLostFocus = false;
        String server = System.getProperty("enchcrack.harness.server", "");
        if (!server.isBlank()) {
            LOGGER.info("[harness] connecting to {}", server);
            ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(server),
                    new ServerData("harness", server, ServerData.Type.OTHER), false, null);
            phase = Phase.LOADING;
            timer = 0;
            return;
        }
        long seed = Long.getLong("enchcrack.harness.seed", 0L);
        String name;
        try {
            name = FileUtil.findAvailableName(mc.getLevelSource().getBaseDir(), "harness", "");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        LOGGER.info("[harness] creating world '{}' (seed {})", name, seed);
        LevelSettings settings = new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                new GameRules(), WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(name, settings, new WorldOptions(seed, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                new TitleScreen());
        phase = Phase.LOADING;
        timer = 0;
    }

    private void step(Minecraft mc) {
        if (stepIndex >= steps.size()) {
            finish(mc);
            return;
        }
        String line = steps.get(stepIndex);
        int space = line.indexOf(' ');
        String op = space < 0 ? line : line.substring(0, space);
        String arg = space < 0 ? "" : line.substring(space + 1).strip();
        switch (op) {
            case "wait" -> {
                if (timer == 0) {
                    timer = Integer.parseInt(arg);
                }
                if (--timer <= 0) {
                    next();
                }
            }
            case "run" -> {
                HarnessChat.clear();
                LOGGER.info("[harness] run /{}", arg);
                mc.player.connection.sendCommand(arg);
                next();
            }
            case "expect" -> {
                Pattern pattern = Pattern.compile(arg);
                if (HarnessChat.lines().stream().anyMatch(l -> pattern.matcher(l).find())) {
                    pass("expect " + arg);
                    next();
                } else if (++timer > EXPECT_TIMEOUT_TICKS) {
                    fail("expect " + arg + " -- chat since last run: " + HarnessChat.lines());
                    next();
                }
            }
            case "expect-not" -> {
                Pattern pattern = Pattern.compile(arg);
                if (HarnessChat.lines().stream().anyMatch(l -> pattern.matcher(l).find())) {
                    fail("expect-not " + arg + " -- chat since last run: " + HarnessChat.lines());
                } else {
                    pass("expect-not " + arg);
                }
                next();
            }
            case "log" -> {
                LOGGER.info("[harness] {}", arg);
                next();
            }
            default -> {
                fail("unknown step: " + line);
                next();
            }
        }
    }

    private void next() {
        stepIndex++;
        timer = 0;
    }

    private void pass(String what) {
        checks++;
        LOGGER.info("[harness] PASS {}", what);
    }

    private void fail(String what) {
        checks++;
        failures.add(what);
        LOGGER.error("[harness] FAIL {}", what);
    }

    private void finish(Minecraft mc) {
        phase = Phase.DONE;
        String verdict = failures.isEmpty() ? "PASS" : "FAIL";
        String summary = String.format("RESULT %s (%d checks, %d failed) script=%s",
                verdict, checks, failures.size(), scriptPath.getFileName());
        LOGGER.info("[harness] {}", summary);
        StringBuilder out = new StringBuilder(summary).append('\n');
        failures.forEach(f -> out.append("FAIL ").append(f).append('\n'));
        try {
            Files.writeString(mc.gameDirectory.toPath().resolve("harness-result.txt"), out);
        } catch (IOException e) {
            LOGGER.error("[harness] could not write result file", e);
        }
        mc.stop();
    }
}
