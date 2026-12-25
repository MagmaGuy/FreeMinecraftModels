package com.magmaguy.freeminecraftmodels.customentity;

import com.google.gson.Gson;
import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.constants.OverridableWanderPriority;
import com.magmaguy.easyminecraftgoals.internal.*;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which armor stands get a prop: not one the server refused, and every saved one, however its chunk was loaded. */
class PropStandTest {
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private Field adapterField;
    private Object previousAdapter;
    private String modelId;
    private Entity[] standing = {};
    private final Chunk chunk = proxy(Chunk.class, (proxy, method, args) ->
            method.getName().equals("getEntities") ? standing : fallback(method.getReturnType()));
    private final ArmorStand refused = proxy(ArmorStand.class, (proxy, method, args) -> switch (method.getName()) {
        case "getUniqueId" -> new UUID(0, 3);
        case "isDead" -> true;
        case "equals" -> proxy == args[0];
        case "hashCode" -> 3;
        default -> fallback(method.getReturnType());
    });
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getName" -> "world";
        case "getUID" -> new UUID(0, 1);
        case "getChunkAt" -> chunk;
        case "spawn" -> refused;
        case "equals" -> proxy == args[0];
        case "hashCode" -> 1;
        default -> fallback(method.getReturnType());
    });

    private final List<Runnable> nextTick = new ArrayList<>();
    private final BukkitScheduler scheduler = proxy(BukkitScheduler.class, (proxy, method, args) -> {
        if (method.getName().equals("runTask")) nextTick.add((Runnable) args[1]);
        return null;
    });

    private final PluginManager plugins = proxy(PluginManager.class, (proxy, method, args) ->
            method.getName().equals("getPlugins") ? new Plugin[0] : fallback(method.getReturnType()));

    @BeforeEach
    void loadModel() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "FreeMinecraftModels";
            case "isEnabled" -> true;
            default -> null;
        });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "isPrimaryThread" -> true;
            case "getScheduler" -> scheduler;
            case "getPluginManager" -> plugins;
            case "getLogger" -> java.util.logging.Logger.getLogger("test");
            case "getRegistry" -> proxy(Registry.class, (registry, lookup, keys) -> lookup.getName().startsWith("get")
                    ? proxy((Class<?>) args[0], (entry, call, ignored) -> fallback(call.getReturnType()))
                    : fallback(lookup.getReturnType()));
            case "getUnsafe" -> proxy(UnsafeValues.class, (unsafe, lookup, keys) -> fallback(lookup.getReturnType()));
            default -> fallback(method.getReturnType());
        }));
        adapterField = NMSManager.class.getDeclaredField("adapter");
        adapterField.setAccessible(true);
        previousAdapter = adapterField.get(null);
        adapterField.set(null, new QuietAdapter());
        Path source = directory.resolve("prop_stand_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 8, 0),
                        "children", List.of())))));
        modelId = new FileModelConverter(source.toFile()).getID();
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        for (PropEntity prop : PropEntity.getPropEntities().values()) prop.remove(false);
        FileModelConverter.shutdown();
        adapterField.set(null, previousAdapter);
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void savedPropsComeBackInAChunkWhoseStandsAreNotValidYet() {
        // Spigot, when a plugin reads the entities of a chunk that is still loading.
        SavedStand first = new SavedStand(11, 1, false, true), second = new SavedStand(12, 5, false, true);
        load(first, second);
        assertEquals(Set.of(first.entity, second.entity), standsWithAProp());
        assertEquals(2, nextTick.size(), "Their scripts wait until the chunk has loaded");
        load(first, second);
        assertEquals(2, ModeledEntity.getLoadedModeledEntities().size(), "A second look at the chunk adds nothing");
    }

    @Test
    void aSecondStandOnTheSameBlockGoesAlsoWhenItIsNotValidYet() {
        SavedStand first = new SavedStand(21, 1, false, true), copy = new SavedStand(22, 1, false, true);
        load(first, copy);
        assertEquals(1, standsWithAProp().size());
        assertTrue(first.removed ^ copy.removed, "One stand of the two is left");
    }

    @Test
    void savedPropsComeBackAlsoWhereStandsAreInTheWorldNoSoonerThanValid() {
        // Spigot 1.21.4 and 1.21.5 say both only once the chunk is tracked.
        SavedStand first = new SavedStand(61, 1, false, false), copy = new SavedStand(62, 1, false, false),
                second = new SavedStand(63, 5, false, false);
        load(first, copy, second);
        assertEquals(2, standsWithAProp().size());
        assertTrue(first.removed ^ copy.removed, "One stand of the two is left");
        assertEquals(2, nextTick.size(), "Their scripts wait until the chunk has loaded");
        SavedStand kept = first.removed ? copy : first;
        chunkOf(kept, second);
        assertSame(kept.entity, PropEntity.spawnPropEntity(modelId, new Location(world, 1, 64, 1)).getUnderlyingEntity());
        load(kept, second);
        assertEquals(2, ModeledEntity.getLoadedModeledEntities().size(), "A second look at the chunk adds nothing");
    }

    @Test
    void aPluginThatLooksForItsPropTooEarlyIsHandedTheSavedOne() {
        SavedStand saved = new SavedStand(51, 1, false, true);
        load(saved);
        PropEntity prop = PropEntity.spawnPropEntity(modelId, new Location(chunkOf(saved), 1, 64, 1));
        assertSame(saved.entity, prop.getUnderlyingEntity(), "Not a second one on top");
        saved.valid = true;
        assertNull(PropEntity.spawnPropEntity(modelId, new Location(world, 1, 64, 1)), "In a loaded chunk it is refused");
        assertEquals(1, ModeledEntity.getLoadedModeledEntities().size());
    }

    @Test
    void scriptsOfAValidStandStartAtOnce() {
        load(new SavedStand(31, 1, true, true));
        assertEquals(1, standsWithAProp().size());
        assertTrue(nextTick.isEmpty());
    }

    @Test
    void aStandThatIsOnlyBeingSpawnedGetsNoProp() {
        SavedStand spawning = new SavedStand(41, 1, false, false);
        assertNull(PropEntity.respawnPropEntityFromArmorStand(modelId, spawning.entity),
                "Another plugin may still refuse it");
        assertTrue(ModeledEntity.getLoadedModeledEntities().isEmpty());
        assertFalse(spawning.removed);
    }

    private void load(SavedStand... stands) {
        new PropEntity.PropEntityEvents().onEntitiesLoadEvent(new EntitiesLoadEvent(chunk,
                Arrays.stream(stands).map(stand -> (Entity) stand.entity).toList()));
    }

    private static Set<Entity> standsWithAProp() {
        return PropEntity.getPropEntities().values().stream().map(PropEntity::getUnderlyingEntity).collect(Collectors.toSet());
    }

    /** The world with these stands in its chunk. */
    private World chunkOf(SavedStand... stands) {
        standing = Arrays.stream(stands).filter(stand -> !stand.removed).map(stand -> stand.entity).toArray(Entity[]::new);
        return world;
    }

    /** An armor stand of a prop as the server hands it out. */
    private final class SavedStand {
        private boolean removed;
        private boolean valid;
        private final ArmorStand entity;

        private SavedStand(int id, int x, boolean valid, boolean inWorld) {
            this.valid = valid;
            PersistentDataContainer data = proxy(PersistentDataContainer.class, (proxy, method, args) -> switch (method.getName()) {
                case "has" -> args[0].equals(PropEntity.propNamespacedKey);
                case "get" -> args[0].equals(PropEntity.propNamespacedKey) ? modelId : null;
                case "getKeys" -> Set.of(PropEntity.propNamespacedKey);
                default -> fallback(method.getReturnType());
            });
            entity = proxy(ArmorStand.class, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> new UUID(0, id);
                case "getLocation" -> new Location(world, x, 64, 1);
                case "getWorld" -> world;
                case "getPersistentDataContainer" -> data;
                case "isValid" -> this.valid && !removed;
                case "isInWorld" -> inWorld;
                case "isDead" -> removed;
                case "remove" -> {
                    removed = true;
                    yield null;
                }
                case "equals" -> proxy == args[0];
                case "hashCode" -> id;
                default -> fallback(method.getReturnType());
            });
        }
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

    private static final class QuietAdapter extends NMSAdapter {
        @Override public float getBodyRotation(Entity entity) { return 0F; }
        @Override public void damageWithoutCooldown(LivingEntity target, double amount, Entity source) { throw new AssertionError(); }
        @Override public boolean move(LivingEntity entity, double speed, Location target) { throw new AssertionError(); }
        @Override public AbstractWanderBackToPoint wanderBackToPoint(LivingEntity entity, Location target, double distance,
                int ticks, OverridableWanderPriority priority) { throw new AssertionError(); }
        @Override public boolean setCustomHitbox(Entity entity, float width, float height, boolean fixed) { throw new AssertionError(); }
        @Override public PacketModelEntity createPacketArmorStandEntity(Location location) { throw new AssertionError(); }
        @Override public PacketModelEntity createPacketDisplayEntity(Location location) { throw new AssertionError(); }
        @Override public void doNotMove(LivingEntity entity) { throw new AssertionError(); }
        @Override public void setBlockInNativeDataPalette(World world, int x, int y, int z, BlockData data, boolean physics) { throw new AssertionError(); }
        @Override public AbstractPacketBundle createPacketBundle() { throw new AssertionError(); }
        @Override public FakeText createFakeText(Location location, FakeTextSettings settings) { throw new AssertionError(); }
    }
}
