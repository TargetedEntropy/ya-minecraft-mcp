package dev.yamc.mcp.planning;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnvilPlannerTest {
    private static List<AnvilPlanner.Book<String>> books(int... values) {
        List<AnvilPlanner.Book<String>> out = new ArrayList<>();
        for (int i = 0; i < values.length; i++) out.add(new AnvilPlanner.Book<>("e" + i, values[i]));
        return out;
    }

    @Test
    void oneBookCostsTheRepairCostsAndItsValue() {
        var p = AnvilPlanner.plan(3, books(5));
        assertEquals(List.of(new AnvilPlanner.Step<>(true, List.of(), List.of("e0"), 8)), p.steps());
        assertEquals(8, p.totalCost());
        assertEquals(7, p.finalRepairCost());
    }

    @Test
    void twoCheapBooksGoOnTheItemOneAfterTheOther() {
        var p = AnvilPlanner.plan(0, books(1, 1));
        assertEquals(3, p.totalCost()); // 1, then 1 + 1; joining the books first costs 1, then 1 + 2
        assertTrue(p.steps().stream().allMatch(AnvilPlanner.Step::ontoItem));
    }

    @Test
    void manyBooksAreGroupedSoThatRepairCostsStayLow() {
        var p = AnvilPlanner.plan(0, books(1, 1, 1, 1));
        assertEquals(10, p.totalCost()); // one after another costs 1 + 2 + 4 + 8 = 15
        assertEquals(p.totalCost(), p.steps().stream().mapToInt(AnvilPlanner.Step::cost).sum());
        assertEquals(List.of("e0", "e1", "e2", "e3"), p.steps().stream().filter(AnvilPlanner.Step::ontoItem)
                .flatMap(s -> s.right().stream()).sorted().toList());
    }

    @Test
    void everyStepStaysBelowTooExpensive() {
        assertNull(AnvilPlanner.plan(31, books(9)));
        var p = AnvilPlanner.plan(0, books(10, 10, 10, 10, 10, 10, 10));
        assertTrue(p.steps().stream().allMatch(s -> s.cost() < AnvilPlanner.TOO_EXPENSIVE), p.toString());
    }

    @Test
    void noBooksIsNothingToDo() {
        assertEquals(new AnvilPlanner.Plan<String>(List.of(), 0, 5), AnvilPlanner.plan(5, books()));
    }
}
