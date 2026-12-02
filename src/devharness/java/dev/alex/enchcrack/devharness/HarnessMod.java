package dev.alex.enchcrack.devharness;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.FileUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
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
 * wait &lt;ticks&gt;                pause
 * run &lt;command&gt;               clear the chat buffer, then send a command (no leading slash;
 *                              client commands run locally)
 * clear-chat                   forget chat lines seen so far
 * expect &lt;regex&gt;              some chat line since the last clear must match (waits up to the timeout)
 * expect-not &lt;regex&gt;          no chat line since the last clear may match (checked immediately)
 * capture &lt;name&gt; &lt;regex&gt;      like expect; stores the regex's first group as ${name}
 * assert-equal &lt;a&gt; &lt;b&gt;        compare two values (after ${name} substitution)
 * timeout &lt;ticks&gt;             how long expect/capture/wait-screen wait (default 100)
 * table &lt;x&gt; &lt;y&gt; &lt;z&gt; &lt;n&gt;     build an enchanting table at x y z with n bookshelves (uses /fill, /setblock)
 * use-block &lt;x&gt; &lt;y&gt; &lt;z&gt;      right-click a block, as the player would
 * wait-screen &lt;ClassName&gt;     wait until that screen (simple class name) is open
 * click &lt;slot&gt; &lt;button&gt; &lt;type&gt;  click a slot of the open menu (type: PICKUP, QUICK_MOVE, ...)
 * enchant &lt;slot&gt;               click enchanting-table button 0, 1 or 2
 * close                        close the open screen
 * drop                         press the drop key once (drops one item from the selected slot)
 * select &lt;n&gt;                   select hotbar slot n (0-8)
 * if &lt;a&gt; &lt;b&gt; &lt;step&gt;          run the step only if a equals b
 * sprint                       try to start sprinting; ${sprinting} says whether it worked
 * expect-hotbar &lt;slot&gt; &lt;count&gt; the hotbar slot holds exactly count items
 * plan-ready                   wait for a new Enchant Cracker plan and its throws; sets ${dummy}, ${slot}, ${plannedSeed}
 * expect-table &lt;regex&gt;         the table item's enchantments ("sharpness 4, unbreaking 2") must match
 * log &lt;text&gt;                   write to the log
 * </pre>
 * Every argument may use ${name} for a captured value.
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
    private int expectTimeout = EXPECT_TIMEOUT_TICKS;
    private final Map<String, String> vars = new HashMap<>();
    @org.jetbrains.annotations.Nullable
    private dev.alex.enchcrack.plan.Plan seenPlan;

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
        String arg = substitute(space < 0 ? "" : line.substring(space + 1).strip());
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
            case "clear-chat" -> {
                HarnessChat.clear();
                next();
            }
            case "timeout" -> {
                expectTimeout = Integer.parseInt(arg);
                next();
            }
            case "expect" -> {
                Pattern pattern = Pattern.compile(arg);
                if (HarnessChat.lines().stream().anyMatch(l -> pattern.matcher(l).find())) {
                    pass("expect " + arg);
                    next();
                } else if (++timer > expectTimeout) {
                    fail("expect " + arg + " -- chat since last clear: " + HarnessChat.lines());
                    next();
                }
            }
            case "expect-not" -> {
                Pattern pattern = Pattern.compile(arg);
                if (HarnessChat.lines().stream().anyMatch(l -> pattern.matcher(l).find())) {
                    fail("expect-not " + arg + " -- chat since last clear: " + HarnessChat.lines());
                } else {
                    pass("expect-not " + arg);
                }
                next();
            }
            case "capture" -> {
                int sep = arg.indexOf(' ');
                String name = arg.substring(0, sep);
                Pattern pattern = Pattern.compile(arg.substring(sep + 1));
                Optional<Matcher> match = HarnessChat.lines().stream().map(pattern::matcher).filter(Matcher::find).findFirst();
                if (match.isPresent()) {
                    vars.put(name, match.get().group(1));
                    pass("capture " + name + " = " + match.get().group(1));
                    next();
                } else if (++timer > expectTimeout) {
                    fail("capture " + arg + " -- chat since last clear: " + HarnessChat.lines());
                    next();
                }
            }
            case "assert-equal" -> {
                String[] parts = arg.split(" ");
                if (parts.length == 2 && parts[0].equals(parts[1])) {
                    pass("assert-equal " + arg);
                } else {
                    fail("assert-equal " + arg);
                }
                next();
            }
            case "table" -> {
                String[] p = arg.split(" ");
                int x = Integer.parseInt(p[0]);
                int y = Integer.parseInt(p[1]);
                int z = Integer.parseInt(p[2]);
                int shelves = Integer.parseInt(p[3]);
                send(mc, String.format("fill %d %d %d %d %d %d air", x - 2, y, z - 2, x + 2, y + 1, z + 2));
                send(mc, String.format("setblock %d %d %d enchanting_table", x, y, z));
                List<BlockPos> offsets = EnchantingTableBlock.BOOKSHELF_OFFSETS;
                for (int i = 0; i < shelves && i < offsets.size(); i++) {
                    BlockPos o = offsets.get(i);
                    send(mc, String.format("setblock %d %d %d bookshelf", x + o.getX(), y + o.getY(), z + o.getZ()));
                }
                next();
            }
            case "use-block" -> {
                String[] p = arg.split(" ");
                BlockPos pos = new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                LOGGER.info("[harness] use block {}", pos);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false));
                next();
            }
            case "wait-screen" -> {
                if (mc.screen != null && mc.screen.getClass().getSimpleName().equals(arg)) {
                    pass("wait-screen " + arg);
                    next();
                } else if (++timer > expectTimeout) {
                    fail("wait-screen " + arg + " -- screen is " + (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()));
                    next();
                }
            }
            case "click" -> {
                String[] p = arg.split(" ");
                int containerId = mc.player.containerMenu.containerId;
                mc.gameMode.handleInventoryMouseClick(containerId, Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                        ClickType.valueOf(p[2]), mc.player);
                next();
            }
            case "enchant" -> {
                mc.gameMode.handleInventoryButtonClick(mc.player.containerMenu.containerId, Integer.parseInt(arg));
                next();
            }
            case "drop" -> {
                // What the drop key does (Minecraft#handleKeybinds).
                if (mc.player.drop(false)) {
                    mc.player.swing(InteractionHand.MAIN_HAND);
                }
                next();
            }
            case "select" -> {
                mc.player.getInventory().selected = Integer.parseInt(arg);
                next();
            }
            case "if" -> {
                // if <a> <b> <step...>: run the step only when a equals b.
                String[] p = arg.split(" ", 3);
                if (p.length == 3 && p[0].equals(p[1])) {
                    steps.set(stepIndex, p[2]); // run it next tick in place of this one
                } else {
                    next();
                }
            }
            case "plan-ready" -> {
                java.util.Optional<dev.alex.enchcrack.plan.Plan> plan = dev.alex.enchcrack.client.EnchCrackClient.lastPlan();
                if (plan.isPresent() && plan.get() != seenPlan && !dev.alex.enchcrack.client.EnchCrackClient.throwing()) {
                    seenPlan = plan.get();
                    vars.put("dummy", String.valueOf(seenPlan.dummy()));
                    vars.put("slot", String.valueOf(seenPlan.slot()));
                    vars.put("plannedSeed", String.valueOf(seenPlan.seed()));
                    pass("plan-ready: " + seenPlan.throwCount() + " throws, dummy=" + seenPlan.dummy() + ", slot " + seenPlan.slot()
                            + ", " + seenPlan.result());
                    next();
                } else if (++timer > expectTimeout) {
                    fail("plan-ready: no new plan (or still throwing) -- chat: " + HarnessChat.lines());
                    next();
                }
            }
            case "expect-table" -> {
                ItemStack item = mc.player.containerMenu.getSlot(0).getItem();
                List<String> parts = new ArrayList<>();
                net.minecraft.world.item.enchantment.EnchantmentHelper.getEnchantmentsForCrafting(item).entrySet().forEach(e ->
                        parts.add(e.getKey().unwrapKey().map(k -> k.location().getPath()).orElse("?") + " " + e.getIntValue()));
                parts.sort(null);
                String text = String.join(", ", parts);
                if (Pattern.compile(arg).matcher(text).find()) {
                    pass("expect-table " + arg + " -- " + text);
                    next();
                } else if (++timer > expectTimeout) {
                    fail("expect-table " + arg + " -- table item has: " + text);
                    next();
                }
            }
            case "sprint" -> {
                // What the client does when sprinting starts; the result is in ${sprinting}.
                mc.player.setSprinting(true);
                vars.put("sprinting", String.valueOf(mc.player.isSprinting()));
                mc.player.setSprinting(false);
                next();
            }
            case "expect-hotbar" -> {
                String[] p = arg.split(" ");
                int count = mc.player.getInventory().getItem(Integer.parseInt(p[0])).getCount();
                if (count == Integer.parseInt(p[1])) {
                    pass("expect-hotbar " + arg);
                } else {
                    fail("expect-hotbar " + arg + " -- has " + count);
                }
                next();
            }
            case "close" -> {
                mc.player.closeContainer();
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

    private String substitute(String text) {
        for (Map.Entry<String, String> e : vars.entrySet()) {
            text = text.replace("${" + e.getKey() + "}", e.getValue());
        }
        return text;
    }

    private static void send(Minecraft mc, String command) {
        LOGGER.info("[harness] run /{}", command);
        mc.player.connection.sendCommand(command);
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
