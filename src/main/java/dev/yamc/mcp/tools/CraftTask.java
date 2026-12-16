package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import dev.yamc.mcp.json.Stacks;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.recipe.Ing;
import dev.yamc.mcp.recipe.RecipeView;
import dev.yamc.mcp.tasks.Clearing;
import dev.yamc.mcp.tasks.Guard;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Crafts a recipe in the open crafting grid. For each craft: fill the grid, wait for the server to show the result, take
 * it if it is the expected item, check that it arrived, and clear what is left in the grid.
 */
final class CraftTask extends SlotTask {
    /** How long the server gets to show the result: 5 seconds, as it can pause for a moment. Usually takes a tick or two. */
    private static final int RESULT_TICKS = 100;

    private record Cell(Slot slot, Ing ingredient) {}

    private final ItemStack expected;
    private final int crafts;
    private final List<Slot> grid;
    private final Slot result;
    private final List<Cell> cells;
    private final int before;
    private int done;
    private int made;
    /** Takes of a result left that the server undid, as it may when it is slow or the grid was out of step. */
    private int retakes = 2;
    /** Whether the grid held items from before, which were put away first. */
    private final boolean clearedFirst;

    CraftTask(Guard guard, RecipeView recipe, int crafts) {
        super(guard);
        this.crafts = crafts;
        expected = recipe.result();
        grid = menu.slots.stream().filter(s -> s.container instanceof CraftingContainer).toList();
        result = menu.slots.stream().filter(s -> s instanceof ResultSlot).findFirst().orElse(null);
        if (grid.isEmpty() || result == null) throw new ToolException("No crafting grid is open. Open a crafting table, or close the screen to use the 2x2 grid.");
        cells = layOut(recipe, ((CraftingContainer) grid.get(0).container).getWidth());
        clearedFirst = grid.stream().anyMatch(Slot::hasItem);
        before = countResult();
    }

    /** Which slot each ingredient goes in. */
    private List<Cell> layOut(RecipeView recipe, int width) {
        List<Cell> out = new ArrayList<>();
        if (recipe.shaped()) {
            if (recipe.width() > width || recipe.height() > grid.size() / width) throw tooSmall();
            for (int i = 0; i < recipe.slots().size(); i++) {
                Slot slot = grid.get(i / recipe.width() * width + i % recipe.width());
                recipe.slots().get(i).ifPresent(ing -> out.add(new Cell(slot, ing)));
            }
        } else {
            List<RecipeView.ItemInput> inputs = recipe.itemInputs();
            if (inputs.size() > grid.size()) throw tooSmall();
            for (int i = 0; i < inputs.size(); i++) out.add(new Cell(grid.get(i), inputs.get(i).items()));
        }
        return out;
    }

    private static ToolException tooSmall() {
        return new ToolException("This recipe does not fit in the open grid. Open a crafting table.");
    }

    private int countResult() {
        return count(inventory(), expected.getItem());
    }

    @Override
    protected List<Slot> temporarySlots() {
        return grid;
    }

    // ------------------------------------------------------------------ phases

    @Override
    protected Phase begin() {
        // As a player does: what an earlier craft left in the grid (the 2x2 one stays filled while no screen is open) is put away.
        return clearedFirst ? clearGrid(clearing(), "the grid held items from before, and there is no room for them in the inventory") : fill(0);
    }

    /** Puts one item in each cell, from the given one on. What is held is kept for the next cell if it fits there too. */
    private Phase fill(int index) {
        return () -> {
            if (index == cells.size()) return awaitResult(Math.max(RESULT_TICKS, 3 * Effects.settleTicks()));
            Cell cell = cells.get(index);
            if (cell.slot.hasItem()) return stop("something else was put in the grid");
            ItemStack held = menu.getCarried();
            if (held.isEmpty()) {
                for (Slot s : inventory()) {
                    if (!s.hasItem() || !cell.ingredient.accepts(s.getItem())) continue;
                    pickUp(s);
                    return fill(index);
                }
                return stop("ingredients ran out");
            }
            if (!cell.ingredient.accepts(held)) return putDownThen(fill(index));
            click(cell.slot, 1, "pickup"); // one
            return index + 1 < cells.size() ? fill(index + 1) : putDownThen(fill(index + 1));
        };
    }

    /** The server works out the result. */
    private Phase awaitResult(int ticks) {
        return () -> {
            if (!result.hasItem()) return ticks > 0 ? awaitResult(ticks - 1) : stop("no result appeared in the grid (the recipe may have rules of its own, or the server may be slow)");
            if (!result.getItem().is(expected.getItem()))
                return stop("the grid would make " + result.getItem().getHoverName().getString() + " instead, so it was not taken");
            int had = countResult();
            click(result, 0, "quick_move"); // one craft: there is one of everything in the grid
            return confirmTake(had, Effects.settleTicks());
        };
    }

    /** The client shows the result as taken at once, but the server may undo it. */
    private Phase confirmTake(int had, int ticks) {
        return () -> {
            if (ticks > 0) return confirmTake(had, ticks - 1);
            int got = countResult() - had;
            if (got <= 0) {
                if (destination(inventory(), expected) == null) return stop("the result could not be taken: there is no room for it in the inventory");
                if (retakes-- > 0) return awaitResult(Math.max(RESULT_TICKS, 3 * Effects.settleTicks()));
                return stop("the result could not be taken: the server put it back in the grid");
            }
            made += got;
            done++;
            return clearGrid(clearing(), "what is left in the grid could not be cleared");
        };
    }

    /** What stays in the grid, such as empty buckets, would be in the way of the next craft. */
    private Phase clearGrid(Clearing clearing, String failed) {
        return () -> {
            if (clearing.click()) return clearGrid(clearing, failed);
            if (!menu.getCarried().isEmpty() || grid.stream().anyMatch(Slot::hasItem)) return stop(failed);
            return done == crafts ? done() : fill(0);
        };
    }

    // ------------------------------------------------------------------

    @Override
    protected boolean report(JsonObject o) {
        o.addProperty("crafts_wanted", crafts);
        o.addProperty("crafts_done", done);
        o.add("result", Stacks.json(expected.copyWithCount(1), false, player.registryAccess()));
        o.addProperty("made", made);
        o.addProperty("in_inventory_before", before);
        o.addProperty("in_inventory_now", countResult());
        if (grid.stream().anyMatch(Slot::hasItem)) o.addProperty("left_in_grid", true);
        if (clearedFirst) o.addProperty("cleared_grid_first", true);
        return done == crafts;
    }
}
