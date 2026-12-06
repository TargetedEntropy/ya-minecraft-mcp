package dev.yamc.mcp.quests;

import dev.yamc.mcp.quests.QuestBook.ItemTask;
import dev.yamc.mcp.quests.QuestBook.Lock;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * What the quest book shows a normal player, worked out from {@link QuestBook}. Everything a tool may show goes through
 * {@link #apply}: a quest, chapter, task, reward or text that the book hides is not in its result at all, so it cannot
 * change a search, a count or an error. These follow FTB Quests' book (checked against its source, 1.21.1 branch), with
 * one difference: the book counts hidden dependencies, we do not.
 */
public final class QuestRules {
    private QuestRules() {}

    public enum Status { COMPLETED, IN_PROGRESS, AVAILABLE, LOCKED }

    /** What the book shows. {@code quests} is in book order: chapter by chapter, each chapter's own quests, then its links. */
    public record Book(List<ChapterView> chapters, List<QuestView> quests) {
        /** A quest the book shows; a hidden one is not found, just like one that does not exist. */
        public Optional<QuestView> quest(String id) {
            return quests.stream().filter(q -> q.id().equalsIgnoreCase(id)).findFirst();
        }

        /**
         * The shown quests that match every filter given, in book order. {@code chapter} is a chapter's id or title;
         * {@code query} is matched, ignoring case, against the title, subtitle and any description the book shows.
         */
        public List<QuestView> find(@Nullable Status status, String chapter, String query) {
            String q = query.trim().toLowerCase(Locale.ROOT);
            String c = chapter.trim();
            return quests.stream()
                    .filter(v -> status == null || v.status() == status)
                    .filter(v -> c.isEmpty() || v.chapterId().equalsIgnoreCase(c) || v.chapter().equalsIgnoreCase(c))
                    .filter(v -> q.isEmpty() || v.text().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(q)))
                    .toList();
        }
    }

    /** @param quests how many quests the book shows in it */
    public record ChapterView(String id, String title, int quests) {}

    /**
     * @param chapter        the chapter the book shows it in (for a quest that is only shown through a link, the linking chapter)
     * @param locked         why it cannot be started, when its status is LOCKED
     * @param rewardsToClaim it is completed and a reward the book shows is not claimed yet
     * @param details        what opening it shows, or null when the book does not open it yet
     */
    public record QuestView(String id, String title, String chapterId, String chapter, String subtitle, Status status, @Nullable Lock locked,
                            int progress, boolean optional, boolean repeatable, int completions, boolean rewardsToClaim,
                            @Nullable Details details) {
        /** The text a search looks in: only what the book shows. */
        Stream<String> text() {
            Stream<String> shown = Stream.of(title, subtitle);
            return details == null ? shown : Stream.concat(shown, details.description().stream());
        }
    }

    /**
     * @param description empty while textHidden
     * @param textHidden  the book hides the description (and guide page) until the quest is done
     * @param guidePage   null when there is none or it is hidden
     * @param tasks       with sequential tasks, only up to the first one not done
     */
    public record Details(List<String> description, boolean textHidden, @Nullable String guidePage, List<TaskView> tasks,
                          List<RewardView> rewards, List<Ref> dependencies) {}

    /** @param progress and goal are null when the book does not show the numbers */
    public record TaskView(String type, String title, @Nullable Long progress, @Nullable Long goal, boolean completed,
                           @Nullable ItemTask item) {}

    public record RewardView(String type, String title, boolean teamReward, boolean claimed, @Nullable List<String> tableEntries) {}

    public record Ref(String id, String title) {}

    private record Placed(QuestBook.Quest quest, QuestBook.Chapter chapter) {}

    /** A chapter the book shows, with the quests it shows in it, in order. */
    private record Section(QuestBook.Chapter chapter, List<Placed> quests) {}

    public static Book apply(QuestBook raw) {
        Map<String, Placed> own = new HashMap<>();
        for (QuestBook.Chapter c : raw.chapters())
            for (QuestBook.Quest q : c.quests()) own.putIfAbsent(q.id(), new Placed(q, c));

        // Each quest is shown once: in its own chapter, else in the first chapter that links it. Own quests are placed in
        // every chapter before any link, so a link never takes a quest from its own chapter.
        Map<String, Placed> shown = new HashMap<>();
        List<Section> sections = new ArrayList<>();
        for (QuestBook.Chapter c : raw.chapters()) {
            if (!chapterShown(c, own)) continue;
            Section section = new Section(c, new ArrayList<>());
            sections.add(section);
            for (QuestBook.Quest q : c.quests()) if (q.visible()) place(new Placed(q, c), section, shown);
        }
        for (Section section : sections)
            for (String id : section.chapter().links()) {
                Placed target = own.get(id);
                if (target != null && target.quest().visible()) place(new Placed(target.quest(), section.chapter()), section, shown);
            }

        List<ChapterView> chapters = sections.stream()
                .map(s -> new ChapterView(s.chapter().id(), s.chapter().title(), s.quests().size())).toList();
        List<QuestView> quests = sections.stream().flatMap(s -> s.quests().stream()).map(p -> view(p, shown, own)).toList();
        return new Book(chapters, quests);
    }

    private static void place(Placed p, Section section, Map<String, Placed> shown) {
        if (shown.putIfAbsent(p.quest().id(), p) == null) section.quests().add(p);
    }

    /** As the book's chapter list: not set to be invisible, and something in it is visible. */
    private static boolean chapterShown(QuestBook.Chapter c, Map<String, Placed> own) {
        return !c.alwaysInvisible() && (c.quests().stream().anyMatch(QuestBook.Quest::visible)
                || c.links().stream().map(own::get).anyMatch(p -> p != null && p.quest().visible()));
    }

    private static Status status(QuestBook.Quest q) {
        if (q.completed()) return Status.COMPLETED;
        if (!q.canStart()) return Status.LOCKED;
        return q.started() ? Status.IN_PROGRESS : Status.AVAILABLE;
    }

    private static QuestView view(Placed p, Map<String, Placed> shown, Map<String, Placed> own) {
        QuestBook.Quest q = p.quest();
        Status status = status(q);
        boolean opens = !q.display().hideDetailsUntilStartable() || q.canStart();
        boolean toClaim = q.completed() && shownRewards(q).anyMatch(r -> !r.claimed());
        return new QuestView(q.id(), q.title(), p.chapter().id(), p.chapter().title(), q.subtitle(), status,
                status == Status.LOCKED ? q.locked() : null, q.progress(), q.optional(), q.repeatable(), q.completions(), toClaim,
                opens ? details(q, shown, own) : null);
    }

    /** The rewards the book shows: not blocked, and not claimed automatically out of sight. */
    private static Stream<QuestBook.Reward> shownRewards(QuestBook.Quest q) {
        return q.rewards().stream().filter(r -> !r.blocked() && !r.invisible());
    }

    private static Details details(QuestBook.Quest q, Map<String, Placed> shown, Map<String, Placed> own) {
        boolean textHidden = q.display().hideTextUntilComplete() && !q.completed();
        List<TaskView> tasks = new ArrayList<>();
        for (QuestBook.Task t : q.tasks()) {
            tasks.add(new TaskView(t.type(), t.title(), t.hideProgress() ? null : t.progress(), t.hideProgress() ? null : t.goal(),
                    t.completed(), t.item()));
            if (q.display().sequentialTasks() && !t.completed()) break;
        }
        List<RewardView> rewards = shownRewards(q)
                .map(r -> new RewardView(r.type(), r.title(), r.teamReward(), r.claimed(), r.tableEntries())).toList();
        // A dependency is named only if the book shows it, and its own chapter is not one that never shows.
        List<Ref> deps = q.dependencies().stream().filter(shown::containsKey)
                .filter(id -> !own.get(id).chapter().alwaysInvisible())
                .map(id -> new Ref(id, own.get(id).quest().title())).toList();
        return new Details(textHidden ? List.of() : q.description(), textHidden,
                textHidden || q.guidePage().isEmpty() ? null : q.guidePage(), tasks, rewards, deps);
    }
}
