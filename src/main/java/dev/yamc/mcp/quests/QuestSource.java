package dev.yamc.mcp.quests;

import java.util.Optional;

/**
 * A quest mod, read for this player. The result includes what the book hides, so only {@link Quests} calls this, and it
 * hands tools {@link QuestRules#apply}'s result. Read every fact as for a normal player, never as an editor: the quest
 * mod's own lists may include everything for editors. Client thread.
 */
public interface QuestSource {
    /** Empty until the player's quest progress has arrived from the server. */
    Optional<QuestBook> read();
}
