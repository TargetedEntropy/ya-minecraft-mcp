package dev.yamc.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yamc.mcp.mcp.ToolException;
import dev.yamc.mcp.tasks.Guard;
import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.Regs;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Makes one of the open trader's offers a number of times, like a player: selects the offer, which puts the payment in,
 * and takes the result out, once per trade. Client thread.
 */
final class TradeTask extends SlotTask {
    /** Ticks to wait for the result to show after the offer was selected: the server puts the payment in. */
    private static final int RESULT_TICKS = 40;

    private final MerchantMenu merchant;
    private final int index, times;
    private final MerchantOffer offer;
    private final Slot result;
    private final Map<Item, Integer> before = Inventories.counts(player.getInventory(), false);
    private int traded;

    /**
     * @param index the offer's place in the list, from 0; or null to find it by what it sells
     * @param sells the item the offer sells, or null
     */
    TradeTask(Guard guard, @Nullable Integer index, @Nullable Item sells, int times) {
        super(guard);
        if (!(menu instanceof MerchantMenu m)) throw new ToolException("No trader's screen is open. Open one first (interact with interact_entity).");
        merchant = m;
        this.times = times;
        MerchantOffers offers = m.getOffers();
        if (offers.isEmpty()) throw new ToolException("The trader's offers have not arrived yet, or it has none. Try again.");
        if (index == null && sells == null) throw new ToolException("Give index or item. The offers are: " + list(offers));
        if (index != null && index >= offers.size()) throw new ToolException("There is no offer " + index + ". The offers are: " + list(offers));
        this.index = index != null ? index : find(offers, sells);
        offer = offers.get(this.index);
        if (sells != null && !offer.getResult().is(sells)) throw new ToolException("Offer " + this.index + " does not sell " + Regs.name(sells) + ". The offers are: " + list(offers));
        if (offer.isOutOfStock()) throw new ToolException("Offer " + this.index + " is out of stock. The trader restocks at its workstation, up to twice a day.");
        result = menu.getSlot(2);
    }

    /** The first offer that sells the item and is in stock, or else the first that sells it. */
    private static int find(MerchantOffers offers, Item sells) {
        int first = -1;
        for (int i = 0; i < offers.size(); i++) {
            if (!offers.get(i).getResult().is(sells)) continue;
            if (!offers.get(i).isOutOfStock()) return i;
            if (first < 0) first = i;
        }
        if (first < 0) throw new ToolException("No offer sells " + Regs.name(sells) + ". The offers are: " + list(offers));
        return first;
    }

    private static String list(MerchantOffers offers) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < offers.size(); i++) {
            MerchantOffer o = offers.get(i);
            out.append(i == 0 ? "" : "; ").append(i).append(": ").append(stack(o.getCostA()));
            if (!o.getCostB().isEmpty()) out.append(" + ").append(stack(o.getCostB()));
            out.append(" -> ").append(stack(o.getResult()));
            if (o.isOutOfStock()) out.append(" (out of stock)");
        }
        return out.toString();
    }

    private static String stack(ItemStack s) {
        return s.getCount() + " " + Regs.name(s.getItem());
    }

    @Override
    protected List<Slot> temporarySlots() {
        return List.of(menu.getSlot(0), menu.getSlot(1)); // what is left of the payment
    }

    @Override
    protected Phase begin() {
        return select();
    }

    /** Selects the offer, as clicking it in the list does: the game then moves the payment in. */
    private Phase select() {
        if (offer.isOutOfStock()) return stop("the offer is out of stock now");
        merchant.setSelectionHint(index);
        merchant.tryMoveItems(index);
        Ctx.connection().send(new ServerboundSelectTradePacket(index));
        return () -> awaitResult(RESULT_TICKS);
    }

    private Phase awaitResult(int ticks) {
        if (result.hasItem() && result.getItem().is(offer.getResult().getItem())) {
            pickUp(result);
            if (menu.getCarried().isEmpty()) return stop("the result could not be taken");
            traded++;
            return putDownThen(this::next);
        }
        if (ticks > 0) return () -> awaitResult(ticks - 1);
        return stop(traded == 0 ? "the result did not show: the player may not carry enough to pay" : "there is not enough left to pay");
    }

    private Phase next() {
        if (traded >= times) return done();
        // With enough payment left in the slots, the result shows again by itself.
        return result.hasItem() ? awaitResult(0) : select();
    }

    @Override
    protected boolean report(JsonObject o) {
        Map<Item, Integer> after = Inventories.counts(player.getInventory(), false);
        o.addProperty("offer", index);
        o.addProperty("sells", stack(offer.getResult()));
        o.addProperty("traded", traded);
        o.addProperty("wanted", times);
        JsonArray got = CollectDropsTask.gained(before, after);
        o.add("got", got);
        o.add("paid", CollectDropsTask.gained(after, before));
        o.addProperty("out_of_stock", offer.isOutOfStock());
        return traded == times && !got.isEmpty();
    }
}
