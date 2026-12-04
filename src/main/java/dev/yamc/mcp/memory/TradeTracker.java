package dev.yamc.mcp.memory;

import dev.yamc.mcp.YamcMcp;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.platform.Settings;
import dev.yamc.mcp.util.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Works out which trader an opened trading screen belongs to, and remembers its trades when it closes. Client thread. */
public final class TradeTracker {
    private TradeTracker() {}

    /** How far away the trader may be: the server only opens the screen for one within reach. */
    private static final double REACH = 8;

    private record Open(MerchantScreen screen, Entity trader, String dimension) {}

    private static @Nullable Open open;

    public static void screenOpening(Screen screen) {
        if (!(screen instanceof MerchantScreen s) || !Settings.REMEMBER_TRADES.get()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || WorldId.current() == null) return;
        Entity trader = trader(mc);
        if (trader != null) open = new Open(s, trader, Mc.id(mc.level.dimension()).toString());
    }

    /** The trader being looked at, or else the nearest one in reach. */
    @Nullable
    private static Entity trader(Minecraft mc) {
        if (mc.crosshairPickEntity instanceof Merchant) return mc.crosshairPickEntity;
        var player = mc.player;
        return mc.level.getEntities(player, player.getBoundingBox().inflate(REACH), e -> e instanceof Merchant).stream()
                .min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElse(null);
    }

    public static void screenClosing(Screen screen) {
        Open o = open;
        if (o == null || o.screen != screen) return;
        open = null;
        List<WorldStore.Offer> offers = new ArrayList<>();
        for (MerchantOffer offer : o.screen.getMenu().getOffers()) offers.add(offer(offer));
        if (offers.isEmpty()) return; // the offers had not arrived
        var pos = o.trader.blockPosition();
        var menu = o.screen.getMenu();
        WorldStore.Trader t = new WorldStore.Trader(o.dimension, pos.getX(), pos.getY(), pos.getZ(),
                BuiltInRegistries.ENTITY_TYPE.getKey(o.trader.getType()).toString(), o.screen.getTitle().getString(),
                menu.showProgressBar() ? menu.getTraderLevel() : 0, System.currentTimeMillis(), offers);
        try {
            WorldStore store = WorldMemory.store();
            store.see(o.trader.getUUID().toString(), t);
            store.save().whenComplete((done, e) -> {
                if (e != null) YamcMcp.LOGGER.warn("Could not save a trader's offers", e);
            });
        } catch (ToolException e) { // no tool is waiting for it
            YamcMcp.LOGGER.warn("Could not remember a trader's offers: {}", e.getMessage());
        }
    }

    public static void loggingOut() {
        open = null;
    }

    /** The prices as shown, with the player's discounts and demand. */
    private static WorldStore.Offer offer(MerchantOffer o) {
        ItemStack a = o.getCostA(), b = o.getCostB(), result = o.getResult();
        return new WorldStore.Offer(id(a), a.getCount(), b.isEmpty() ? null : id(b), b.getCount(), id(result), result.getCount(),
                o.getUses(), o.getMaxUses());
    }

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }
}
