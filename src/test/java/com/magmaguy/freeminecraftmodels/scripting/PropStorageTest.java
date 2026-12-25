package com.magmaguy.freeminecraftmodels.scripting;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.customentity.PropEntity;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.freeminecraftmodels.utils.SavedData;
import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What players put into a storage or book prop is there after Minecraft saved the chunk, however long its lore is. */
class PropStorageTest {
    private static final String ITEMS = "freeminecraftmodels:fmm_prop_inventory", BOOK = "freeminecraftmodels:fmm_prop_book";
    @TempDir
    Path folder;
    private final SavedData data = new SavedData();
    private final List<String> console = new ArrayList<>(), said = new ArrayList<>();
    private final List<ItemStack> dropped = new ArrayList<>();
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getName" -> "world";
        case "getUID" -> new UUID(0, 5);
        case "dropItemNaturally" -> {
            dropped.add((ItemStack) args[1]);
            yield null;
        }
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final ItemStack[] carried = new ItemStack[36];
    private final ArmorStand stand = proxy(ArmorStand.class, (proxy, method, args) -> switch (method.getName()) {
        case "getPersistentDataContainer" -> data.container;
        case "isValid" -> true;
        case "isDead" -> false;
        case "getWorld" -> world;
        case "getLocation" -> new Location(world, 3, 64, 5);
        case "getUniqueId" -> new UUID(0, 7);
        case "hashCode" -> 7;
        case "equals" -> proxy == args[0];
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private Inventory open;
    private final Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
        case "isOnline" -> true;
        case "getUniqueId" -> new UUID(0, 1);
        case "getInventory" -> inventory(PlayerInventory.class, carried);
        case "openInventory" -> {
            open = (Inventory) args[0];
            yield view();
        }
        case "getOpenInventory" -> view();
        case "getWorld" -> world;
        case "getLocation" -> new Location(world, 0, 64, 0);
        case "spigot" -> new Player.Spigot() {
            @Override
            public void sendMessage(BaseComponent... message) {
                said.add(BaseComponent.toPlainText(message));
            }

            @Override
            public void sendMessage(BaseComponent message) {
                said.add(message.toPlainText());
            }
        };
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;

    @BeforeEach
    void installServer() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "FreeMinecraftModels";
            case "getDataFolder" -> folder.toFile();
            default -> null;
        });
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setFilter(message -> {
            console.add(message.getMessage());
            return false;
        });
        PluginManager plugins = proxy(PluginManager.class, (proxy, method, args) -> null);
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLogger" -> logger;
            case "getPluginManager" -> plugins;
            case "createInventory" -> inventory(Inventory.class, new ItemStack[(int) args[1]]);
            case "getPlayer" -> player;
            case "isPrimaryThread" -> true;
            default -> throw new UnsupportedOperationException(method.getName());
        }));
    }

    @AfterEach
    void restoreServer() throws Exception {
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void tenItemsWithLongLoreComeBack() {
        store(items(10, 9_000));
        data.saveAndLoad();
        assertEquals(names(items(10, 9_000)), stored());
    }

    @Test
    void aFewItemsStayTheTextOlderVersionsRead() {
        store(items(3, 500));
        assertEquals(List.of(ITEMS), List.copyOf(data.values.keySet()));
        assertEquals(3, Stream.of(LuaPropTable.deserializeInventory((String) data.values.get(ITEMS)))
                .filter(java.util.Objects::nonNull).count());
        data.saveAndLoad();
        assertEquals(names(items(3, 500)), stored());
        store(List.of());
        assertEquals(List.of(), stored());
    }

    @Test
    void whatAnOlderVersionStoredInBetweenJoinsTheRest() {
        store(items(10, 9_000));
        data.saveAndLoad();
        // 2.20.2 sees no text, shows an empty storage and stores what a player puts into it.
        data.values.put(ITEMS, LuaPropTable.serializeInventory(inventory(Inventory.class,
                new ItemStack[]{new TestItem(Material.BREAD, "bread")})));
        List<String> expected = new ArrayList<>(names(items(10, 9_000)));
        expected.add("bread");
        PropInventoryListener.openInventory(player, stand, 27, "Storage");
        data.saveAndLoad();
        assertEquals(expected, names(Arrays.asList(open.getContents())));
        assertFalse(data.values.containsKey(ITEMS), "Both are one again before anyone can take something");
        close();
        assertEquals(expected, stored());
    }

    @Test
    void whatIsStillWholeInMemoryIsSafeOnceItsChunkWasLookedAt() {
        // The update came without a restart: 2.20.2 wrote these for a prop in a loaded chunk, and nobody opens it. Its pack
        // is not even installed any more.
        ItemStack[] slots = items(10, 9_000).toArray(new ItemStack[27]);
        data.values.put(ITEMS, LuaPropTable.serializeInventory(inventory(Inventory.class, slots)));
        data.values.put(BOOK, LuaPropTable.serializeItem(new TestItem(Material.WRITTEN_BOOK, "story", 80_000)));
        data.values.put("freeminecraftmodels:fmm_lua_notes", "x".repeat(70_000));
        data.values.put("freeminecraftmodels:fmm_lua_mood", "happy");
        data.values.put("otherplugin:text", "y".repeat(64_000));
        data.values.put("freeminecraftmodels:prop", "closet_of_an_uninstalled_pack");
        new PropEntity.PropEntityEvents().onEntitiesLoadEvent(new EntitiesLoadEvent(proxy(Chunk.class,
                (proxy, method, args) -> null), List.of(stand)));
        data.saveAndLoad();
        assertEquals(names(items(10, 9_000)), stored());
        LuaPropTable.takeBook(player, stand);
        assertEquals(List.of("story"), names(Arrays.asList(carried)));
        assertEquals("x".repeat(70_000), LongText.read(data.container, new NamespacedKey("freeminecraftmodels", "fmm_lua_notes")));
        assertEquals("happy", data.values.get("freeminecraftmodels:fmm_lua_mood"));
        assertEquals("y".repeat(64_000), data.values.get("otherplugin:text"), "Not ours to move");
    }

    @Test
    void moreThanAPropCanHoldGoesBackToThePlayer() {
        List<ItemStack> items = items(6, 100);
        items.add(new TestItem(Material.BOOK, "huge", 2_500_000));
        items.add(new TestItem(Material.BOOK, "large", 1_500_000));
        store(items);
        assertEquals(List.of("huge"), names(Arrays.asList(carried)));
        assertTrue(said.toString().contains("1 item."), said.toString());
        data.saveAndLoad();
        List<String> kept = new ArrayList<>(names(items(6, 100)));
        kept.add("large");
        assertEquals(kept, stored());
    }

    @Test
    void aStorageMinecraftEmptiedCanBeUsedAgain() {
        data.values.put(ITEMS, "");
        store(items(2, 100));
        assertEquals(1, console.size(), console.toString());
        assertTrue(console.getFirst().contains("world 3,64,5"), console.toString());
        data.saveAndLoad();
        assertEquals(names(items(2, 100)), stored());
    }

    @Test
    void aBrokenPropDropsEverything() {
        store(items(10, 9_000));
        data.saveAndLoad();
        LuaPropTable.dropInventory(stand);
        assertEquals(names(items(10, 9_000)), names(dropped));
        assertTrue(data.values.isEmpty());
    }

    @Test
    void contentsThatCannotBeReadOutliveTheirProp() throws Exception {
        data.values.put(ITEMS, "notitems");
        data.values.put(BOOK, "notabook");
        LuaPropTable.dropInventory(stand);
        LuaPropTable.dropBook(stand);
        List<String> kept = new ArrayList<>();
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) kept.add(Files.readString(file));
        }
        kept.sort(null);
        assertEquals(List.of("notabook", "notitems"), kept);
        assertEquals(2, console.size(), console.toString());
    }

    @Test
    void aLongBookComesBackAndIsReadOnce() {
        carried[0] = new TestItem(Material.WRITTEN_BOOK, "story", 80_000);
        LuaPropTable.placeBook(player, stand);
        assertEquals(0, carried[0].getAmount());
        carried[0] = new TestItem(Material.WRITTEN_BOOK, "second", 10);
        LuaPropTable.placeBook(player, stand);
        assertEquals(1, carried[0].getAmount(), "One book has room");
        data.saveAndLoad();
        carried[0] = null;
        LuaPropTable.takeBook(player, stand);
        assertEquals(List.of("story"), names(Arrays.asList(carried)));
        assertTrue(data.values.isEmpty());
        LuaPropTable.takeBook(player, stand);
        assertEquals(List.of("story"), names(Arrays.asList(carried)));
    }

    @Test
    void aBookTooLongStaysInTheHand() {
        carried[0] = new TestItem(Material.WRITTEN_BOOK, "endless", 4_000_000);
        LuaPropTable.placeBook(player, stand);
        assertEquals(1, carried[0].getAmount());
        assertEquals(1, said.size());
        assertTrue(data.values.isEmpty());
    }

    @Test
    void aScriptsLongValueComesBackAndATooLongOneIsRefused() {
        assertTrue(LuaPropTable.setPersistentData(stand, "notes", "ä".repeat(50_000)));
        data.saveAndLoad();
        var key = new org.bukkit.NamespacedKey("freeminecraftmodels", "fmm_lua_notes");
        assertEquals("ä".repeat(50_000), LongText.read(data.container, key));
        assertFalse(LuaPropTable.setPersistentData(stand, "notes", "x".repeat(LongText.LONGEST + 1)));
        assertFalse(LuaPropTable.setPersistentData(stand, "notes", "x".repeat(LongText.LONGEST + 1)));
        assertEquals(1, console.size(), console.toString());
        assertEquals("ä".repeat(50_000), LongText.read(data.container, key));
        assertTrue(LuaPropTable.setPersistentData(stand, "notes", ""));
        assertEquals("", LongText.read(data.container, key));
        assertEquals(1, data.values.size());
    }

    private void store(List<ItemStack> items) {
        PropInventoryListener.openInventory(player, stand, 27, "Storage");
        for (int i = 0; i < 27; i++) open.setItem(i, i < items.size() ? items.get(i) : null);
        close();
    }

    private List<String> stored() {
        PropInventoryListener.openInventory(player, stand, 27, "Storage");
        List<String> names = names(Arrays.asList(open.getContents()));
        close();
        return names;
    }

    private void close() {
        new PropInventoryListener().onInventoryClose(new InventoryCloseEvent(view()));
    }

    private InventoryView view() {
        return proxy(InventoryView.class, (proxy, method, args) -> switch (method.getName()) {
            case "getTopInventory" -> open;
            case "getPlayer" -> player;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static List<ItemStack> items(int count, int loreLength) {
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < count; i++) items.add(new TestItem(Material.DIAMOND_SWORD, "item" + i, loreLength));
        return items;
    }

    private static List<String> names(List<ItemStack> items) {
        return items.stream().filter(item -> item != null && item.getAmount() > 0).map(item -> ((TestItem) item).name).toList();
    }

    private static <T extends Inventory> T inventory(Class<T> type, ItemStack[] slots) {
        return proxy(type, (proxy, method, args) -> switch (method.getName()) {
            case "getSize" -> slots.length;
            case "getItem" -> slots[(int) args[0]];
            case "getItemInMainHand" -> slots[0];
            case "setItem" -> {
                slots[(int) args[0]] = (ItemStack) args[1];
                yield null;
            }
            case "getContents" -> slots.clone();
            case "getViewers" -> List.of();
            case "addItem" -> {
                Map<Integer, ItemStack> overflow = new HashMap<>();
                ItemStack[] added = (ItemStack[]) args[0];
                for (int i = 0; i < added.length; i++) {
                    int free = 0;
                    while (free < slots.length && slots[free] != null) free++;
                    if (free < slots.length) slots[free] = added[i];
                    else overflow.put(i, added[i]);
                }
                yield overflow;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    /** An item that Java itself can write, as a real one needs a server. */
    private static final class TestItem extends ItemStack implements Serializable {
        private final String name, lore;
        private final Material type;
        private int amount = 1;

        TestItem(Material type, String name) {
            this(type, name, 0);
        }

        TestItem(Material type, String name, int loreLength) {
            this.type = type;
            this.name = name;
            // Nothing in it repeats, as in lore that a compressor would not shorten.
            StringBuilder text = new StringBuilder();
            java.util.Random random = new java.util.Random(name.hashCode());
            while (text.length() < loreLength) text.append((char) ('a' + random.nextInt(26)));
            lore = text.toString();
        }

        @Override
        public Material getType() {
            return type;
        }

        @Override
        public int getAmount() {
            return amount;
        }

        @Override
        public void setAmount(int amount) {
            this.amount = amount;
        }

        @Override
        public ItemStack clone() {
            TestItem clone = new TestItem(type, name, lore.length());
            clone.amount = amount;
            return clone;
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
