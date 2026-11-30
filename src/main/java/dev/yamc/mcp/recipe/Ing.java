package dev.yamc.mcp.recipe;

import dev.yamc.mcp.platform.Platform;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * An ingredient, the same on every Minecraft version: the items it accepts, and for loader custom ingredients their type.
 * An empty cell of a shaped recipe is not one: see {@link RecipeView#slots}.
 */
public record Ing(List<Item> options, @Nullable Platform.CustomIngredient custom, Ingredient source) {

    /**
     * Whether no item can be used for it, such as a tag that is empty in this pack: the recipe cannot be used. A custom
     * ingredient that lists no items may still accept some.
     */
    public boolean matchesNothing() {
        return options.isEmpty() && custom == null;
    }

    public boolean accepts(ItemStack stack) {
        return source.test(stack);
    }

    /** The tags this ingredient accepts ("#namespace:path"); computed on demand from its codec. */
    public List<String> tags() {
        return custom != null ? List.of() : Recipes.tags(source);
    }

    /** Identity by options, for grouping equal ingredients. */
    public String signature() {
        StringBuilder b = new StringBuilder();
        if (custom != null) b.append("custom:").append(custom.identity()).append(';');
        else if (options.isEmpty()) b.append("nothing:").append(tags()).append(';');
        options.stream().map(i -> BuiltInRegistries.ITEM.getKey(i).toString()).sorted().forEach(x -> b.append(x).append(','));
        return b.toString();
    }
}
