package com.magmaguy.freeminecraftmodels.customentity;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.LuaPropTable;
import com.magmaguy.magmacore.location.LocationQueryRegistry;
import com.magmaguy.magmacore.location.RegionProtectionProvider;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaTable;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Who can break a prop by punching it, what becomes of the items it holds, and on which thread it goes. */
class PropProtectionTest {
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private String modelId;
    private final List<Runnable> scheduled = new ArrayList<>();
    private final RegionProtectionProvider claim = new RegionProtectionProvider() {
        @Override public boolean isProtected(Location location) { return true; }
        @Override public boolean canBuild(Player player, Location location) { return player.getName().equals("owner"); }
        @Override public String providerName() { return "test claim"; }
    };
    private final List<ItemStack> dropped = new ArrayList<>();
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "equals" -> proxy == args[0];
        case "hashCode" -> 1;
        case "dropItemNaturally" -> {
            dropped.add((ItemStack) args[1]);
            yield null;
        }
        default -> fallback(method.getReturnType());
    });
    private Player online;
    private boolean primaryThread = true;
    private boolean standRemoved;

    @BeforeEach
    void loadModel() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "FreeMinecraftModels";
            case "isEnabled" -> true;
            default -> null;
        });
        PluginManager plugins = proxy(PluginManager.class, (proxy, method, args) -> fallback(method.getReturnType()));
        ServicesManager services = proxy(ServicesManager.class, (proxy, method, args) ->
                method.getName().equals("getRegistrations") ? List.of() : fallback(method.getReturnType()));
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (proxy, method, args) -> {
            if (method.getName().equals("runTask")) scheduled.add((Runnable) args[1]);
            return fallback(method.getReturnType());
        });
        UnsafeValues unsafe = proxy(UnsafeValues.class, (proxy, method, args) -> switch (method.getName()) {
            case "getMaterial" -> Material.getMaterial((String) args[0]);
            default -> fallback(method.getReturnType());
        });
        ItemFactory items = proxy(ItemFactory.class, (proxy, method, args) ->
                method.getName().equals("equals") ? true : fallback(method.getReturnType()));
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "isPrimaryThread" -> primaryThread;
            case "getPluginManager" -> plugins;
            case "getServicesManager" -> services;
            case "getScheduler" -> scheduler;
            case "getPlayer" -> online;
            case "getUnsafe" -> unsafe;
            case "getItemFactory" -> items;
            case "getLogger" -> java.util.logging.Logger.getLogger("test");
            default -> fallback(method.getReturnType());
        }));
        Path source = directory.resolve("prop_protection_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 8, 0),
                        "children", List.of())))));
        modelId = new FileModelConverter(source.toFile()).getID();
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        LocationQueryRegistry.shutdown();
        ItemScriptManager.shutdown();
        FileModelConverter.shutdown();
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void aStrangerCannotPunchAPropApartInsideAClaim() throws Exception {
        LocationQueryRegistry.registerProtectionProvider(claim);
        PropEntity prop = prop();
        for (int punch = 0; punch < 5; punch++) punch(prop, player("stranger", false, false));
        assertEquals(3, prop.getDamageableComponent().getInternalHealth());
        assertFalse(prop.isRemoved());
    }

    @Test
    void whoeverMayBuildThereStillBreaksItWithThreePunches() throws Exception {
        LocationQueryRegistry.registerProtectionProvider(claim);
        for (Player allowed : List.of(player("owner", false, false), player("admin", true, false),
                player("bypass", false, true))) {
            PropEntity prop = prop();
            punch(prop, allowed);
            punch(prop, allowed);
            assertFalse(prop.isRemoved(), allowed.getName());
            punch(prop, allowed);
            assertTrue(prop.isRemoved(), allowed.getName());
        }
    }

    @Test
    void anyoneBreaksAPropWhereNothingIsProtected() throws Exception {
        PropEntity prop = prop();
        for (int punch = 0; punch < 3; punch++) punch(prop, player("stranger", false, false));
        assertTrue(prop.isRemoved());
        assertFalse(standRemoved, "The stand goes a tick later, after the scripts' own drops");
        runScheduled();
        assertTrue(standRemoved);
    }

    @Test
    void nobodyBreaksADungeonProp() throws Exception {
        LocationQueryRegistry.registerDungeonLocator(location -> true);
        PropEntity prop = prop();
        for (int punch = 0; punch < 3; punch++) punch(prop, player("owner", false, false));
        assertFalse(prop.isRemoved());
    }

    @Test
    void nobodyBreaksAPropWhoseSettingsCouldNotBeRead() throws Exception {
        Path settings = directory.resolve("prop_protection_probe.yml");
        Files.writeString(settings, "isEnabled: true\n\tscripts: [invulnerable.lua]\n");
        ItemScriptManager.activateCandidate(ItemScriptManager.prepareStartupCatalog(directory.toFile()));
        PropEntity prop = prop();
        for (int punch = 0; punch < 3; punch++) punch(prop, player("admin", true, false));
        assertFalse(prop.isRemoved(), "Its script may be the one that protects it");

        Files.writeString(settings, "isEnabled: true\n");
        ItemScriptManager.activateCandidate(ItemScriptManager.prepareStartupCatalog(directory.toFile()));
        for (int punch = 0; punch < 3; punch++) punch(prop, player("stranger", false, false));
        assertTrue(prop.isRemoved());
    }

    @Test
    void aPropThatFinishesDyingOffThreadGoesOnThePrimaryThread() throws Exception {
        PropEntity prop = prop();
        primaryThread = false;
        prop.remove();
        assertFalse(prop.isRemoved(), "on_destroy touches the world, so the model clock may not run it");
        primaryThread = true;
        runScheduled();
        assertTrue(prop.isRemoved());
    }

    @Test
    void aStackOfBooksPlacedAndTakenBackStaysTheSameNumberOfBooks() throws Exception {
        PropEntity prop = prop();
        ItemStack held = new ItemStack(Material.WRITTEN_BOOK, 16);
        Reader reader = new Reader(held, 36);
        callProp(prop, "place_book", reader);
        assertEquals(15, held.getAmount());
        callProp(prop, "take_book", reader);
        assertEquals(1, reader.received.stream().mapToInt(ItemStack::getAmount).sum());
        assertFalse(LuaPropTable.build(prop).get("has_book").call(LuaPropTable.build(prop)).toboolean());
    }

    @Test
    void aBookTakenWithAFullInventoryDropsAtThePlayersFeet() throws Exception {
        PropEntity prop = prop();
        Reader reader = new Reader(new ItemStack(Material.WRITTEN_BOOK, 1), 0);
        callProp(prop, "place_book", reader);
        callProp(prop, "take_book", reader);
        assertTrue(reader.received.isEmpty());
        assertEquals(List.of(Material.WRITTEN_BOOK), dropped.stream().map(ItemStack::getType).toList());
    }

    @Test
    void aBrokenPropWhoseScriptIsGoneDropsWhatItHolds() throws Exception {
        PropEntity prop = prop();
        callProp(prop, "place_book", new Reader(new ItemStack(Material.WRITTEN_BOOK, 3), 36));
        for (int punch = 0; punch < 3; punch++) punch(prop, player("stranger", false, false));
        runScheduled();
        assertTrue(standRemoved);
        assertEquals(1, dropped.stream().mapToInt(ItemStack::getAmount).sum());
    }

    /** A player holding a stack, with this many free slots. */
    private final class Reader {
        final List<ItemStack> received = new ArrayList<>();
        final Player player;

        Reader(ItemStack held, int freeSlots) {
            PlayerInventory inventory = proxy(PlayerInventory.class, (proxy, method, args) -> switch (method.getName()) {
                case "getItemInMainHand" -> held;
                case "addItem" -> {
                    HashMap<Integer, ItemStack> overflow = new HashMap<>();
                    for (ItemStack item : (ItemStack[]) args[0]) {
                        if (received.size() < freeSlots) received.add(item);
                        else overflow.put(overflow.size(), item);
                    }
                    yield overflow;
                }
                default -> fallback(method.getReturnType());
            });
            player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> new UUID(0, 7);
                case "getInventory" -> inventory;
                case "getWorld" -> world;
                case "getLocation" -> new Location(world, 1, 64, 1);
                default -> fallback(method.getReturnType());
            });
        }
    }

    private void callProp(PropEntity prop, String method, Reader reader) {
        online = reader.player;
        LuaTable table = LuaPropTable.build(prop);
        LuaTable player = new LuaTable();
        player.set("uuid", reader.player.getUniqueId().toString());
        assertTrue(table.get(method).call(table, player).toboolean());
        runScheduled();
    }

    private void runScheduled() {
        List<Runnable> due = List.copyOf(scheduled);
        scheduled.clear();
        due.forEach(Runnable::run);
    }

    private static void punch(PropEntity prop, Player player) {
        prop.getInteractionComponent().handleLeftClickEvent(player);
    }

    private PropEntity prop() throws Exception {
        Location at = new Location(world, 10, 64, 20);
        PropEntity prop = new PropEntity(modelId, at);
        Map<NamespacedKey, Object> data = new HashMap<>();
        PersistentDataContainer container = proxy(PersistentDataContainer.class, (proxy, method, args) ->
                switch (method.getName()) {
                    case "has" -> data.containsKey((NamespacedKey) args[0]);
                    case "get" -> data.get((NamespacedKey) args[0]);
                    case "set" -> data.put((NamespacedKey) args[0], args[2]);
                    case "remove" -> data.remove((NamespacedKey) args[0]);
                    default -> fallback(method.getReturnType());
                });
        UUID id = UUID.randomUUID();
        prop.underlyingEntity = proxy(ArmorStand.class, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getLocation" -> at.clone();
            case "getWorld" -> world;
            case "getType" -> EntityType.ARMOR_STAND;
            case "getPersistentDataContainer" -> container;
            case "isValid" -> !standRemoved;
            case "remove" -> {
                standRemoved = true;
                yield null;
            }
            case "equals" -> proxy == args[0];
            case "hashCode" -> id.hashCode();
            default -> fallback(method.getReturnType());
        });
        // Past the moment after placement in which a prop ignores clicks.
        Field spawned = PropEntity.class.getDeclaredField("spawnTimeMillis");
        spawned.setAccessible(true);
        spawned.setLong(prop, 0L);
        return prop;
    }

    private static Player player(String name, boolean op, boolean bypass) {
        return proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> name;
            case "getUniqueId" -> new UUID(0, name.hashCode());
            case "isOp" -> op;
            case "hasPermission" -> bypass && args[0].equals("freeminecraftmodels.bypassregionprotection");
            default -> fallback(method.getReturnType());
        });
    }

    private static Object fallback(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0F;
        if (type == double.class) return 0D;
        return null;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
