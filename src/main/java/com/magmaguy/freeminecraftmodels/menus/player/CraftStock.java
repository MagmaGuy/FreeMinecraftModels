package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog.Entry;
import com.magmaguy.freeminecraftmodels.workbench.MaterialCost;
import org.bukkit.entity.Player;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** One inventory snapshot and at most one Vault balance lookup per menu render. */
final class CraftStock {
    private final Player player;
    private final MaterialCost.Stock items;
    private Double balance;

    CraftStock(Player player) {
        this.player = player;
        items = new MaterialCost.Stock(player.getInventory().getStorageContents());
    }

    MaterialCost.Quote quote(Entry entry) { return entry.cost().quote(items); }

    boolean canPay(Entry entry) {
        if (entry.craftPrice() == 0) return true;
        if (balance == null) balance = VaultEconomyHook.craftBalance(player);
        return balance >= entry.craftPrice();
    }

    boolean ready(Entry entry) { return canPay(entry) && quote(entry).enough(); }

    String state(Entry entry, MaterialCost.Quote quote) {
        if (!canPay(entry)) return text(Double.isFinite(balance) ? "needFunds" : "noEconomy");
        return text(quote.enough() ? "readyNow" : "missingShort");
    }

    static String fee(Entry entry) {
        return text("craftFee", "$price", VaultEconomyHook.formatAmount(entry.craftPrice()));
    }
}
