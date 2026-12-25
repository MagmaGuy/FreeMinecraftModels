package com.magmaguy.freeminecraftmodels.scripting;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.commands.ItemifyCommand;
import com.magmaguy.freeminecraftmodels.customentity.PropEntity;
import com.magmaguy.freeminecraftmodels.customentity.core.MountPointManager;
import com.magmaguy.freeminecraftmodels.customentity.core.MountSeat;
import com.magmaguy.freeminecraftmodels.thirdparty.EliteMobsBossSpawner;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.magmacore.scripting.tables.LuaEntityTable;
import com.magmaguy.magmacore.scripting.tables.LuaLivingEntityTable;
import com.magmaguy.magmacore.scripting.tables.LuaTableSupport;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaTable;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaValue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

/**
 * Builds the {@code context.prop} Lua table exposed to scripts bound to a {@link PropEntity}.
 * Uses {@link LuaEntityTable#build(Entity)} as the base when the prop has a backing armor stand.
 */
public final class LuaPropTable {

    static final NamespacedKey INVENTORY_KEY = new NamespacedKey(MetadataHandler.PLUGIN, "fmm_prop_inventory");
    private static final NamespacedKey INVENTORY_SIZE_KEY = new NamespacedKey(MetadataHandler.PLUGIN, "fmm_prop_inventory_size");
    private static final NamespacedKey BOOK_KEY = new NamespacedKey(MetadataHandler.PLUGIN, "fmm_prop_book");

    // Per-prop cache of the built Lua table. Built once per prop, reused on every script
    // invocation (the async ModeledEntitiesClock can call this every tick). All mutable
    // fields inside are exposed via __index lazy lookups so reads always see fresh data.
    private static final ConcurrentMap<UUID, LuaTable> CACHE = new ConcurrentHashMap<>();

    private static final Set<String> REFUSED_KEYS = ConcurrentHashMap.newKeySet();

    private LuaPropTable() {}

    /**
     * Invalidates the cached Lua table for the given prop. Call when the prop is removed
     * so the cached closures (which hold strong references to the underlying entity) can
     * be GC'd promptly.
     */
    public static void invalidate(PropEntity prop) {
        Entity underlying = prop.getUnderlyingEntity();
        if (underlying != null) CACHE.remove(underlying.getUniqueId());
    }

    public static void invalidate(UUID propUuid) {
        if (propUuid != null) CACHE.remove(propUuid);
    }

    public static LuaTable build(PropEntity prop) {
        // Start from the entity table if we have a backing armor stand
        Entity underlying = prop.getUnderlyingEntity();
        UUID cacheKey = underlying != null ? underlying.getUniqueId() : null;
        if (cacheKey != null) {
            LuaTable cached = CACHE.get(cacheKey);
            if (cached != null) return cached;
        }

        LuaTable table = (underlying != null) ? LuaEntityTable.build(underlying) : new LuaTable();

        // model_id — the blueprint model name
        if (prop.getSkeletonBlueprint() != null) {
            table.set("model_id", prop.getSkeletonBlueprint().getModelName());
        }

        // current_location — lazy so every read is fresh, but built once.
        // Overrides the underlying-entity location set by LuaEntityTable for props
        // whose getLocation() may differ (e.g. cached bone-transform position).
        LuaTableSupport.lazyField(table, "current_location", () -> {
            Location l = prop.getLocation();
            return l != null ? LuaTableSupport.locationToTable(l) : LuaValue.NIL;
        });

        // play_animation(name) — plays the named animation blended and looped
        table.set("play_animation", LuaTableSupport.tableMethod(table, args -> {
            String name = args.checkjstring(1);
            boolean blend = args.optboolean(2, true);
            boolean loop = args.optboolean(3, true);
            boolean success = prop.playAnimation(name, blend, loop);
            return LuaValue.valueOf(success);
        }));

        // stop_animation(name) — stops all current animations
        table.set("stop_animation", LuaTableSupport.tableMethod(table, args -> {
            prop.stopCurrentAnimations();
            return LuaValue.NIL;
        }));

        // hurt_visual() — plays the visual hurt animation (red tint flash), no actual damage
        table.set("hurt_visual", LuaTableSupport.tableMethod(table, args -> {
            if (prop.getSkeleton() != null) {
                prop.getSkeleton().tint();
            }
            return LuaValue.NIL;
        }));

        // pickup() — removes the prop and drops a placement item at its location
        table.set("pickup", LuaTableSupport.tableMethod(table, args -> {
            Location propLoc = prop.getLocation();
            String modelId = prop.getEntityID();
            // Remove the prop entity on the main thread
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
                // Multiple players can finish a pickup in the same tick.
                if (prop.isRemoved()) return;
                prop.permanentlyRemove();
                // Drop a placement item via the centralized factory
                if (propLoc != null && propLoc.getWorld() != null) {
                    ItemStack item = com.magmaguy.freeminecraftmodels.utils.ModelItemFactory
                            .createModelItem(modelId, Material.PAPER);
                    propLoc.getWorld().dropItemNaturally(propLoc, item);
                }
            });
            return LuaValue.NIL;
        }));

        // has_mount_points() — returns whether this prop has mount point bones
        table.set("has_mount_points", LuaTableSupport.tableMethod(table, args -> {
            MountPointManager mpm = prop.getMountPointManager();
            return LuaValue.valueOf(mpm != null && mpm.hasMountPoints());
        }));

        // mount(player_entity) — mounts a player onto the first available mount point seat
        table.set("mount", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) return LuaValue.FALSE;
            MountPointManager mpm = prop.getMountPointManager();
            if (mpm == null || !mpm.hasMountPoints()) return LuaValue.FALSE;
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> mpm.tryMount(player));
            return LuaValue.TRUE;
        }));

        // dismount(player_entity) — dismounts a player from their mount point seat
        table.set("dismount", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) return LuaValue.FALSE;
            MountPointManager mpm = prop.getMountPointManager();
            if (mpm == null) return LuaValue.FALSE;
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
                for (MountSeat seat : mpm.getSeats()) {
                    if (player.equals(seat.getOccupant())) {
                        if (seat.getVehicle() != null) {
                            mpm.handleDismount(player, seat.getVehicle());
                        }
                        break;
                    }
                }
            });
            return LuaValue.TRUE;
        }));

        // get_passengers() — returns a Lua array of entity tables for mounted players
        table.set("get_passengers", LuaTableSupport.tableMethod(table, args -> {
            LuaTable passengers = new LuaTable();
            MountPointManager mpm = prop.getMountPointManager();
            if (mpm != null) {
                int index = 1;
                for (MountSeat seat : mpm.getSeats()) {
                    if (seat.isOccupied() && seat.getOccupant() != null) {
                        passengers.set(index++, LuaEntityTable.build(seat.getOccupant()));
                    }
                }
            }
            return passengers;
        }));

        // spawn_elitemobs_boss(filename, x, y, z) — spawns an EliteMobs custom boss if EliteMobs is installed
        table.set("spawn_elitemobs_boss", LuaTableSupport.tableMethod(table, args -> {
            String filename = args.checkjstring(1);
            double x = args.checkdouble(2);
            double y = args.checkdouble(3);
            double z = args.checkdouble(4);

            if (!Bukkit.getPluginManager().isPluginEnabled("EliteMobs")) {
                return LuaValue.NIL;
            }

            Location propLoc = prop.getLocation();
            org.bukkit.World world = propLoc != null ? propLoc.getWorld() : null;
            if (world == null) return LuaValue.NIL;

            try {
                LivingEntity spawned = EliteMobsBossSpawner.spawn(filename, new Location(world, x, y, z));
                if (spawned != null) return LuaLivingEntityTable.build(spawned);
            } catch (NoClassDefFoundError ignored) {
                // EliteMobs not on the classpath — install check above should prevent this, but stay safe.
            }
            return LuaValue.NIL;
        }));

        // open_inventory(player, title, rows) — opens a persistent chest inventory
        table.set("open_inventory", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            String title = args.checkjstring(2);
            int rows = args.optint(3, 3);
            rows = Math.max(1, Math.min(6, rows));

            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;

            int size = rows * 9;
            final int finalSize = size;
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
                if (prop.isRemoved()) return;
                PropInventoryListener.openInventory(player, armorStand, finalSize,
                        com.magmaguy.magmacore.util.ChatColorConverter.convert(title));
            });
            return LuaValue.TRUE;
        }));

        // place_book(player) — takes the held written book and stores it on the prop
        table.set("place_book", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;

            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> placeBook(player, armorStand));
            return LuaValue.TRUE;
        }));

        // read_book(player) — opens the stored book for reading
        table.set("read_book", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;

            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
                List<String> books = LongText.all(armorStand.getPersistentDataContainer(), BOOK_KEY);
                if (books.isEmpty()) return;

                ItemStack book = deserializeItem(books.getLast());
                if (book == null || book.getType() != Material.WRITTEN_BOOK) return;

                player.openBook(book);
            });
            return LuaValue.TRUE;
        }));

        // take_book(player) — returns the stored book to the player
        table.set("take_book", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;

            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> takeBook(player, armorStand));
            return LuaValue.TRUE;
        }));

        // has_book() — returns whether a book is stored on this prop
        table.set("has_book", LuaTableSupport.tableMethod(table, args -> {
            if (!(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;
            return LuaValue.valueOf(hasBook(armorStand));
        }));

        // drop_inventory() — drops all stored inventory contents at the prop location and clears storage
        // Closes any viewers first to prevent duplication
        table.set("drop_inventory", LuaTableSupport.tableMethod(table, args -> {
            if (!(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;

            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> dropInventory(armorStand));
            return LuaValue.TRUE;
        }));

        // drop_book() — drops the stored book at the prop location and clears storage
        table.set("drop_book", LuaTableSupport.tableMethod(table, args -> {
            if (!(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;

            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> dropBook(armorStand));
            return LuaValue.TRUE;
        }));

        // is_viewing_inventory(player) — returns whether the player has this prop's inventory open
        table.set("is_viewing_inventory", LuaTableSupport.tableMethod(table, args -> {
            LuaTable playerTable = args.arg1().checktable();
            UUID uuid = UUID.fromString(playerTable.get("uuid").tojstring());
            if (!(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;
            return LuaValue.valueOf(PropInventoryListener.isViewingInventory(uuid, armorStand));
        }));

        // set_persistent_data(key, value) — stores a string value on the prop's armor stand PDC. False when the value is
        // longer than LongText.LONGEST: the old one stays
        table.set("set_persistent_data", LuaTableSupport.tableMethod(table, args -> {
            String key = args.checkjstring(1);
            String value = args.checkjstring(2);
            if (!(underlying instanceof ArmorStand armorStand)) return LuaValue.FALSE;
            return LuaValue.valueOf(setPersistentData(armorStand, key, value));
        }));

        // get_persistent_data(key) — retrieves a string value from the prop's armor stand PDC
        table.set("get_persistent_data", LuaTableSupport.tableMethod(table, args -> {
            String key = args.checkjstring(1);
            if (!(underlying instanceof ArmorStand armorStand)) return LuaValue.NIL;
            String value = LongText.read(armorStand.getPersistentDataContainer(), scriptKey(key));
            return value != null ? LuaValue.valueOf(value) : LuaValue.NIL;
        }));

        if (cacheKey != null) {
            LuaTable existing = CACHE.putIfAbsent(cacheKey, table);
            if (existing != null) return existing;
        }
        return table;
    }

    /** Drops the stored inventory at the stand and clears it. Primary thread. */
    public static void dropInventory(ArmorStand armorStand) {
        // 1. Force-close all viewers and untrack them so InventoryCloseEvent doesn't re-save
        PropInventoryListener.closeAndUntrackAll(armorStand);

        // 2. Load stored contents from PDC
        List<String> stored = LongText.all(armorStand.getPersistentDataContainer(), INVENTORY_KEY);

        // 3. Clear PDC data BEFORE dropping to prevent duplication on double-destroy
        clear(armorStand, INVENTORY_KEY, "The items");

        // 4. Drop items at prop location
        for (String savedData : stored) {
            ItemStack[] items = deserializeInventory(savedData);
            if (items == null) keepAside(armorStand, "items", savedData);
            else for (ItemStack item : items) drop(armorStand, item);
        }
    }

    /** Drops the stored book at the stand and clears it. Primary thread. */
    public static void dropBook(ArmorStand armorStand) {
        List<String> stored = LongText.all(armorStand.getPersistentDataContainer(), BOOK_KEY);
        clear(armorStand, BOOK_KEY, "The book");
        for (String bookData : stored) {
            ItemStack book = storedBook(bookData);
            if (book == null) keepAside(armorStand, "book", bookData);
            else drop(armorStand, book);
        }
    }

    static void drop(ArmorStand armorStand, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return;
        Location at = armorStand.getLocation();
        if (at.getWorld() != null) at.getWorld().dropItemNaturally(at, item);
    }

    /** Removes what a key holds, and says so once when 2.20.2 or older had let it grow until Minecraft saved nothing. */
    static void clear(ArmorStand armorStand, NamespacedKey key, String what) {
        PersistentDataContainer data = armorStand.getPersistentDataContainer();
        if (!LongText.has(data, key)) return;
        if (LongText.lost(data, key))
            Logger.warn(what + " in the prop at " + where(armorStand) + " are gone. FreeMinecraftModels 2.20.2 and older kept "
                    + "them in one text, and Minecraft saves a text above 65535 bytes as an empty one. Only a backup of the "
                    + "world brings them back. This version has no such limit.");
        LongText.remove(data, key);
    }

    /** A broken prop takes its data with it, so what could not be read goes into a file. */
    private static void keepAside(ArmorStand armorStand, String what, String stored) {
        File file = new File(MetadataHandler.PLUGIN.getDataFolder(), "data" + File.separator + "unreadable_props"
                + File.separator + what + "_" + armorStand.getUniqueId() + "_" + System.currentTimeMillis() + ".txt");
        try {
            Files.createDirectories(file.getParentFile().toPath());
            Files.writeString(file.toPath(), stored);
            Logger.warn("Could not read the " + what + " the broken prop at " + where(armorStand) + " held. It is kept in "
                    + file.getPath() + ". Please report this with that file.");
        } catch (IOException failure) {
            Logger.warn("Could not read the " + what + " the broken prop at " + where(armorStand) + " held, nor keep it in "
                    + file.getPath() + ": " + failure);
        }
    }

    static String where(ArmorStand armorStand) {
        Location at = armorStand.getLocation();
        return (at.getWorld() == null ? "an unloaded world" : at.getWorld().getName()) + " " + at.getBlockX() + ","
                + at.getBlockY() + "," + at.getBlockZ();
    }

    private static boolean hasBook(ArmorStand armorStand) {
        PersistentDataContainer data = armorStand.getPersistentDataContainer();
        return LongText.has(data, BOOK_KEY) && !LongText.lost(data, BOOK_KEY);
    }

    /** Takes one book of the player's held stack and keeps it on the stand. Primary thread. */
    static void placeBook(Player player, ArmorStand armorStand) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held.getType() != Material.WRITTEN_BOOK && held.getType() != Material.WRITABLE_BOOK) return;
        if (hasBook(armorStand)) return;

        ItemStack placed = held.clone();
        placed.setAmount(1);
        String bookData = serializeItem(placed);
        if (bookData == null) return;
        if (!LongText.fits(bookData)) {
            Logger.sendMessage(player, "&cThis book is too long to be kept here.");
            return;
        }
        clear(armorStand, BOOK_KEY, "The pages of the book");
        LongText.write(armorStand.getPersistentDataContainer(), BOOK_KEY, bookData);
        held.setAmount(held.getAmount() - 1);
    }

    /** Gives the player the book the stand keeps. Primary thread. */
    static void takeBook(Player player, ArmorStand armorStand) {
        PersistentDataContainer data = armorStand.getPersistentDataContainer();
        List<String> books = LongText.all(data, BOOK_KEY);
        if (books.isEmpty()) return;

        ItemStack book = storedBook(books.getLast());
        if (book == null) return;

        LongText.remove(data, BOOK_KEY);
        // A second one lies under it when 2.20.2 did not see a long book and took another.
        if (books.size() > 1) LongText.write(data, BOOK_KEY, books.getFirst());
        giveOrDrop(player, List.of(book));
    }

    static void giveOrDrop(HumanEntity player, List<ItemStack> items) {
        for (ItemStack overflow : player.getInventory().addItem(items.toArray(new ItemStack[0])).values())
            player.getWorld().dropItemNaturally(player.getLocation(), overflow);
    }

    private static final String SCRIPT_KEY = "fmm_lua_";

    private static NamespacedKey scriptKey(String key) {
        return new NamespacedKey(MetadataHandler.PLUGIN, SCRIPT_KEY + key);
    }

    /** Keeps what 2.20.2 or older wrote to a loaded prop and Minecraft would lose at the next save. */
    public static void rescueLongTexts(ArmorStand armorStand) {
        PersistentDataContainer data = armorStand.getPersistentDataContainer();
        LongText.rescue(data, INVENTORY_KEY);
        LongText.rescue(data, BOOK_KEY);
        for (NamespacedKey key : data.getKeys())
            if (key.getNamespace().equals(INVENTORY_KEY.getNamespace()) && key.getKey().startsWith(SCRIPT_KEY))
                LongText.rescue(data, key);
    }

    /** False when the value is too long, which leaves the old one. */
    static boolean setPersistentData(ArmorStand armorStand, String key, String value) {
        if (!LongText.fits(value)) {
            if (REFUSED_KEYS.add(key))
                Logger.warn("A prop script tried to keep more than " + LongText.LONGEST + " bytes under '" + key
                        + "' with set_persistent_data, on the prop at " + where(armorStand) + ". The value was refused and "
                        + "the old one stays. This is said once for each key.");
            return false;
        }
        LongText.write(armorStand.getPersistentDataContainer(), scriptKey(key), value);
        return true;
    }

    /** The one book a prop holds. Older props saved the whole held stack while taking one book. */
    private static ItemStack storedBook(String bookData) {
        ItemStack book = deserializeItem(bookData);
        if (book != null) book.setAmount(1);
        return book;
    }

    static String serializeInventory(Inventory inventory) {
        try {
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            BukkitObjectOutputStream dataOutput = new BukkitObjectOutputStream(outputStream);
            dataOutput.writeInt(inventory.getSize());
            for (int i = 0; i < inventory.getSize(); i++) {
                dataOutput.writeObject(inventory.getItem(i));
            }
            dataOutput.close();
            return Base64.getEncoder().encodeToString(outputStream.toByteArray());
        } catch (Exception e) {
            return null;
        }
    }

    static ItemStack[] deserializeInventory(String data) {
        try {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(Base64.getDecoder().decode(data));
            BukkitObjectInputStream dataInput = new BukkitObjectInputStream(inputStream);
            int size = dataInput.readInt();
            ItemStack[] items = new ItemStack[size];
            for (int i = 0; i < size; i++) {
                items[i] = (ItemStack) dataInput.readObject();
            }
            dataInput.close();
            return items;
        } catch (Exception e) {
            return null;
        }
    }

    static String serializeItem(ItemStack item) {
        try {
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            BukkitObjectOutputStream dataOutput = new BukkitObjectOutputStream(outputStream);
            dataOutput.writeObject(item);
            dataOutput.close();
            return Base64.getEncoder().encodeToString(outputStream.toByteArray());
        } catch (Exception e) {
            return null;
        }
    }

    private static ItemStack deserializeItem(String data) {
        try {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(Base64.getDecoder().decode(data));
            BukkitObjectInputStream dataInput = new BukkitObjectInputStream(inputStream);
            ItemStack item = (ItemStack) dataInput.readObject();
            dataInput.close();
            return item;
        } catch (Exception e) {
            return null;
        }
    }
}
