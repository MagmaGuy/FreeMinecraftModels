package com.magmaguy.freeminecraftmodels.shop;

import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.magmacore.util.Logger;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

/** Optional Vault integration shared by the shop and independently priced workbench recipes. */
public final class VaultEconomyHook {

    private static Economy economy = null;
    private static boolean enabled = false;

    private VaultEconomyHook() {
    }

    /**
     * Attempts to wire up the Vault economy provider. Safe to call repeatedly —
     * each call resets state from scratch.
     */
    public static void initialize() {
        enabled = false;
        economy = null;

        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            if (ShopConfig.isEnabled()) Logger.warn("[FMM Shop] Vault is not installed. Shop disabled.");
            return;
        }

        RegisteredServiceProvider<Economy> rsp =
                Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            if (ShopConfig.isEnabled()) Logger.warn("[FMM Shop] No Vault economy provider is registered. Shop disabled.");
            return;
        }

        economy = rsp.getProvider();
        enabled = true;
        Logger.info("[FMM] Initialized with Vault economy provider: " + economy.getName());
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static double getBalance(Player player) {
        if (!enabled) return 0;
        return economy.getBalance(player);
    }

    public static boolean withdraw(Player player, double amount) {
        if (!enabled) return false;
        return economy.withdrawPlayer(player, amount).transactionSuccess();
    }

    /** A missing or malfunctioning provider is distinct from a zero balance. */
    public static double craftBalance(Player player) {
        if (!enabled) return Double.NaN;
        try {
            if (!economy.isEnabled() || Bukkit.getServicesManager().load(Economy.class) != economy)
                return Double.NaN;
            double balance = economy.getBalance(player);
            return Double.isFinite(balance) ? balance : Double.NaN;
        } catch (RuntimeException failure) {
            Logger.warn("[FMM] Unable to check crafting balance: " + failure.getMessage());
            return Double.NaN;
        }
    }

    public static boolean refund(Player player, double amount) {
        if (!enabled) return false;
        try {
            if (economy.depositPlayer(player, amount).transactionSuccess()) return true;
        } catch (RuntimeException failure) {
            Logger.warn("[FMM] Refund provider failed: " + failure.getMessage());
        }
        // Do not permit further charges after a failed compensation. Reload rebinds
        // the provider once the administrator has reconciled the reported payment.
        disableUnresolvedPurchase(player, amount, "Refund failed for undelivered items");
        return false;
    }

    public static void disableUnresolvedPurchase(Player player, double chargedAmount, String detail) {
        enabled = false;
        Logger.warn("[FMM] Payments suspended after unresolved transaction. Player " + player.getUniqueId()
                + ", amount requiring review: " + chargedAmount + ". " + detail
                + ". Reconcile this before reloading.");
    }

    public static String formatAmount(double amount) {
        if (enabled) {
            try {
                String formatted = economy.format(amount);
                if (formatted != null && !formatted.isBlank()) return formatted;
            } catch (RuntimeException ignored) {
                // A formatting error must not hide a cost or interrupt a completed transfer.
            }
        }
        return String.valueOf(amount);
    }
}
