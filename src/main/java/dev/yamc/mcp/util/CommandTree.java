package dev.yamc.mcp.util;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import dev.yamc.mcp.mcp.ToolException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a Brigadier command tree, such as the one the server sends the client: only the commands the player may run.
 * Generic over the source, so it can be unit tested without the game.
 */
public final class CommandTree {
    private CommandTree() {}

    /** A top-level command and its short usage, as /help shows it (e.g. "gamerule <rule> [<value>]"). */
    public record Command(String name, String usage) {}

    /** The top-level commands whose name contains the query (any case), by name. */
    public static <S> List<Command> commands(CommandDispatcher<S> d, S source, String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.startsWith("/")) q = q.substring(1);
        Map<CommandNode<S>, String> usage = d.getSmartUsage(d.getRoot(), source);
        List<Command> out = new ArrayList<>();
        for (CommandNode<S> node : d.getRoot().getChildren())
            if (node.getName().toLowerCase(Locale.ROOT).contains(q))
                out.add(new Command(node.getName(), usage.getOrDefault(node, node.getName())));
        out.sort(Comparator.comparing(Command::name));
        return out;
    }

    /**
     * Every way to complete a command, each line a full command without the slash. {@code path} is the command and
     * optionally more literal words, e.g. "scoreboard objectives". An alias ends with "-> target", or with "..." when any
     * command can follow (as in "execute ... run ...").
     */
    public static <S> List<String> usage(CommandDispatcher<S> d, S source, String path) {
        String p = path.trim();
        if (p.startsWith("/")) p = p.substring(1);
        List<String> words = Arrays.stream(p.split("\\s+")).filter(w -> !w.isEmpty()).toList();
        if (words.isEmpty()) throw new ToolException("Give a command, e.g. \"gamerule\" or \"scoreboard objectives\".");
        CommandNode<S> node = d.findNode(words);
        if (node == null)
            throw new ToolException("No command '/" + String.join(" ", words) + "' that the player can run. Search with query.");
        String prefix = String.join(" ", words);
        CommandNode<S> target = node.getRedirect();
        if (target != null)  // an alias, such as "execute run": nothing below it of its own
            return List.of(prefix + " -> " + (target == d.getRoot() ? "<any command>" : String.join(" ", d.getPath(target))));
        List<String> out = new ArrayList<>();
        // Brigadier gives the node itself as "", and an alias below it as "... -> target" or "... ..." (any command).
        for (String line : d.getAllUsage(node, source, true)) out.add(line.isEmpty() ? prefix : prefix + " " + line);
        return out;
    }
}
