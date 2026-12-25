package com.magmaguy.freeminecraftmodels.scripting;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;

import java.util.*;

/** Owns one writable inventory per prop; player sessions only identify its viewers. */
public class PropInventoryListener implements Listener {
    private record TrackedInventory(Inventory inventory, ArmorStand armorStand, Set<UUID> viewers) {}
    private static final Map<UUID, TrackedInventory> trackedInventories = new HashMap<>();
    private static final Map<ArmorStand, TrackedInventory> propInventories = new IdentityHashMap<>();
    private static PropInventoryListener listener;

    public static void openInventory(Player player, ArmorStand armorStand, int size, String title) {
        if (!player.isOnline() || !armorStand.isValid()) return;
        initialize();
        TrackedInventory tracked = propInventories.get(armorStand);
        boolean created = tracked == null;
        if (created) {
            List<ItemStack[]> stored = storedItems(armorStand);
            // A changed row count must not silently discard previously stored slots.
            int capacity = size;
            for (ItemStack[] items : stored) capacity = Math.max(capacity, items.length);
            Inventory inventory = Bukkit.createInventory(null, capacity, title);
            if (!stored.isEmpty()) {
                ItemStack[] first = stored.getFirst();
                for (int i = 0; i < first.length; i++) inventory.setItem(i, first[i]);
            }
            tracked = new TrackedInventory(inventory, armorStand, new HashSet<>());
            propInventories.put(armorStand, tracked);
            if (stored.size() > 1) addSecondList(tracked, player, stored.subList(1, stored.size()));
        }
        boolean opened = false;
        try {
            var view = player.openInventory(tracked.inventory());
            opened = view != null && player.getOpenInventory().getTopInventory() == tracked.inventory();
            if (opened) {
                propInventories.put(armorStand, tracked);
                tracked.viewers().add(player.getUniqueId());
                trackedInventories.put(player.getUniqueId(), tracked);
            }
        } finally {
            if (!opened && created && tracked.viewers().isEmpty()) propInventories.remove(armorStand, tracked);
        }
    }

    public static boolean isViewingInventory(UUID playerUUID, ArmorStand armorStand) {
        TrackedInventory tracked = trackedInventories.get(playerUUID);
        return tracked != null && tracked.armorStand() == armorStand;
    }

    public static void initialize() {
        if (listener != null) return;
        listener = new PropInventoryListener();
        Bukkit.getPluginManager().registerEvents(listener, MetadataHandler.PLUGIN);
    }

    /**
     * Every list of contents the stand holds, normally one at most. A second one is there after 2.20.2 ran on contents
     * too long for it to see: it showed an empty storage, and this is what players put into that.
     */
    private static List<ItemStack[]> storedItems(ArmorStand armorStand) {
        List<ItemStack[]> stored = new ArrayList<>();
        PersistentDataContainer data = armorStand.getPersistentDataContainer();
        if (LongText.lost(data, LuaPropTable.INVENTORY_KEY)) LuaPropTable.clear(armorStand, LuaPropTable.INVENTORY_KEY, "The items");
        for (String text : LongText.all(data, LuaPropTable.INVENTORY_KEY)) {
            ItemStack[] items = LuaPropTable.deserializeInventory(text);
            if (items == null) throw new IllegalStateException("Cannot read stored prop inventory of the prop at "
                    + LuaPropTable.where(armorStand));
            stored.add(items);
        }
        return stored;
    }

    /** Puts the contents of a second list with the first, saves them as one, and hands over what finds no room. */
    private static void addSecondList(TrackedInventory tracked, Player player, List<ItemStack[]> later) {
        List<ItemStack> noRoom = new ArrayList<>();
        for (ItemStack[] items : later)
            for (ItemStack item : items)
                if (item != null) noRoom.addAll(tracked.inventory().addItem(item).values());
        save(tracked, player);
        if (!noRoom.isEmpty()) LuaPropTable.giveOrDrop(player, noRoom);
    }

    /** Keeps the contents on the stand. What is more than a prop can hold goes back to the player. */
    private static void save(TrackedInventory tracked, HumanEntity player) {
        String data = LuaPropTable.serializeInventory(tracked.inventory());
        List<ItemStack> tooMuch = List.of();
        if (data != null && !LongText.fits(data)) {
            tooMuch = takeTooMuch(tracked.inventory());
            data = LuaPropTable.serializeInventory(tracked.inventory());
        }
        if (data == null) throw new IllegalStateException("Cannot save prop inventory");
        LongText.write(tracked.armorStand().getPersistentDataContainer(), LuaPropTable.INVENTORY_KEY, data);
        if (tooMuch.isEmpty()) return;
        if (player == null) {
            for (ItemStack item : tooMuch) LuaPropTable.drop(tracked.armorStand(), item);
            return;
        }
        LuaPropTable.giveOrDrop(player, tooMuch);
        Logger.sendMessage(player, "&cThis storage cannot hold that much. You got back what did not fit: " + tooMuch.size()
                + (tooMuch.size() == 1 ? " item." : " items."));
    }

    /** Takes the largest items out until the rest can be saved. */
    private static List<ItemStack> takeTooMuch(Inventory inventory) {
        long total = 0;
        Map<Integer, Integer> sizes = new HashMap<>();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null) continue;
            String alone = LuaPropTable.serializeItem(item);
            sizes.put(slot, alone == null ? 0 : alone.length());
            total += sizes.get(slot);
        }
        List<ItemStack> taken = new ArrayList<>();
        // An item is longer saved alone than among others, so the rest fits once the sum of these does.
        while (total > LongText.LONGEST) {
            Map.Entry<Integer, Integer> largest = Collections.max(sizes.entrySet(), Map.Entry.comparingByValue());
            taken.add(inventory.getItem(largest.getKey()).clone());
            inventory.setItem(largest.getKey(), null);
            sizes.remove(largest.getKey());
            total -= largest.getValue();
        }
        return taken;
    }

    /** Save before closing, so destruction reads the current shared contents. */
    public static void closeAndUntrackAll(ArmorStand armorStand) {
        TrackedInventory tracked = propInventories.get(armorStand);
        if (tracked == null) return;
        HumanEntity viewing = tracked.viewers().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).findFirst().orElse(null);
        save(tracked, viewing);
        propInventories.remove(armorStand, tracked);
        for (UUID viewer : tracked.viewers()) trackedInventories.remove(viewer, tracked);
        tracked.viewers().clear();
        for (var viewer : new ArrayList<>(tracked.inventory().getViewers()))
            if (viewer.getOpenInventory().getTopInventory() == tracked.inventory()) viewer.closeInventory();
    }

    public static void shutdown() {
        for (ArmorStand armorStand : new ArrayList<>(propInventories.keySet())) closeAndUntrackAll(armorStand);
        if (listener != null) HandlerList.unregisterAll(listener);
        listener = null;
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        TrackedInventory tracked = trackedInventories.get(uuid);
        if (tracked == null || event.getInventory() != tracked.inventory()) return;
        trackedInventories.remove(uuid, tracked);
        tracked.viewers().remove(uuid);
        if (tracked.viewers().isEmpty()) {
            save(tracked, event.getPlayer());
            propInventories.remove(tracked.armorStand(), tracked);
        }
    }
}
