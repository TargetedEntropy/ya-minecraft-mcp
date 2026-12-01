package dev.yamc.mcp.recipe;

import dev.yamc.mcp.platform.Platform;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * An ingredient, the same on every Minecraft version: the items it accepts, and for loader custom ingredients their type.
 * An empty cell of a shaped recipe is not one: see {@link RecipeView#slots}.
 */
public record Ing(List<Item> options, @Nullable Platform.CustomIngredient custom, Match match) {
    /** What an ingredient accepts: the game's own ingredient, or what the recipe book shows of it. */
    public interface Match {
        boolean accepts(ItemStack stack);

        /** The tags it accepts ("#namespace:path"). */
        List<String> tags();
    }

    /**
     * Whether no item can be used for it, such as a tag that is empty in this pack: the recipe cannot be used. A custom
     * ingredient that lists no items may still accept some.
     */
    public boolean matchesNothing() {
        return options.isEmpty() && custom == null;
    }

    public boolean accepts(ItemStack stack) {
        return match.accepts(stack);
    }

    /** The tags this ingredient accepts ("#namespace:path"); computed on demand. */
    public List<String> tags() {
        return custom != null ? List.of() : match.tags();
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
