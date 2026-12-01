package dev.yamc.mcp.recipe;

import java.util.List;

/** Where a set of recipes is from, and what is true of all of them. */
public enum Origin {
    INTEGRATED_SERVER("integrated_server", true, true, List.of()),
    /** Sent by the server, up to 1.21.1. */
    SYNCED("client", true, true, List.of()),
    /** See {@link RecipeBook}. */
    RECIPE_BOOK("recipe_book", false, false, List.of(
            "From the recipe book: only recipes this player has unlocked, as servers do not send the others. A recipe that is not found may still exist.",
            "Ids that start with " + BookNames.NAMESPACE + ": are made from what each recipe contains. They work with these tools, but are not the server's recipe ids.",
            "Only the items are known, not what kind of recipe it is, so any of them may have other rules (such as keeping an item's data, or rules of a mod). "
                    + "Brewing, some special recipes and many modded machine recipes are not in the recipe book."));

    private final String id;
    private final boolean everyRecipe;
    private final boolean realIds;
    private final List<String> limits;

    Origin(String id, boolean everyRecipe, boolean realIds, List<String> limits) {
        this.id = id;
        this.everyRecipe = everyRecipe;
        this.realIds = realIds;
        this.limits = limits;
    }

    /** As shown to the model. */
    public String id() {
        return id;
    }

    /** Whether a recipe that is not here does not exist. */
    public boolean hasEveryRecipe() {
        return everyRecipe;
    }

    /** Whether the ids are the server's. */
    public boolean hasRealIds() {
        return realIds;
    }

    /** What to know about all of its recipes, to be shown with them. */
    public List<String> limits() {
        return limits;
    }
}
