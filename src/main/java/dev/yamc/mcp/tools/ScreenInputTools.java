package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.McClient;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import dev.yamc.mcp.client.Ticker;
import dev.yamc.mcp.mcp.Args;
import dev.yamc.mcp.mcp.Schema;
import dev.yamc.mcp.mcp.Tool;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.mcp.ToolRegistry;
import dev.yamc.mcp.mcp.ToolResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Input on the open screen: its widgets (screen_widgets, widget_click), and the mouse at GUI coordinates (mouse_click,
 * mouse_scroll, mouse_move) for screens that draw their own content (item grids, lists, maps) without widgets. Client thread.
 */
final class ScreenInputTools {
    private ScreenInputTools() {}

    private static final int MAX_WIDGETS = 300;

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
        r.add(Tool.reading("screen_widgets", Tool.From.LOCAL).title("Screen widgets")
                .desc("The open screen (any mod GUI): its class, title and size, and every widget in it: class, position and size "
                        + "(GUI coordinates, as mouse_click / mouse_move take them), label, whether active/visible/focused/hovered, and "
                        + "text field contents. Each widget has an index for widget_click. Container slots are in open_container.")
                .handler(a -> ToolResult.json(screenWidgets())));

        r.add(Gates.action(Tool.destructive("widget_click")).title("Click / type in a widget").anyThread()
                .desc("Clicks a widget of the open screen by its index from screen_widgets (a left click at its center, through "
                        + "the screen like a real click), or with text, replaces a text field's contents.")
                .schema(Schema.of().reqStr("index", "Widget index from screen_widgets, e.g. 3 or 2.1.")
                        .str("text", "Set this text in a text field instead of clicking."))
                .handler(ScreenInputTools::widgetClick));

        r.add(Gates.action(Tool.destructive("mouse_click")).title("Mouse click")
                .desc("Clicks the open screen at a point like a player's mouse (moving it there first), for screens that draw "
                        + "their own content, such as item grids or lists, where widget_click has no widget. " + COORDINATES
                        + " Waits for the server, then returns handled, confirmed and what changed (the screen, the carried item, "
                        + "container slots).")
                .schema(at(Schema.of()).choice("button", "left (default), right or middle.", Button.class))
                .anyThread()
                .handler(ScreenInputTools::click));

        r.add(Gates.action(Tool.destructive("mouse_scroll")).title("Mouse scroll")
                .desc("Scrolls the mouse wheel over a point of the open screen, e.g. to scroll a list or an item grid. "
                        + COORDINATES + " Returns whether the screen handled it.")
                .schema(at(Schema.of()).number("amount", "Notches to scroll: positive is up / away from you (default 1).")
                        .number("horizontal", "Notches to scroll sideways, positive is left (default 0)."))
                .handler(ScreenInputTools::scroll));

        r.add(Gates.action(Tool.changing("mouse_move")).title("Mouse move")
                .desc("Moves the mouse over a point of the open screen without clicking, e.g. to show a tooltip or a hover effect "
                        + "(take a screenshot next). " + COORDINATES + " Moving the real mouse moves it again.")
                .schema(at(Schema.of()))
                .handler(a -> {
                    Point p = Point.of(a);
                    McClient.moveMouse(Ctx.mc(), p.screen(), p.x(), p.y());
                    return ToolResult.json(p.json());
                }));
    }

    private static Schema at(Schema s) {
        return s.reqNumber("x", "X in GUI coordinates.").reqNumber("y", "Y in GUI coordinates.");
    }

    /** A point on the open screen. Client thread. */
    private record Point(Screen screen, double x, double y) {
        /** The point the arguments give. */
        static Point of(Args a) {
            Screen s = ScreenInputTools.screen(); // not the record's own screen()
            double x = a.reqDbl("x"), y = a.reqDbl("y");
            if (x < 0 || y < 0 || x > s.width || y > s.height)
                throw new ToolException("(" + x + ", " + y + ") is outside the screen, which is " + s.width + " x " + s.height + ".");
            return new Point(s, x, y);
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("screen", McClient.screenName(screen));
            return o;
        }

        /** Clicks here: whether the screen handled it, and which screen is open after. */
        JsonObject click(Button button) {
            Minecraft mc = Ctx.mc();
            JsonObject o = json();
            o.addProperty("button", button.name().toLowerCase(Locale.ROOT));
            o.addProperty("handled", McClient.click(mc, screen, x, y, button.code()));
            o.addProperty("screen_after", McClient.screenName(McClient.screen(mc)));
            return o;
        }
    }

    private static ToolResult click(Args a) throws Exception {
        Button button = a.choice("button", Button.LEFT);
        return ToolResult.json(Ticker.run(() -> {
            Point p = Point.of(a);
            return Effects.observe(ScreenInputTools::screenState, () -> p.click(button), Effects.Watch.SCREEN);
        }, 15_000));
    }

    private static ToolResult scroll(Args a) {
        Point p = Point.of(a);
        double amount = a.dbl("amount", 1), horizontal = a.dbl("horizontal", 0);
        JsonObject o = p.json();
        o.addProperty("handled", McClient.scroll(Ctx.mc(), p.screen(), p.x(), p.y(), horizontal, amount));
        return ToolResult.json(o);
    }

    // ------------------------------------------------------------------ screen widgets

    private record Found(String index, GuiEventListener widget, int depth) {}

    /** The open screen; fails if there is none. */
    private static Screen screen() {
        Screen s = McClient.screen(Ctx.mc());
        if (s == null) throw new ToolException("No screen is open.");
        return s;
    }

    private static List<Found> widgets(Screen s) {
        List<Found> out = new ArrayList<>();
        collect(s.children(), "", 0, out);
        return out;
    }

    private static void collect(List<? extends GuiEventListener> children, String prefix, int depth, List<Found> out) {
        for (int i = 0; i < children.size() && out.size() < MAX_WIDGETS; i++) {
            GuiEventListener w = children.get(i);
            String index = prefix + i;
            out.add(new Found(index, w, depth));
            if (w instanceof ContainerEventHandler c && depth < 4) collect(c.children(), index + ".", depth + 1, out);
        }
    }

    private static JsonObject screenWidgets() {
        Screen s = screen();
        JsonObject o = new JsonObject();
        o.addProperty("screen", s.getClass().getName());
        o.addProperty("title", s.getTitle().getString());
        o.addProperty("width", s.width);
        o.addProperty("height", s.height);
        JsonArray arr = new JsonArray();
        for (Found f : widgets(s)) {
            JsonObject w = new JsonObject();
            w.addProperty("index", f.index());
            w.addProperty("class", f.widget().getClass().getName());
            if (f.widget() instanceof AbstractWidget aw) {
                w.addProperty("x", aw.getX());
                w.addProperty("y", aw.getY());
                w.addProperty("width", aw.getWidth());
                w.addProperty("height", aw.getHeight());
                String label = aw.getMessage().getString();
                if (!label.isEmpty()) w.addProperty("label", label);
                w.addProperty("active", aw.active);
                w.addProperty("visible", aw.visible);
                if (aw.isHovered()) w.addProperty("hovered", true);
            }
            if (f.widget().isFocused()) w.addProperty("focused", true);
            if (f.widget() instanceof EditBox e) w.addProperty("text", e.getValue());
            arr.add(w);
        }
        o.addProperty("count", arr.size());
        o.add("widgets", arr);
        return o;
    }

    private static ToolResult widgetClick(Args a) throws Exception {
        String index = a.reqStr("index").trim();
        return ToolResult.json(Ticker.run(() -> {
            Screen s = screen();
            Found f = widgets(s).stream().filter(x -> x.index().equals(index)).findFirst()
                    .orElseThrow(() -> new ToolException("No widget " + index + ". List them with screen_widgets."));
            return Effects.observe(() -> widgetState(f.widget()), () -> clickWidget(a, s, f), Effects.Watch.SCREEN);
        }, 15_000));
    }

    /** What a click on a widget might change: the screen, and the widget itself. */
    private static Map<String, Object> widgetState(GuiEventListener widget) {
        Map<String, Object> s = screenState();
        s.put("focused", widget.isFocused());
        if (widget instanceof AbstractWidget w) {
            s.put("label", w.getMessage().getString());
            s.put("active", w.active);
            s.put("visible", w.visible);
        }
        if (widget instanceof EditBox e) s.put("text", e.getValue());
        return s;
    }

    /**
     * How many widgets a screen has and where they are, in short: opening a panel (such as the recipe book) may move widgets
     * without adding any. The code tells layouts apart without listing every widget.
     */
    private record Layout(int count, int code) {
        static Layout of(List<Found> widgets) {
            return new Layout(widgets.size(), widgets.stream().map(f -> f.widget() instanceof AbstractWidget w
                    ? List.of(w.getClass().getName(), w.getX(), w.getY(), w.getWidth(), w.getHeight())
                    : List.of(f.widget().getClass().getName())).toList().hashCode());
        }

        @Override
        public String toString() {
            return count + " widgets (layout " + Integer.toHexString(code) + ")";
        }
    }

    /** What a click on a screen might change. A mod's screen can change in ways this does not see. Client thread. */
    private static Map<String, Object> screenState() {
        Map<String, Object> s = new HashMap<>();
        Screen screen = McClient.screen(Ctx.mc());
        if (screen != null) {
            s.put("screen", McClient.screenName(screen));
            s.put("title", screen.getTitle().getString());
            s.put("widgets", Layout.of(widgets(screen)));
        }
        if (Ctx.mc().player != null) {
            var menu = Ctx.mc().player.containerMenu;
            s.put("carried", menu.getCarried().copy());
            for (int i = 0; i < menu.slots.size(); i++) s.put("slot " + i, menu.getSlot(i).getItem().copy());
        }
        return s;
    }

    private static JsonObject clickWidget(Args a, Screen s, Found f) {
        JsonObject o;
        if (a.has("text")) {
            if (!(f.widget() instanceof EditBox e)) throw new ToolException("Widget " + f.index() + " is not a text field.");
            o = typeInto(e, a.str("text", ""));
        } else {
            if (!(f.widget() instanceof AbstractWidget w)) throw new ToolException("Widget " + f.index() + " has no position to click.");
            o = new Point(s, w.getX() + w.getWidth() / 2.0, w.getY() + w.getHeight() / 2.0).click(Button.LEFT);
            if (!w.visible || !w.active) o.addProperty("warning", "The widget is " + (!w.visible ? "hidden" : "inactive") + "; clicked anyway.");
        }
        o.addProperty("index", f.index());
        return o;
    }

    /** Replaces a text field's contents: what it holds now, and which screen is open after. */
    private static JsonObject typeInto(EditBox field, String text) {
        field.setValue(text);
        JsonObject o = new JsonObject();
        o.addProperty("text", field.getValue());
        o.addProperty("screen_after", McClient.screenName(McClient.screen(Ctx.mc())));
        return o;
    }
}
