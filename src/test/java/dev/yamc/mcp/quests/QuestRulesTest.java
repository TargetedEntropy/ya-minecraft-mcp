package dev.yamc.mcp.quests;

import dev.yamc.mcp.quests.QuestBook.Chapter;
import dev.yamc.mcp.quests.QuestBook.Lock;
import dev.yamc.mcp.quests.QuestBook.Quest;
import dev.yamc.mcp.quests.QuestBook.Reward;
import dev.yamc.mcp.quests.QuestBook.Task;
import dev.yamc.mcp.quests.QuestRules.Book;
import dev.yamc.mcp.quests.QuestRules.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestRulesTest {
    /** A quest that can be started and shows everything; tests change what they need. */
    private static Q q(String id) {
        return new Q(id);
    }

    private static final class Q {
        String id, title, subtitle = "", guide = "";
        List<String> description = List.of();
        boolean visible = true, completed, started, hideDetails, hideText, sequential;
        Lock lock;
        List<Task> tasks = List.of();
        List<Reward> rewards = List.of();
        List<String> deps = List.of();

        Q(String id) {
            this.id = id;
            this.title = id;
        }

        Q title(String t) { title = t; return this; }
        Q hidden() { visible = false; return this; }
        Q locked(Lock l) { lock = l; return this; }
        Q done() { completed = true; started = true; return this; }
        Q started() { started = true; return this; }
        Q text(String sub, String guidePage, String... desc) { subtitle = sub; guide = guidePage; description = List.of(desc); return this; }
        Q hideDetails() { hideDetails = true; return this; }
        Q hideText() { hideText = true; return this; }
        Q sequential() { sequential = true; return this; }
        Q tasks(Task... t) { tasks = List.of(t); return this; }
        Q rewards(Reward... r) { rewards = List.of(r); return this; }
        Q deps(String... d) { deps = List.of(d); return this; }

        Quest build() {
            return new Quest(id, title, subtitle, description, guide, false, false, completed ? 1 : 0, visible, completed, started, lock,
                    completed ? 100 : 0, new QuestBook.Display(hideDetails, hideText, sequential), tasks, rewards, deps);
        }
    }

    private static Chapter chapter(String id, String title, Q... quests) {
        return new Chapter(id, title, false, List.of(quests).stream().map(Q::build).toList(), List.of());
    }

    private static Book apply(Chapter... chapters) {
        return QuestRules.apply(new QuestBook(List.of(chapters)));
    }

    private static Task task(String title, boolean done) {
        return new Task("ftbquests:item", title, done ? 1 : 0, 1, done, false, null);
    }

    private static Reward reward(String title) {
        return new Reward("ftbquests:item", title, false, false, false, false, null);
    }

    private static void noSecret(Book b) {
        assertFalse(b.toString().contains("SECRET"), b::toString);
    }

    @Test
    void hiddenQuestsAreLeftOutOfListsCountsAndLookups() {
        Book b = apply(chapter("c", "Start", q("a"), q("s").title("SECRET quest").hidden()));
        assertEquals(List.of("a"), b.quests().stream().map(QuestRules.QuestView::id).toList());
        assertEquals(1, b.chapters().get(0).quests());
        assertTrue(b.quest("s").isEmpty());
        assertEquals(b.quest("s"), b.quest("no-such-quest"));
        noSecret(b);
    }

    @Test
    void chaptersThatNeverShowOrShowNothingAreLeftOut() {
        Chapter never = new Chapter("n", "SECRET chapter", true, List.of(q("n1").title("SECRET n1").build()), List.of());
        Chapter allHidden = chapter("h", "SECRET empty", q("h1").title("SECRET h1").hidden());
        Book b = apply(chapter("c", "Start", q("a")), never, allHidden);
        assertEquals(List.of("Start"), b.chapters().stream().map(QuestRules.ChapterView::title).toList());
        noSecret(b);
    }

    @Test
    void aLinkShowsAQuestFromAHiddenChapterUnderTheLinkingChapter() {
        Chapter never = new Chapter("n", "SECRET chapter", true, List.of(q("n1").title("Linked").build()), List.of());
        Chapter start = new Chapter("c", "Start", false, List.of(q("a").build()), List.of("n1"));
        Book b = apply(start, never);
        QuestRules.QuestView linked = b.quest("n1").orElseThrow();
        assertEquals("Start", linked.chapter());
        assertEquals(2, b.chapters().get(0).quests());
        noSecret(b);
    }

    @Test
    void aQuestShowsOnceInItsOwnChapterEvenWhenAnEarlierChapterLinksIt() {
        Chapter first = new Chapter("c1", "First", false, List.of(q("a").build()), List.of("b", "x"));
        Chapter second = new Chapter("c2", "Second", false, List.of(q("b").build()), List.of());
        Chapter never = new Chapter("n", "Never", true, List.of(q("x").build()), List.of());
        Book b = apply(first, second, never);
        assertEquals(List.of("a", "x", "b"), b.quests().stream().map(QuestRules.QuestView::id).toList());
        assertEquals("Second", b.quest("b").orElseThrow().chapter());
        assertEquals(List.of(2, 1), b.chapters().stream().map(QuestRules.ChapterView::quests).toList());
    }

    @Test
    void aLinkToAHiddenQuestShowsNothing() {
        Chapter other = chapter("o", "Other", q("o1"), q("s").title("SECRET").hidden());
        Chapter start = new Chapter("c", "Start", false, List.of(q("a").build()), List.of("s"));
        Book b = apply(start, other);
        assertTrue(b.quest("s").isEmpty());
        assertEquals(1, b.chapters().get(0).quests());
        noSecret(b);
    }

    @Test
    void aChapterOfOnlyALinkToAHiddenQuestIsLeftOut() {
        Chapter other = chapter("o", "Other", q("o1"), q("s").title("SECRET").hidden());
        Chapter links = new Chapter("l", "SECRET links", false, List.of(), List.of("s"));
        Book b = apply(other, links);
        assertEquals(List.of("Other"), b.chapters().stream().map(QuestRules.ChapterView::title).toList());
        noSecret(b);
    }

    @Test
    void statusFollowsTheBook() {
        Book b = apply(chapter("c", "C", q("done").done(), q("going").started(), q("new"), q("deps").locked(Lock.DEPENDENCIES),
                q("wait").locked(Lock.COOLDOWN)));
        assertEquals(Status.COMPLETED, b.quest("done").orElseThrow().status());
        assertEquals(Status.IN_PROGRESS, b.quest("going").orElseThrow().status());
        assertEquals(Status.AVAILABLE, b.quest("new").orElseThrow().status());
        assertEquals(Status.LOCKED, b.quest("deps").orElseThrow().status());
        assertEquals(Lock.DEPENDENCIES, b.quest("deps").orElseThrow().locked());
        assertEquals(Lock.COOLDOWN, b.quest("wait").orElseThrow().locked());
        assertNull(b.quest("new").orElseThrow().locked());
    }

    @Test
    void detailsAreHiddenUntilStartableWhenTheQuestSaysSo() {
        Q quest = q("a").text("Sub", "guide:SECRET", "SECRET text").tasks(task("SECRET task", false)).rewards(reward("SECRET reward"))
                .hideDetails().locked(Lock.DEPENDENCIES);
        Book b = apply(chapter("c", "C", quest));
        QuestRules.QuestView v = b.quest("a").orElseThrow();
        assertNull(v.details());
        assertEquals("Sub", v.subtitle());  // the book's tooltip shows it
        noSecret(b);

        quest.lock = null;
        assertNotNull(apply(chapter("c", "C", quest)).quest("a").orElseThrow().details());
    }

    @Test
    void textIsHiddenUntilCompleteButTheSubtitleIsNot() {
        Q quest = q("a").text("Sub", "guide:SECRET", "SECRET text").hideText();
        QuestRules.Details d = apply(chapter("c", "C", quest)).quest("a").orElseThrow().details();
        assertTrue(d.textHidden() && d.description().isEmpty());
        assertNull(d.guidePage());
        noSecret(apply(chapter("c", "C", quest)));

        QuestRules.Details after = apply(chapter("c", "C", quest.done())).quest("a").orElseThrow().details();
        assertEquals(List.of("SECRET text"), after.description());
        assertEquals("guide:SECRET", after.guidePage());
    }

    @Test
    void sequentialTasksShowOnlyUpToTheFirstNotDone() {
        Q quest = q("a").sequential().tasks(task("one", true), task("two", false), task("SECRET three", false));
        QuestRules.Details d = apply(chapter("c", "C", quest)).quest("a").orElseThrow().details();
        assertEquals(List.of("one", "two"), d.tasks().stream().map(QuestRules.TaskView::title).toList());
        noSecret(apply(chapter("c", "C", quest)));
    }

    @Test
    void hiddenProgressNumbersAreLeftOut() {
        Q quest = q("a").tasks(new Task("ftbquests:custom", "t", 3, 7, false, true, null));
        QuestRules.TaskView t = apply(chapter("c", "C", quest)).quest("a").orElseThrow().details().tasks().get(0);
        assertNull(t.progress());
        assertNull(t.goal());
    }

    @Test
    void blockedAndInvisibleRewardsAreLeftOut() {
        Reward blocked = new Reward("ftbquests:item", "SECRET blocked", false, false, true, false, null);
        Reward invisible = new Reward("ftbquests:command", "SECRET invisible", false, false, false, true, null);
        Reward random = new Reward("ftbquests:random", "Loot", false, false, false, false, List.of("Diamond [10%]"));
        Book b = apply(chapter("c", "C", q("a").rewards(blocked, invisible, random)));
        List<QuestRules.RewardView> r = b.quest("a").orElseThrow().details().rewards();
        assertEquals(1, r.size());
        assertEquals(List.of("Diamond [10%]"), r.get(0).tableEntries());
        noSecret(b);
    }

    @Test
    void hiddenDependenciesAreNotNamedOrCounted() {
        Chapter never = new Chapter("n", "SECRET chapter", true, List.of(q("n1").title("SECRET n1").build()), List.of("x"));
        Book b = apply(chapter("c", "C", q("a"), q("s").title("SECRET").hidden(), q("b").deps("a", "s", "n1", "missing")), never);
        assertEquals(List.of(new QuestRules.Ref("a", "a")), b.quest("b").orElseThrow().details().dependencies());
        noSecret(b);
    }

    @Test
    void aQuestFromANeverShownChapterIsNotNamedAsADependencyEvenWhenLinked() {
        Chapter never = new Chapter("n", "Hidden chapter", true, List.of(q("n1").title("Linked").build()), List.of());
        Chapter start = new Chapter("c", "Start", false, List.of(q("a").deps("n1").build()), List.of("n1"));
        Book b = apply(start, never);
        assertTrue(b.quest("n1").isPresent());  // the link shows it
        assertTrue(b.quest("a").orElseThrow().details().dependencies().isEmpty());  // as the book's dependency list (isSearchable)
    }

    @Test
    void searchMatchesOnlyWhatTheBookShowsAndHiddenQuestsDoNotChangeResults() {
        Q hiddenText = q("t").title("Plain").text("", "", "SECRET dirt").hideText();
        Q hiddenDetails = q("d").title("Locked").text("", "", "SECRET dirt").hideDetails().locked(Lock.DEPENDENCIES);
        Chapter c = chapter("c1", "Start", q("a").title("Get dirt"), q("b").title("Other").text("", "", "needs dirt"), hiddenText,
                hiddenDetails, q("s").title("SECRET dirt").hidden());
        Book b = apply(c, chapter("c2", "Later", q("e").title("Dirt again").done()));
        assertEquals(List.of("a", "b", "e"), b.find(null, "", "DIRT").stream().map(QuestRules.QuestView::id).toList());
        assertEquals(List.of("a", "b"), b.find(null, "start", "dirt").stream().map(QuestRules.QuestView::id).toList());
        assertEquals(List.of("e"), b.find(Status.COMPLETED, "c2", "").stream().map(QuestRules.QuestView::id).toList());
        assertEquals(List.of("d"), b.find(Status.LOCKED, "", "").stream().map(QuestRules.QuestView::id).toList());
        assertEquals(5, b.find(null, "", "").size());
        assertTrue(b.find(null, "no such chapter", "").isEmpty());
        assertTrue(b.find(null, "", "secret").isEmpty());
    }

    @Test
    void rewardsToClaimCountsOnlyRewardsTheBookShows() {
        Reward open = reward("Bread");
        Reward claimed = new Reward("ftbquests:item", "Done", false, true, false, false, null);
        Reward invisible = new Reward("ftbquests:command", "SECRET", false, false, false, true, null);
        Book b = apply(chapter("c", "C", q("a").done().rewards(open), q("b").done().rewards(claimed, invisible), q("c").rewards(open)));
        assertTrue(b.quest("a").orElseThrow().rewardsToClaim());
        assertFalse(b.quest("b").orElseThrow().rewardsToClaim());
        assertFalse(b.quest("c").orElseThrow().rewardsToClaim());  // not completed yet
    }
}
