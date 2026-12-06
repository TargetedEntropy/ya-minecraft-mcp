package dev.yamc.mcp.integration.ftbquests;

import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.integration.item_filtering.ItemMatchingSystem;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import dev.ftb.mods.ftbquests.quest.TeamData;
import dev.ftb.mods.ftbquests.quest.loot.RewardTable;
import dev.ftb.mods.ftbquests.quest.loot.WeightedReward;
import dev.ftb.mods.ftbquests.quest.reward.ChoiceReward;
import dev.ftb.mods.ftbquests.quest.reward.LootReward;
import dev.ftb.mods.ftbquests.quest.reward.RandomReward;
import dev.ftb.mods.ftbquests.quest.reward.Reward;
import dev.ftb.mods.ftbquests.quest.reward.RewardAutoClaim;
import dev.ftb.mods.ftbquests.quest.task.ItemTask;
import dev.ftb.mods.ftbquests.quest.task.Task;
import dev.yamc.mcp.quests.QuestBook;
import dev.yamc.mcp.quests.QuestSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The only class that uses FTB Quests. Loaded by name from {@link dev.yamc.mcp.quests.Quests}, and only when FTB Quests is
 * installed. Reads the quest file the server sent this client, with this player's team data, on the client thread, into
 * plain records; {@link dev.yamc.mcp.quests.QuestRules} decides what of it the book shows. Only methods that answer the same
 * for editors and players are used (not getVisibleChapters, which returns every chapter to editors).
 */
public final class FtbQuestSource implements QuestSource {
    @Override
    public QuestBook read() {
        var player = Minecraft.getInstance().player;
        if (player == null || !ClientQuestFile.exists()) return QuestBook.NOT_READY;
        //? if <1.21.2 {
        ClientQuestFile file = ClientQuestFile.INSTANCE;  // getInstance() is only in 2101.1.28 and later
        //?} else
        /*ClientQuestFile file = ClientQuestFile.getInstance();*/
        TeamData team = file.selfTeamData;
        if (team == null) return QuestBook.NOT_READY;
        UUID self = player.getUUID();
        List<QuestBook.Chapter> chapters = new ArrayList<>();
        for (Chapter chapter : file.getAllChapters()) {
            boolean hideText = chapter.isHideTextUntilComplete();
            List<QuestBook.Quest> quests = chapter.getQuests().stream().map(q -> quest(team, self, q, hideText)).toList();
            List<String> links = chapter.getQuestLinks().stream().map(QuestLink::getQuest)
                    .flatMap(o -> o.stream()).map(q -> q.getCodeString()).toList();
            chapters.add(new QuestBook.Chapter(chapter.getCodeString(), text(chapter.getTitle()), chapter.isAlwaysInvisible(), quests, links));
        }
        return new QuestBook(true, chapters);
    }

    private static QuestBook.Quest quest(TeamData team, UUID self, Quest q, boolean chapterHidesText) {
        boolean canStart = team.canStartTasks(q);
        QuestBook.Lock lock = canStart ? null
                : team.getMilliSecondsUntilRepeatable(q) > 0 ? QuestBook.Lock.COOLDOWN
                : team.isExcludedByOtherQuestline(q) ? QuestBook.Lock.EXCLUDED
                : QuestBook.Lock.DEPENDENCIES;
        List<QuestBook.Task> tasks = q.getTasksAsList().stream().map(t -> task(team, t)).toList();
        List<QuestBook.Reward> rewards = q.getRewards().stream().map(r -> reward(team, self, r)).toList();
        List<String> deps = q.streamDependencies().filter(d -> d instanceof Quest).map(d -> d.getCodeString()).toList();
        return new QuestBook.Quest(q.getCodeString(), text(q.getTitle()), text(q.getSubtitle()),
                q.getDescription().stream().map(FtbQuestSource::text).toList(), q.getGuidePage(),
                q.isOptional(), q.canBeRepeated(), team.getCompletionCount(q),
                q.isVisible(team), team.isCompleted(q), team.isStarted(q), canStart, lock, team.getRelativeProgress(q),
                q.hideDetailsUntilStartable(), q.getHideTextUntilComplete().get(chapterHidesText), q.getRequireSequentialTasks(),
                tasks, rewards, deps);
    }

    private static QuestBook.Task task(TeamData team, Task t) {
        QuestBook.ItemTask item = null;
        if (t instanceof ItemTask it) {
            ItemStack stack = it.getItemStack();
            boolean filter = ItemMatchingSystem.INSTANCE.isItemFilter(stack);
            String what = filter ? stack.getHoverName().getString() : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            item = new QuestBook.ItemTask(what, !filter, it.getMaxProgress(), it.consumesResources());
        }
        return new QuestBook.Task(t.getType().getTypeId().toString(), text(t.getTitle()), team.getProgress(t), t.getMaxProgress(),
                team.isCompleted(t), t.hideProgressNumbers(), item);
    }

    private static QuestBook.Reward reward(TeamData team, UUID self, Reward r) {
        return new QuestBook.Reward(r.getType().getTypeId().toString(), text(r.getTitle()), r.isTeamReward(), team.isRewardClaimed(self, r),
                team.isRewardBlocked(r), r.getAutoClaimType() == RewardAutoClaim.INVISIBLE, tableEntries(r));
    }

    /** As the reward's tooltip: the table's rewards, with chances except for a choice; nothing when the table hides its tooltip. */
    private static @Nullable List<String> tableEntries(Reward r) {
        if (!(r instanceof RandomReward random)) return null;
        RewardTable table = random.getTable();
        if (table == null || !table.shouldShowTooltip()) return null;
        boolean chances = !(r instanceof ChoiceReward);
        float total = table.getTotalWeight(r instanceof LootReward);  // a loot crate's chances count getting nothing
        List<String> out = new ArrayList<>();
        for (WeightedReward w : table.getWeightedRewards())
            out.add(text(w.getReward().getTitle()) + (chances ? " [" + WeightedReward.chanceString(w.getWeight(), total) + "]" : ""));
        return out;
    }

    private static String text(Component c) {
        return c.getString();
    }
}
