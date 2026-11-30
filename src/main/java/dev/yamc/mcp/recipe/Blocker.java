package dev.yamc.mcp.recipe;

import java.util.List;

/** Why a recipe cannot be used to work out what to craft. */
public record Blocker(Reason reason, List<String> details) {
    public enum Reason {
        NOT_FULLY_READ("not fully read"),
        NEEDS_FLUIDS("needs fluids, which are not planned"),
        NO_INPUTS("no item inputs could be read"),
        NOTHING_CERTAIN("makes no item for certain"),
        ONLY_BY_CHANCE("only makes it by chance");

        private final String text;

        Reason(String text) {
            this.text = text;
        }
    }

    Blocker(Reason reason) {
        this(reason, List.of());
    }

    /** As shown to the model. */
    @Override
    public String toString() {
        return details.isEmpty() ? reason.text : reason.text + ": " + String.join("; ", details);
    }
}
