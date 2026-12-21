package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

public final class CraftAction {
    private static final Set<UUID> busy = new HashSet<>();
    private CraftAction() {}

    public static boolean confirm(Player player, WorkbenchStations bench, FurnitureCatalog.Entry entry, MaterialCost.Quote quote) {
        if (!busy.add(player.getUniqueId())) return false;
        try {
            if (bench == null || !bench.confirm(player) || !entry.craftable(player)) {
                player.sendMessage(text("unavailable"));
                return false;
            }
            var inventory = player.getInventory();
            ItemStack[] before = snapshot(inventory.getStorageContents());
            var actual = entry.cost().quote(before);
            if (!actual.enough() || !actual.equals(quote)) {
                player.sendMessage(text("changed"));
                return false;
            }
            var output = ModelItemFactory.createModelItem(entry.id(), Material.PAPER);
            ItemStack[] after = MaterialCost.delivery(before, actual, output);
            if (after == null) {
                player.sendMessage(text("needSpace"));
                return false;
            }
            double fee = entry.craftPrice();
            String price = fee > 0 ? VaultEconomyHook.formatAmount(fee) : "";
            if (fee > 0 && !charge(player, fee, price)) return false;
            boolean writing = false;
            boolean delivered = false;
            try {
                // Vault callbacks can change storage, permissions, the station or the live catalog.
                if (fee == 0 || entry.craftable(player) && bench.valid(player)
                        && Arrays.equals(before, inventory.getStorageContents())) {
                    writing = true;
                    inventory.setStorageContents(snapshot(after));
                    if (!Arrays.equals(after, inventory.getStorageContents()))
                        throw new IllegalStateException("Inventory write did not match the preview");
                    delivered = true;
                }
            } catch (RuntimeException failure) {
                MetadataHandler.PLUGIN.getLogger().severe("Workbench write failed for " + player.getUniqueId() + ": " + failure);
                if (writing && !restore(player, before)) {
                    if (fee > 0) {
                        VaultEconomyHook.disableUnresolvedPurchase(player, fee, "Could not verify workbench rollback for " + entry.id());
                        player.sendMessage(text("craftReview"));
                    } else player.sendMessage(text("craftError"));
                    player.closeInventory();
                    return false;
                }
            }
            if (!delivered) {
                if (fee > 0) refund(player, fee, price);
                else player.sendMessage(text("craftError"));
                return false;
            }
            player.sendMessage(text(fee > 0 ? "craftPaid" : "crafted", "$name", entry.name(), "$price", price));
            return true;
        } finally {
            busy.remove(player.getUniqueId());
        }
    }

    private static boolean restore(Player player, ItemStack[] before) {
        try {
            var inventory = player.getInventory();
            inventory.setStorageContents(snapshot(before));
            if (!Arrays.equals(before, inventory.getStorageContents()))
                throw new IllegalStateException("Restored storage did not match");
            return true;
        } catch (RuntimeException restore) {
            MetadataHandler.PLUGIN.getLogger().severe("Check inventory for " + player.getUniqueId() + ": " + restore);
            return false;
        }
    }

    private static boolean charge(Player player, double fee, String price) {
        double balance = VaultEconomyHook.craftBalance(player);
        if (!Double.isFinite(balance)) {
            player.sendMessage(text("craftEconomy"));
            return false;
        }
        if (balance < fee) {
            player.sendMessage(text("craftFunds", "$price", price));
            return false;
        }
        try {
            if (VaultEconomyHook.withdraw(player, fee)) return true;
            player.sendMessage(text("craftRejected"));
        } catch (RuntimeException failure) {
            // The provider may have committed before it threw. Do not retry or guess at a refund.
            VaultEconomyHook.disableUnresolvedPurchase(player, fee, "Workbench withdrawal failed: " + failure.getMessage());
            player.sendMessage(text("craftReview"));
        }
        return false;
    }

    private static void refund(Player player, double fee, String price) {
        boolean refunded = VaultEconomyHook.refund(player, fee);
        player.sendMessage(text(refunded ? "craftRefund" : "craftReview", "$price", price));
    }

    private static ItemStack[] snapshot(ItemStack[] stacks) {
        return Arrays.stream(stacks).map(item -> item == null ? null : item.clone()).toArray(ItemStack[]::new);
    }
}
