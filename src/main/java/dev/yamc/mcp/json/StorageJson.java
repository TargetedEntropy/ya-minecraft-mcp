package dev.yamc.mcp.json;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.platform.Platform;
import dev.yamc.mcp.util.Json;
import net.minecraft.core.HolderLookup;

/** JSON for the items, fluids and energy that a block exposes. */
public final class StorageJson {
    private StorageJson() {}

    /** @param empty whether to include empty slots and tanks */
    public static JsonObject of(Platform.Storage st, boolean empty, HolderLookup.Provider regs) {
        JsonObject o = new JsonObject();
        if (st.items() != null) {
            JsonArray slots = new JsonArray();
            for (int i = 0; i < st.items().size(); i++) {
                Platform.Slot slot = st.items().get(i);
                if (!empty && slot.amount() == 0) continue;
                JsonObject x = new JsonObject();
                x.addProperty("slot", i);
                if (slot.amount() > 0) x.add("item", Stacks.json(slot.stack(), false, regs));
                x.addProperty("amount", slot.amount());
                x.addProperty("capacity", slot.capacity());
                slots.add(x);
            }
            JsonObject items = new JsonObject();
            items.addProperty("slot_count", st.items().size());
            items.add("slots", slots);
            o.add("items", items);
        }
        if (st.fluids() != null) {
            JsonArray tanks = new JsonArray();
            for (int i = 0; i < st.fluids().size(); i++) {
                Platform.Tank t = st.fluids().get(i);
                if (!empty && t.amount() == 0) continue;
                JsonObject x = new JsonObject();
                x.addProperty("tank", i);
                if (t.fluid() != null) x.addProperty("fluid", t.fluid().toString());
                x.addProperty("amount", t.amount());
                x.addProperty("capacity", t.capacity());
                x.addProperty("buckets", Json.round((double) t.amount() / st.fluidPerBucket()));
                tanks.add(x);
            }
            JsonObject fluids = new JsonObject();
            fluids.addProperty("tank_count", st.fluids().size());
            fluids.addProperty("unit_per_bucket", st.fluidPerBucket());
            fluids.add("tanks", tanks);
            o.add("fluids", fluids);
        }
        if (st.energy() != null) {
            JsonObject e = new JsonObject();
            e.addProperty("stored", st.energy().stored());
            e.addProperty("capacity", st.energy().capacity());
            o.add("energy", e);
        }
        return o;
    }
}
