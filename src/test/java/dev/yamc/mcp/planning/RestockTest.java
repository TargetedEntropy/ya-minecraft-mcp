package dev.yamc.mcp.planning;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RestockTest {
    private static final List<Restock.Want<String>> WANTS = List.of(new Restock.Want<>("torch", 64), new Restock.Want<>("food", 32));

    @Test
    void takesWhatIsShortAsFarAsTheContainerHasIt() {
        assertEquals(List.of(new Restock.Move<>("torch", 54, false), new Restock.Move<>("food", 5, false)),
                Restock.moves(WANTS, Map.of("torch", 10), Map.of("torch", 100, "food", 5), false));
    }

    @Test
    void putsExtrasAwayFirstAndOnlyWhenAsked() {
        Map<String, Integer> carried = Map.of("torch", 70, "food", 0);
        Map<String, Integer> container = Map.of("food", 64);
        assertEquals(List.of(new Restock.Move<>("food", 32, false)), Restock.moves(WANTS, carried, container, false));
        assertEquals(List.of(new Restock.Move<>("torch", 6, true), new Restock.Move<>("food", 32, false)),
                Restock.moves(WANTS, carried, container, true));
    }

    @Test
    void nothingMovesWhenAmountsAreRightOrTheContainerHasNone() {
        assertEquals(List.of(), Restock.moves(WANTS, Map.of("torch", 64), Map.of(), true));
    }
}
