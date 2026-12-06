package dev.yamc.mcp.quests;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Everything read from a quest mod for this player, <b>including what the quest book hides</b>. Only {@link QuestRules}
 * reads it: tools get {@link QuestRules.Book}, never this. The facts are the quest mod's answers for this player's team,
 * as a normal player sees them, never as an editor.
 *
 * @param ready whether the player's progress has arrived; when false nothing else is known
 */
public record QuestBook(boolean ready, List<Chapter> chapters) {
    public static final QuestBook NOT_READY = new QuestBook(false, List.of());

    /**
     * @param alwaysInvisible the chapter is set never to show
     * @param links ids of quests from other chapters that this chapter shows through links
     */
    public record Chapter(String id, String title, boolean alwaysInvisible, List<Quest> quests, List<String> links) {}

    /**
     * @param visible               the quest mod's own visibility for this team (hidden, hidden until done, until dependencies ...)
     * @param canStart              its tasks can be worked on (dependencies done, or flexible progression; no cooldown; not excluded)
     * @param locked                why it cannot be started, when it cannot
     * @param progress              percent done, 0-100
     * @param hideDetailsUntilStartable the book does not open it before it can be started
     * @param hideTextUntilComplete the book hides its description and guide page until it is done (chapter default applied)
     * @param sequentialTasks       the book shows tasks one at a time, in order
     * @param dependencies          ids of the quests it depends on; other kinds of dependency are left out
     * @param guidePage             a page in a guide mod, or "" for none
     */
    public record Quest(String id, String title, String subtitle, List<String> description, String guidePage,
                        boolean optional, boolean repeatable, int completions,
                        boolean visible, boolean completed, boolean started, boolean canStart, @Nullable Lock locked, int progress,
                        boolean hideDetailsUntilStartable, boolean hideTextUntilComplete, boolean sequentialTasks,
                        List<Task> tasks, List<Reward> rewards, List<String> dependencies) {}

    public enum Lock { DEPENDENCIES, COOLDOWN, EXCLUDED }

    /**
     * @param type           the task type's id, e.g. ftbquests:item
     * @param hideProgress   the book shows only whether it is done, not the numbers
     * @param item           for item tasks; null for others
     */
    public record Task(String type, String title, long progress, long goal, boolean completed, boolean hideProgress, @Nullable ItemTask item) {}

    /**
     * @param filter      what the task accepts: an item id, a #tag, or a filter's description
     * @param exactItem   whether filter is one item id (only then is it safe to plan crafting with it)
     * @param consumes    the items are taken when the task is done
     */
    public record ItemTask(String filter, boolean exactItem, long count, boolean consumes) {}

    /**
     * @param blocked      rewards are blocked for this team and this one does not ignore that
     * @param invisible    auto-claimed without being shown
     * @param tableEntries what a random, choice or loot reward can give (each with its chance where the book shows one), or
     *                     null when it is not such a reward or its table hides its tooltip
     */
    public record Reward(String type, String title, boolean teamReward, boolean claimed, boolean blocked, boolean invisible,
                         @Nullable List<String> tableEntries) {}
}
