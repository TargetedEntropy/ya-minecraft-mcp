package dev.yamc.mcp.util;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.yamc.mcp.mcp.ToolException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.mojang.brigadier.builder.LiteralArgumentBuilder.literal;
import static com.mojang.brigadier.builder.RequiredArgumentBuilder.argument;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandTreeTest {
    private static final Object SOURCE = new Object();

    private static CommandDispatcher<Object> dispatcher() {
        CommandDispatcher<Object> d = new CommandDispatcher<>();
        d.register(CommandTreeTest.<Object>lit("time").then(CommandTreeTest.<Object>lit("set")
                .then(argument("value", IntegerArgumentType.integer()).executes(c -> 1)))
                .then(CommandTreeTest.<Object>lit("query").then(CommandTreeTest.<Object>lit("daytime").executes(c -> 1))));
        d.register(CommandTreeTest.<Object>lit("say").then(argument("message", StringArgumentType.greedyString()).executes(c -> 1)));
        d.register(CommandTreeTest.<Object>lit("seed").executes(c -> 1));
        d.register(CommandTreeTest.<Object>lit("run").redirect(d.getRoot()));
        return d;
    }

    private static <S> com.mojang.brigadier.builder.LiteralArgumentBuilder<S> lit(String name) {
        return literal(name);
    }

    @Test
    void commandsAreSearchedByNameAndSorted() {
        List<CommandTree.Command> all = CommandTree.commands(dispatcher(), SOURCE, "");
        assertEquals(List.of("run", "say", "seed", "time"), all.stream().map(CommandTree.Command::name).toList());
        List<CommandTree.Command> s = CommandTree.commands(dispatcher(), SOURCE, "/SE");
        assertEquals(List.of("seed"), s.stream().map(CommandTree.Command::name).toList());
        assertEquals("say <message>", CommandTree.commands(dispatcher(), SOURCE, "say").get(0).usage());
    }

    @Test
    void usageListsEveryCompletionFromAPath() {
        assertEquals(List.of("time set <value>", "time query daytime"), CommandTree.usage(dispatcher(), SOURCE, "/time"));
        assertEquals(List.of("time query daytime"), CommandTree.usage(dispatcher(), SOURCE, "time  query"));
        assertEquals(List.of("seed"), CommandTree.usage(dispatcher(), SOURCE, "seed"));
    }

    @Test
    void aRedirectToTheRootSaysAnyCommand() {
        assertTrue(CommandTree.usage(dispatcher(), SOURCE, "run").contains("run -> <any command>"));
    }

    @Test
    void unknownCommandsAndEmptyPathsAreRefused() {
        assertThrows(ToolException.class, () -> CommandTree.usage(dispatcher(), SOURCE, "op"));
        assertThrows(ToolException.class, () -> CommandTree.usage(dispatcher(), SOURCE, " / "));
    }
}
