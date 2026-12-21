package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog.Entry;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews.Size;
import com.magmaguy.magmacore.menus.MenuCanvas;
import org.bukkit.ChatColor;
import org.bukkit.Material;

import java.util.List;
import java.util.function.Consumer;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.icon;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.modelIcon;

/** Displays a page of already eligible listings. Only the owner settles a confirmed purchase. */
final class ShopPanel {
    private ShopPanel() {}

    static PlayerPanel shelf(PlayerMenu owner, List<Entry> visible, String selection, boolean filtered,
                             Consumer<String> select, Consumer<Entry> inspect) {
        var panel = new PlayerPanel(owner, MenuCanvas.Board.SHELF, ShopConfig.getMenuTitle());
        if (visible.isEmpty()) return panel;
        int selected = 0;
        for (int i = 0; i < visible.size(); i++) {
            var entry = visible.get(i);
            if (entry.id().equals(selection)) selected = i;
            panel.button(i / 6 * 9 + i % 6, modelIcon(entry.id(), Material.OAK_STAIRS, entry.name(),
                    List.of(priceLore(entry), text("preview"))), () -> select.accept(entry.id()));
        }
        var entry = visible.get(selected);
        String price = VaultEconomyHook.formatAmount(entry.price());
        int limit = filtered ? 34 : 50;
        panel.canvas.stamp(15 + selected % 6 * 18, (char) (0xec13 + selected / 6), 19)
                .caption(150, 51, WorkbenchTitle.shortName(entry));
        int center = filtered ? 141 : 150;
        if (!panel.canvas.tryCaption(center, 4, limit, price, ChatColor.GOLD))
            panel.canvas.label(center, 4, limit, text("fullPrice"), ChatColor.GOLD);
        var item = modelIcon(entry.id(), Material.OAK_STAIRS, entry.name(), List.of(priceLore(entry), text("details")));
        panel.region(6, 0, 3, 3, 16, panel.art(item, entry.id(), Size.STANDARD), () -> inspect.accept(entry));
        panel.canvas.label(150, 5, 48, text("purchase"), ChatColor.BLACK);
        panel.region(6, 5, 3, 1, 52, panel.skin ? null : icon(Material.EMERALD, text("buy", "$price", price)),
                () -> inspect.accept(entry));
        return panel;
    }

    private static String priceLore(Entry entry) {
        return ShopConfig.getPriceLoreFormat().replace("{price}", VaultEconomyHook.formatAmount(entry.price()));
    }

    static void confirm(PlayerMenu owner, Entry entry, Runnable back, Runnable buy) {
        String price = VaultEconomyHook.formatAmount(entry.price());
        String offer = text("buy", "$price", price);
        var panel = new PlayerPanel(owner, MenuCanvas.Board.CONFIRM, text("confirmPurchase"));
        panel.button(13, panel.art(modelIcon(entry.id(), Material.OAK_STAIRS, entry.name(), List.of(offer)),
                entry.id(), Size.STANDARD), null);
        panel.canvas.label(96, 7, 152, WorkbenchTitle.shortName(entry));
        boolean visiblePrice = panel.canvas.tryCaption(96, 8, 152, price, ChatColor.GOLD);
        if (!visiblePrice) panel.canvas.label(96, 8, 152, text("fullPrice"), ChatColor.GOLD);
        panel.action(0, 5, 3, 1, text("cancel"), Material.OAK_DOOR, back);
        if (panel.skin && visiblePrice)
            panel.action(3, 4, 3, 1, text("purchase"), Material.EMERALD, buy);
        else panel.button(40, icon(Material.EMERALD, offer, entry.name()), buy);
        panel.show();
    }
}
