package dev.yamc.mcp.tools;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.Locale;

/**
 * mouse_click, mouse_scroll and mouse_move: the mouse on the open screen at GUI coordinates, for screens that draw their own
 * content (item grids, lists, maps) without widgets for widget_click. Client thread.
 */
final class MouseTools {
    private MouseTools() {}

    private enum Button {
        LEFT, RIGHT, MIDDLE;

        /** The game's number for it, which differs between versions (left is 1 from 26.3). */
        int code() {
            return switch (this) {
                case LEFT -> InputConstants.MOUSE_BUTTON_LEFT;
                case RIGHT -> InputConstants.MOUSE_BUTTON_RIGHT;
                case MIDDLE -> InputConstants.MOUSE_BUTTON_MIDDLE;
            };
        }
    }

    private static final String COORDINATES = "x and y are GUI coordinates, as in screen_widgets (which also gives the screen's "
            + "width and height); from a screenshot W pixels wide, x = pixel x * width / W, and the same for y.";

    static void register(ToolRegistry r) {
        r.add(Gates.action(Tool.destructive("mouse_click")).title("Mouse click")
                .desc("Clicks the open screen at a point like a player's mouse (moving it there first), for screens that draw "
                        + "their own content, such as item grids or lists, where widget_click has no widget. " + COORDINATES
                        + " Waits for the server, then returns handled, confirmed and what changed (the screen, the carried item, "
                        + "container slots).")
                .schema(at(Schema.of()).choice("button", "left (default), right or middle.", Button.class))
                .anyThread()
                .handler(MouseTools::click));

        r.add(Gates.action(Tool.destructive("mouse_scroll")).title("Mouse scroll")
                .desc("Scrolls the mouse wheel over a point of the open screen, e.g. to scroll a list or an item grid. "
                        + COORDINATES + " Returns whether the screen handled it.")
                .schema(at(Schema.of()).number("amount", "Notches to scroll: positive is up / away from you (default 1).")
                        .number("horizontal", "Notches to scroll sideways, positive is left (default 0)."))
                .handler(MouseTools::scroll));

        r.add(Gates.action(Tool.changing("mouse_move")).title("Mouse move")
                .desc("Moves the mouse over a point of the open screen without clicking, e.g. to show a tooltip or a hover effect "
                        + "(take a screenshot next). " + COORDINATES + " Moving the real mouse moves it again.")
                .schema(at(Schema.of()))
                .handler(a -> {
                    Point p = Point.of(a);
                    Mc.moveMouse(Ctx.mc(), p.screen(), p.x(), p.y());
                    return ToolResult.json(p.json());
                }));
    }

    private static Schema at(Schema s) {
        return s.reqNumber("x", "X in GUI coordinates.").reqNumber("y", "Y in GUI coordinates.");
    }

    /** A point on the open screen. */
    private record Point(Screen screen, double x, double y) {
        /** Client thread. */
        static Point of(Args a) {
            Screen s = ClientDevTools.screen();
            double x = a.reqDbl("x"), y = a.reqDbl("y");
            if (x < 0 || y < 0 || x > s.width || y > s.height)
                throw new ToolException("(" + x + ", " + y + ") is outside the screen, which is " + s.width + " x " + s.height + ".");
            return new Point(s, x, y);
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("screen", screen.getClass().getName());
            return o;
        }
    }

    private static ToolResult click(Args a) throws Exception {
        Button button = a.choice("button", Button.LEFT);
        return ToolResult.json(Ticker.run(() -> {
            Point p = Point.of(a);
            Minecraft mc = Ctx.mc();
            return Effects.observe(ClientDevTools::screenState, () -> {
                Mc.moveMouse(mc, p.screen(), p.x(), p.y());
                JsonObject o = p.json();
                o.addProperty("button", button.name().toLowerCase(Locale.ROOT));
                o.addProperty("handled", Mc.click(p.screen(), p.x(), p.y(), button.code()));
                Screen now = Mc.screen(mc);
                o.addProperty("screen_after", now == null ? "none" : now.getClass().getName());
                return o;
            }, 0); // a screen changes at once, and container slots once the server has answered
        }, 15_000));
    }

    private static ToolResult scroll(Args a) {
        Point p = Point.of(a);
        double amount = a.dbl("amount", 1), horizontal = a.dbl("horizontal", 0);
        Mc.moveMouse(Ctx.mc(), p.screen(), p.x(), p.y());
        JsonObject o = p.json();
        o.addProperty("handled", p.screen().mouseScrolled(p.x(), p.y(), horizontal, amount));
        return ToolResult.json(o);
    }
}
