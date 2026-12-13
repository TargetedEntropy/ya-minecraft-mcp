package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.Regs;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.ClientThread;
import dev.yamc.mcp.util.IntegratedServer;
import dev.yamc.mcp.util.Json;
import dev.yamc.mcp.util.MapGrid;
import dev.yamc.mcp.util.Png;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import org.jetbrains.annotations.Nullable;

import java.util.Base64;
import java.util.Optional;

/** Reading a map the player holds. */
final class MapTools {
    private MapTools() {}

    private static final int SIZE = 128;
    private static final int IMAGE_SCALE = 4;

    static void register(ToolRegistry r) {
        r.add(Tool.reading("map_read", Tool.From.BOTH).title("Read a map")
                .desc("Reads the filled map the player holds (main hand, else offhand): the area it covers in blocks, how much of it is "
                        + "explored, and its markers (players, banners, structures, frames) at world coordinates. Only what the map has drawn so "
                        + "far; markers' names are text from the game. Servers do not tell clients where a map is: in singleplayer or a LAN world "
                        + "you host it is read from the server, elsewhere it is worked out from the player's own marker (where=estimated), and "
                        + "without that only map pixels are given. With image=true, also the map as a picture (each map pixel " + IMAGE_SCALE + "x"
                        + IMAGE_SCALE + ", north up, unexplored parts transparent).")
                .schema(Schema.of().bool("image", "Also return the map as a picture (default false)."))
                .anyThread()
                .handler(a -> read(a.bool("image", false))));
    }

    /** Where a map's center is in the world. */
    private record Center(int x, int z, String where) {}

    private static ToolResult read(boolean image) throws Exception {
        MapId id = ClientThread.call(() -> {
            LocalPlayer p = Ctx.player();
            ItemStack stack = p.getMainHandItem().has(DataComponents.MAP_ID) ? p.getMainHandItem() : p.getOffhandItem();
            if (!stack.has(DataComponents.MAP_ID)) throw new ToolException("The player holds no filled map. Hold one in either hand.");
            return stack.get(DataComponents.MAP_ID);
        });
        // Maps are kept with the overworld, whichever dimension they show.
        Optional<int[]> server = IntegratedServer.callIfPresent(s -> {
            MapItemSavedData d = MapItem.getSavedData(id, s.overworld());
            return d == null ? new int[0] : new int[]{d.centerX, d.centerZ};
        });
        JsonObject o = ClientThread.call(() -> {
            LocalPlayer p = Ctx.player();
            MapItemSavedData data = MapItem.getSavedData(id, p.level());
            if (data == null) throw new ToolException("The map's contents have not arrived from the server yet. Hold it for a moment and ask again.");
            Center center = server.filter(c -> c.length == 2).map(c -> new Center(c[0], c[1], "server"))
                    .orElseGet(() -> fromPlayerMarker(data, p));
            return describe(id, data, center, image);
        });
        if (!image) return ToolResult.json(o);
        String picture = o.remove("png").getAsString();
        return new ToolResult().image(picture, "image/png").text(o.toString());
    }

    /**
     * A map's center from the player's own marker: maps are laid on a grid, so the player's position on one says which. Null
     * if the player is not on it, or no marker is where the player would be.
     */
    @Nullable
    private static Center fromPlayerMarker(MapItemSavedData data, LocalPlayer p) {
        if (p.level().dimension() != data.dimension) return null;
        int cx = MapGrid.center(p.getBlockX(), data.scale), cz = MapGrid.center(p.getBlockZ(), data.scale);
        for (MapDecoration d : data.getDecorations()) {
            if (!d.type().is(net.minecraft.world.level.saveddata.maps.MapDecorationTypes.PLAYER)) continue;
            int mx = (int) Math.round(2.0 * (p.getX() - cx) / (1 << data.scale)), mz = (int) Math.round(2.0 * (p.getZ() - cz) / (1 << data.scale));
            if (Math.abs(d.x() - mx) <= 1 && Math.abs(d.y() - mz) <= 1) return new Center(cx, cz, "estimated");
        }
        return null;
    }

    private static JsonObject describe(MapId id, MapItemSavedData data, @Nullable Center center, boolean image) {
        int perPixel = 1 << data.scale, half = SIZE * perPixel / 2;
        JsonObject o = new JsonObject();
        o.addProperty("map_id", id.id());
        o.addProperty("dimension", Regs.id(data.dimension).toString());
        o.addProperty("scale", data.scale);
        o.addProperty("blocks_per_pixel", perPixel);
        if (center != null) {
            JsonObject area = new JsonObject();
            area.addProperty("min_x", center.x - half);
            area.addProperty("min_z", center.z - half);
            area.addProperty("max_x", center.x + half - 1);
            area.addProperty("max_z", center.z + half - 1);
            o.add("area", area);
            o.addProperty("where", center.where);
        } else {
            o.addProperty("where", "unknown");
            o.addProperty("note", "Where this map is cannot be told here: the server does not say, and the player is not on it. Markers are "
                    + "given in map pixels (0 to 127, north up).");
        }
        if (data.locked) o.addProperty("locked", true);
        int explored = 0;
        for (byte b : data.colors) if (b != 0) explored++;
        o.addProperty("explored_percent", Json.round(100.0 * explored / data.colors.length));
        o.add("markers", Json.array(data.getDecorations(), d -> marker(d, center, perPixel)));
        if (image) {
            int[] argb = new int[SIZE * SIZE];
            for (int i = 0; i < argb.length; i++) argb[i] = color(data.colors[i] & 0xFF);
            byte[] png = Png.encode(SIZE * IMAGE_SCALE, SIZE * IMAGE_SCALE, Png.scale(SIZE, SIZE, argb, IMAGE_SCALE));
            o.addProperty("png", Base64.getEncoder().encodeToString(png));
        }
        return o;
    }

    /** A marker at world coordinates, or else in map pixels: the map keeps them in half pixels from its center. */
    private static JsonObject marker(MapDecoration d, @Nullable Center center, int perPixel) {
        JsonObject j = new JsonObject();
        j.addProperty("type", d.type().unwrapKey().map(k -> Regs.id(k).toString()).orElse("unknown"));
        d.name().ifPresent(n -> j.addProperty("name", n.getString()));
        if (center != null) {
            j.addProperty("x", center.x + d.x() * perPixel / 2);
            j.addProperty("z", center.z + d.y() * perPixel / 2);
        } else {
            j.addProperty("pixel_x", (d.x() + 128) / 2);
            j.addProperty("pixel_z", (d.y() + 128) / 2);
        }
        j.addProperty("facing_degrees", d.rot() * 360 / 16);
        return j;
    }

    /** The ARGB color of a map pixel: a base color, made darker by one of four amounts. 0 is unexplored. */
    private static int color(int packed) {
        if (packed == 0) return 0;
        MapColor base = MapColor.byId(packed >> 2);
        if (base == MapColor.NONE) return 0;
        int m = MapColor.Brightness.byId(packed & 3).modifier;
        int r = (base.col >> 16 & 0xFF) * m / 255, g = (base.col >> 8 & 0xFF) * m / 255, b = (base.col & 0xFF) * m / 255;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }
}
