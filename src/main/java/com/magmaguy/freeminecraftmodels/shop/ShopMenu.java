package com.magmaguy.freeminecraftmodels.shop;

import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.entity.Player;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** The shop uses the same detail view as the workbench. Vault still owns settlement. */
public final class ShopMenu {
    public ShopMenu(Player player) { PlayerMenu.open(player, PlayerMenu.Section.SHOP); }

    public static void buy(Player player, com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog.Entry entry) {
        PurchaseHandler.Outcome outcome = PurchaseHandler.attempt(player, entry);
        String itemName = entry.name();
        String priceText = VaultEconomyHook.isEnabled()
                ? VaultEconomyHook.formatAmount(outcome.price)
                : String.valueOf(outcome.price);
        String balanceText = VaultEconomyHook.isEnabled()
                ? VaultEconomyHook.formatAmount(outcome.balance)
                : String.valueOf(outcome.balance);

        switch (outcome.result) {
            case SUCCESS -> Logger.sendMessage(player, applyPlaceholders(
                    ShopConfig.getPurchaseSuccessMessage(), itemName, priceText, balanceText));
            case SUCCESS_WITH_OVERFLOW -> {
                Logger.sendMessage(player, applyPlaceholders(
                        ShopConfig.getPurchaseSuccessMessage(), itemName, priceText, balanceText));
                Logger.sendMessage(player, applyPlaceholders(
                        ShopConfig.getInventoryFullMessage(), itemName, priceText, balanceText));
            }
            case INSUFFICIENT_FUNDS -> Logger.sendMessage(player, applyPlaceholders(
                    ShopConfig.getInsufficientFundsMessage(), itemName, priceText, balanceText));
            case NOT_FOR_SALE -> Logger.sendMessage(player, applyPlaceholders(
                    ShopConfig.getItemNotForSaleMessage(), itemName, priceText, balanceText));
            case DELIVERY_FAILED_REFUNDED -> Logger.sendMessage(player,
                    text("refunded"));
            case DELIVERY_FAILED_REFUND_PENDING -> Logger.sendMessage(player,
                    text("refundPending"));
            case SHOP_DISABLED -> Logger.sendMessage(player,
                    ShopConfig.getShopDisabledMessage());
        }
    }

    private static String applyPlaceholders(String template, String item, String price, String balance) {
        return template
                .replace("{item}", item)
                .replace("{price}", price)
                .replace("{balance}", balance);
    }
}
