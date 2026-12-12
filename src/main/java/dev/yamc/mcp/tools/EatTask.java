package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.McClient;
import dev.yamc.mcp.util.Regs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Eats carried food, one after another, until the player's hunger is at a level. Client thread. */
final class EatTask extends PhasedTask {
    static final int FULL = 20;
    private static final int MAX_EATEN = 16;
    /** Ticks to wait for the server to say what the food did. */
    private static final int FOOD_WAIT_TICKS = 20;
    /** Food that harms, moves the player or is too precious to eat without being asked to. */
    private static final Set<String> NOT_BY_ITSELF = Set.of("minecraft:rotten_flesh", "minecraft:spider_eye", "minecraft:pufferfish",
            "minecraft:poisonous_potato", "minecraft:chicken", "minecraft:suspicious_stew", "minecraft:chorus_fruit", "minecraft:golden_apple",
            "minecraft:enchanted_golden_apple");

    private final Minecraft mc = Ctx.mc();
    private final LocalPlayer player = Ctx.player();
    private final @Nullable Item item;
    private final int target;
    private final int foodBefore = food();
    private final int selectedBefore = Inventories.selected(player.getInventory());
    private final Map<Item, Integer> eaten = new LinkedHashMap<>();
    private final JsonObject result = new JsonObject();
    private @Nullable ItemUse use;
    /** The first time food came from the inventory: what was in the hand is where the food was. */
    private @Nullable Hands.Brought.Swapped swapped;

    /** @param item the food to eat, or null for the best that is carried */
    EatTask(Guard guard, @Nullable Item item, int target) {
        super(guard);
        this.item = item;
        this.target = target;
        if (McClient.screen(mc) != null) throw new ToolException("A screen is open. Close it first (close_screen).");
        if (player.isUsingItem()) throw new ToolException("The player is already using an item.");
        if (item == null && foodBefore >= target) throw new ToolException("The player is not hungry: food is " + foodBefore + " of " + FULL + ".");
        if (item != null && nutrition(new ItemStack(item)) < 0) throw new ToolException(Regs.name(item) + " is not food. For a potion, use use_item.");
        if (choose().isEmpty()) throw new ToolException(item != null ? "The player carries no " + Regs.name(item) + "."
                : "The player carries no food. (Some is only eaten when named with item: " + String.join(", ", NOT_BY_ITSELF.stream().sorted().toList()) + ".)");
    }

    private int food() {
        return player.getFoodData().getFoodLevel();
    }

    /** How much hunger a stack's item takes away, or -1 if it is not food. */
    private static int nutrition(ItemStack s) {
        FoodProperties food = s.get(DataComponents.FOOD);
        return food == null ? -1 : food.nutrition();
    }

    private boolean eats(ItemStack s) {
        return item != null ? s.is(item) : nutrition(s) >= 0 && !NOT_BY_ITSELF.contains(Regs.name(s.getItem()));
    }

    /** The food that fills the most without wasting any, or else the one that wastes the least. */
    private Optional<ItemStack> choose() {
        int missing = target - food();
        Comparator<ItemStack> best = Comparator.comparing((ItemStack s) -> nutrition(s) > missing)
                .thenComparingInt(s -> nutrition(s) > missing ? nutrition(s) : -nutrition(s));
        return Inventories.main(player.getInventory()).stream().filter(this::eats).min(best);
    }

    private int count() {
        return eaten.values().stream().mapToInt(Integer::intValue).sum();
    }

    @Override
    protected Phase begin() {
        return next();
    }

    private Phase next() {
        boolean wanted = item != null && eaten.isEmpty(); // a named food is eaten once even if the player is not hungry
        if (!wanted && food() >= target || count() >= MAX_EATEN) return done();
        Optional<ItemStack> food = choose();
        if (food.isEmpty()) return eaten.isEmpty() ? stop("the food is no longer carried") : done();
        Item chosen = food.get().getItem();
        Hands.Brought brought = Hands.bring(mc, player, s -> s.is(chosen));
        if (brought instanceof Hands.Brought.Missing) return stop("the food could not be taken in the hand");
        if (brought instanceof Hands.Brought.Swapped s && swapped == null) swapped = s;
        return wait(2, () -> eat(chosen)); // the server then knows what is in the hand
    }

    private Phase wait(int ticks, Phase then) {
        return ticks <= 0 ? then : () -> wait(ticks - 1, then);
    }

    private Phase eat(Item chosen) {
        if (!player.getMainHandItem().is(chosen)) return stop("the food is no longer in the hand");
        use = new ItemUse(mc, player, InteractionHand.MAIN_HAND, null);
        int before = food();
        if (use.start(result) != null) return stop("the game did not let the player eat " + Regs.name(chosen)
                + (before >= FULL ? ": the player is not hungry" : ""));
        return () -> chew(chosen, before);
    }

    private Phase chew(Item chosen, int before) {
        ItemUse.End end = use.tick();
        if (end == null) return () -> chew(chosen, before);
        if (end != ItemUse.End.USED_UP) return stop("eating " + Regs.name(chosen) + " took too long");
        eaten.merge(chosen, 1, Integer::sum);
        return digest(before, FOOD_WAIT_TICKS);
    }

    /** Waits for the server to say how hungry the player is now. */
    private Phase digest(int before, int ticks) {
        return food() != before || ticks <= 0 ? next() : () -> digest(before, ticks - 1);
    }

    @Override
    protected BooleanSupplier cleanUp() {
        return () -> {
            if (use != null) use.close();
            if (mc.player != player) return false;
            if (swapped != null) swapped.undo(mc, player);
            swapped = null;
            Inventories.select(player.getInventory(), selectedBefore);
            return false;
        };
    }

    @Override
    protected JsonObject report(@Nullable String stopped) {
        JsonObject o = new JsonObject();
        JsonArray items = new JsonArray();
        eaten.forEach((food, count) -> {
            JsonObject e = new JsonObject();
            e.addProperty("item", Regs.name(food));
            e.addProperty("count", count);
            items.add(e);
        });
        o.add("eaten", items);
        o.addProperty("food_before", foodBefore);
        o.addProperty("food_after", food());
        o.addProperty("health", Math.round(player.getHealth() * 10) / 10.0);
        o.addProperty("input_sent", true);
        o.addProperty("confirmed", !eaten.isEmpty() && (food() > foodBefore || item != null));
        if (stopped != null) o.addProperty("stopped", stopped);
        return o;
    }
}
