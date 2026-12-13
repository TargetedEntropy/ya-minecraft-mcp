package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Regs;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Brews one step in the open brewing stand: puts in bottles if it has none, blaze powder if it is out of fuel, and the
 * ingredient; waits until it is brewed; and can take the bottles out. Client thread.
 */
final class BrewTask extends MovingTask {
    /** Ticks for the stand to start after the ingredient is in. */
    private static final int START_TICKS = 40;

    private final BrewingStandMenu stand;
    private final List<Slot> bottles;
    private final Slot ingredientSlot, fuelSlot;
    private final Item ingredient;
    private final boolean take;
    private final JsonArray before;
    private boolean loaded, brewed;
    private @Nullable JsonArray after;

    /**
     * @param potion the potion that bottles from the inventory must hold, such as minecraft:water; only used if the
     *               stand has no bottles
     */
    BrewTask(Guard guard, Item ingredient, ResourceLocation potion, boolean take) {
        super(guard);
        if (!(menu instanceof BrewingStandMenu s)) throw new ToolException("The open screen is not a brewing stand. Open one first (interact use_on_block).");
        stand = s;
        this.ingredient = ingredient;
        this.take = take;
        bottles = List.of(menu.getSlot(0), menu.getSlot(1), menu.getSlot(2));
        ingredientSlot = menu.getSlot(3);
        fuelSlot = menu.getSlot(4);
        if (!ingredientSlot.mayPlace(new ItemStack(ingredient))) throw new ToolException(Regs.name(ingredient) + " is not a brewing ingredient.");
        if (ingredientSlot.hasItem() && !ingredientSlot.getItem().is(ingredient))
            throw new ToolException("The stand's ingredient slot holds " + Regs.name(ingredientSlot.getItem().getItem()) + ". Take it out first.");
        if (!ingredientSlot.hasItem() && SlotTask.count(inventory(), ingredient) == 0) throw new ToolException("The player carries no " + Regs.name(ingredient) + ".");
        List<Move> moves = new ArrayList<>();
        if (bottles.stream().noneMatch(Slot::hasItem)) {
            int carried = SlotTask.count(inventory(), b -> holds(b, potion));
            if (carried == 0) throw new ToolException("The stand has no bottles, and the player carries no bottle of " + potion
                    + " (a water bottle is minecraft:potion holding minecraft:water: fill glass bottles at water).");
            for (int i = 0; i < Math.min(3, carried); i++) moves.add(new Move(b -> holds(b, potion), 1, inventory(), List.of(bottles.get(i))));
        }
        if (stand.getFuel() == 0 && !fuelSlot.hasItem()) {
            if (SlotTask.count(inventory(), Items.BLAZE_POWDER) == 0) throw new ToolException("The stand is out of fuel, and the player carries no minecraft:blaze_powder.");
            moves.add(new Move(b -> b.is(Items.BLAZE_POWDER), 1, inventory(), List.of(fuelSlot)));
        }
        if (!ingredientSlot.hasItem()) moves.add(new Move(b -> b.is(ingredient), 1, inventory(), List.of(ingredientSlot)));
        before = contents();
        moves(moves);
    }

    private static boolean isBottle(ItemStack s) {
        return s.is(Items.POTION) || s.is(Items.SPLASH_POTION) || s.is(Items.LINGERING_POTION);
    }

    private static boolean holds(ItemStack s, ResourceLocation potion) {
        PotionContents contents = s.get(DataComponents.POTION_CONTENTS);
        return isBottle(s) && contents != null && contents.potion().filter(p -> p.is(potion)).isPresent();
    }

    /** What the stand's bottles hold now: an item and a potion each. */
    private JsonArray contents() {
        JsonArray out = new JsonArray();
        for (Slot slot : bottles) {
            ItemStack s = slot.getItem();
            if (s.isEmpty()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("item", Regs.name(s.getItem()));
            PotionContents contents = s.get(DataComponents.POTION_CONTENTS);
            if (contents != null) contents.potion().map(Holder::getRegisteredName).ifPresent(p -> o.addProperty("potion", p));
            out.add(o);
        }
        return out;
    }

    /** With take, the bottles go to the inventory when the task ends; an ingredient that was not used always does. */
    @Override
    protected List<Slot> temporarySlots() {
        List<Slot> slots = new ArrayList<>(List.of(ingredientSlot));
        if (take && brewed) slots.addAll(bottles);
        return slots;
    }

    @Override
    protected Phase afterMoves() {
        if (loaded) return done();
        loaded = true;
        return () -> start(START_TICKS);
    }

    private Phase start(int ticks) {
        if (stand.getBrewingTicks() > 0) {
            JsonArray loadedWith = contents();
            return () -> brewing(loadedWith);
        }
        return ticks > 0 ? () -> start(ticks - 1) : stop("nothing is brewing: " + Regs.name(ingredient) + " does nothing to these bottles (see brew_plan)");
    }

    /** Waits until the stand is done. It also stops, without a result, when something is taken out. */
    private Phase brewing(JsonArray loadedWith) {
        if (stand.getBrewingTicks() > 0) return () -> brewing(loadedWith);
        after = contents();
        if (after.equals(loadedWith)) return stop("the brewing was interrupted");
        brewed = true;
        return done();
    }

    @Override
    protected boolean report(JsonObject o) {
        o.addProperty("ingredient", Regs.name(ingredient));
        o.add("bottles_before", before);
        if (after != null) o.add("bottles_after", after);
        o.addProperty("fuel_left", stand.getFuel());
        if (brewed && !take) o.addProperty("note", "The bottles are still in the stand, for the next ingredient. Use take=true with the last one.");
        return brewed;
    }
}
