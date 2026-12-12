package dev.yamc.mcp.tools;

import dev.yamc.mcp.util.Inventories;
import dev.yamc.mcp.util.McClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Predicate;

/** Getting a carried item into the main hand. Client thread, with no container open. */
final class Hands {
    private Hands() {}

    /** How an item got into the main hand. */
    sealed interface Brought {
        /** It was in the hotbar, and is selected now. */
        record Selected() implements Brought {}

        /**
         * It was in the inventory, and has changed places with what was in the hand. The server needs a tick to know.
         * {@link #undo} puts both back.
         */
        record Swapped(int inventorySlot, int hotbarSlot) implements Brought {
            void undo(Minecraft mc, LocalPlayer p) {
                if (p.containerMenu == p.inventoryMenu) McClient.containerClick(mc, p, p.inventoryMenu.containerId, inventorySlot, hotbarSlot, "swap");
            }
        }

        /** The player does not carry it (in the hotbar or the main inventory). */
        record Missing() implements Brought {}
    }

    /** Whether the hotbar or the main inventory has such an item. */
    static boolean carries(LocalPlayer p, Predicate<ItemStack> matches) {
        return Inventories.main(p.getInventory()).stream().anyMatch(matches);
    }

    /** Puts the first matching item into the main hand: the one held, else from the hotbar, else from the inventory. */
    static Brought bring(Minecraft mc, LocalPlayer p, Predicate<ItemStack> matches) {
        Inventory inv = p.getInventory();
        List<ItemStack> main = Inventories.main(inv);
        int selected = Inventories.selected(inv);
        if (matches.test(main.get(selected))) return new Brought.Selected();
        for (int i = 0; i < main.size(); i++) {
            if (!matches.test(main.get(i))) continue;
            if (i < 9) {
                Inventories.select(inv, i);
                return new Brought.Selected();
            }
            if (p.containerMenu != p.inventoryMenu) break;
            // In the inventory menu, the main inventory's slots have its own numbers.
            McClient.containerClick(mc, p, p.inventoryMenu.containerId, i, selected, "swap");
            return new Brought.Swapped(i, selected);
        }
        return new Brought.Missing();
    }
}
