package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

public final class CraftAction {
    private static final Set<UUID> busy = new HashSet<>();
    private CraftAction() {}

    public static void confirm(Player player, WorkbenchStations bench, FurnitureCatalog.Entry entry, MaterialCost.Quote quote) {
        if (!busy.add(player.getUniqueId())) return;
        try {
            if (bench == null || !bench.confirm(player) || !entry.craftable(player)) {
                player.sendMessage(text("unavailable"));
                return;
            }
            var inventory = player.getInventory();
            ItemStack[] before = snapshot(inventory.getStorageContents());
            var actual = entry.cost().quote(before);
            if (!actual.enough() || !actual.equals(quote)) {
                player.sendMessage(text("changed"));
                return;
            }
            var output = ModelItemFactory.createModelItem(entry.id(), Material.PAPER);
            ItemStack[] after = MaterialCost.delivery(before, actual, output);
            if (after == null) {
                player.sendMessage(text("needSpace"));
                return;
            }
            try {
                inventory.setStorageContents(snapshot(after));
                if (!Arrays.equals(after, inventory.getStorageContents()))
                    throw new IllegalStateException("Inventory write did not match the preview");
            } catch (RuntimeException failure) {
                MetadataHandler.PLUGIN.getLogger().severe("Workbench write failed for " + player.getUniqueId() + ": " + failure);
                try {
                    inventory.setStorageContents(snapshot(before));
                    if (!Arrays.equals(before, inventory.getStorageContents()))
                        throw new IllegalStateException("Restored storage did not match");
                } catch (RuntimeException restore) {
                    MetadataHandler.PLUGIN.getLogger().severe("Check inventory for " + player.getUniqueId() + ": " + restore);
                    player.closeInventory();
                }
                player.sendMessage(text("craftError"));
                return;
            }
            player.sendMessage(text("crafted", "$name", entry.name()));
            if (bench.station().hasAnimation("craft")) bench.station().playAnimation("craft", false, false);
        } finally {
            busy.remove(player.getUniqueId());
        }
    }

    private static ItemStack[] snapshot(ItemStack[] stacks) {
        return Arrays.stream(stacks).map(item -> item == null ? null : item.clone()).toArray(ItemStack[]::new);
    }
}
