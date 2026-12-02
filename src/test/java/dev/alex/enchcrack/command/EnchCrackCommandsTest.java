package dev.alex.enchcrack.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

class EnchCrackCommandsTest {
    private static CommandDispatcher<CommandSourceStack> dispatcher() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        EnchCrackCommands.register(dispatcher);
        return dispatcher;
    }

    @Test
    void everythingLivesUnderOneRoot() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        assertEquals(1, dispatcher.getRoot().getChildren().size());
        CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild("enchcrack");
        assertNotNull(root);
        assertNotNull(root.getCommand(), "bare /enchcrack should print help");
    }

    @Test
    void subcommandsParseCompletely() {
        CommandDispatcher<CommandSourceStack> dispatcher = dispatcher();
        for (String input : new String[] {"enchcrack", "enchcrack help", "enchcrack status", "enchcrack seed",
                "enchcrack seed reset", "enchcrack seed cancel", "enchcrack seed fullsearch true", "enchcrack seed fullsearch false", "enchcrack rng", "enchcrack rng throw", "enchcrack rng throw 12", "enchcrack want diamond_sword with sharpness 5", "enchcrack guard", "enchcrack guard bypass"}) {
            ParseResults<CommandSourceStack> parse = dispatcher.parse(input, null);
            assertFalse(parse.getReader().canRead(), "unparsed input left in: " + input);
            assertTrue(parse.getExceptions().isEmpty(), "parse errors for: " + input);
            assertNotNull(parse.getContext().getCommand(), "no executable command for: " + input);
        }
    }
}
