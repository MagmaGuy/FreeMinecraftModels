package com.magmaguy.freeminecraftmodels.customentity;

import com.google.gson.Gson;
import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.constants.OverridableWanderPriority;
import com.magmaguy.easyminecraftgoals.internal.*;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.customentity.core.RegisterModelEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a reload or server stop does with the mob under a model: the models go, and a mob another plugin handed over
 * stays as it was, which FmmReloadedEvent promises and EliteMobs' NPCs need.
 */
class DynamicEntityShutdownTest {
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField, adapterField;
    private Object previousServer, previousAdapter;
    private String modelId;

    @BeforeEach
    void loadModel() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "FreeMinecraftModels";
            case "isEnabled" -> true;
            default -> null;
        });
        PluginManager plugins = proxy(PluginManager.class, (proxy, method, args) ->
                method.getName().equals("getPlugins") ? new Plugin[0] : fallback(method.getReturnType()));
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "isPrimaryThread" -> true;
            case "getPluginManager" -> plugins;
            case "getOnlinePlayers" -> List.of();
            case "getLogger" -> Logger.getLogger("test");
            case "getBukkitVersion" -> "26.3-R0.1-SNAPSHOT";
            case "getUnsafe" -> proxy(UnsafeValues.class, (unsafe, lookup, keys) -> fallback(lookup.getReturnType()));
            // Binding a model looks up the scale attribute; the test mob has none.
            case "getRegistry" -> proxy(Registry.class, (registry, lookup, keys) ->
                    lookup.getName().startsWith("get")
                            ? proxy((Class<?>) args[0], (entry, call, ignored) -> fallback(call.getReturnType()))
                            : fallback(lookup.getReturnType()));
            default -> fallback(method.getReturnType());
        }));
        adapterField = NMSManager.class.getDeclaredField("adapter");
        adapterField.setAccessible(true);
        previousAdapter = adapterField.get(null);
        adapterField.set(null, new QuietAdapter());
        Path source = directory.resolve("shutdown_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 8, 0),
                        "children", List.of())))));
        modelId = new FileModelConverter(source.toFile()).getID();
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        stopModels();
        FileModelConverter.shutdown();
        adapterField.set(null, previousAdapter);
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    private static void stopModels() {
        ModeledEntity.shutdown();
        DynamicEntity.shutdown();
    }

    @Test
    void aMobAnotherPluginHandedOverStaysAndLooksLikeItselfAgain() {
        Mob mob = new Mob();
        DynamicEntity model = DynamicEntity.create(modelId, mob.entity);
        assertNotNull(model);
        assertFalse(mob.shown);
        assertTrue(mob.invisible);

        stopModels();

        assertTrue(model.isRemoved());
        assertFalse(mob.removed);
        assertTrue(mob.shown);
        assertFalse(mob.invisible);
        assertFalse(RegisterModelEntity.isModelEntity(mob.entity), "Left marked, players could not hit it");
        assertFalse(DynamicEntity.isDynamicEntity(mob.entity));
    }

    @Test
    void theOtherPluginCanDressTheSameMobAgain() {
        Mob mob = new Mob();
        DynamicEntity first = DynamicEntity.create(modelId, mob.entity);
        stopModels();
        DynamicEntity second = DynamicEntity.create(modelId, mob.entity);
        assertNotSame(first, second);
        assertFalse(mob.shown);
        stopModels();
        assertTrue(mob.shown, "A second reload leaves it as the first did");
    }

    @Test
    void aMobItsPluginHadHiddenStaysHidden() {
        Mob mob = new Mob();
        mob.shown = false;
        DynamicEntity.create(modelId, mob.entity);
        DynamicEntity.create(modelId, mob.entity);
        stopModels();
        assertFalse(mob.shown);
        assertFalse(mob.invisible, "Two models in a row still give back the look from before the first");
    }

    @Test
    void aMobSavedWhileItWoreAModelIsShown() {
        Mob mob = new Mob();
        mob.data.put(new NamespacedKey(MetadataHandler.PLUGIN, "DynamicEntity"), (byte) 0);
        mob.shown = false;
        mob.invisible = true;
        DynamicEntity.create(modelId, mob.entity);
        stopModels();
        assertTrue(mob.shown);
        assertFalse(mob.invisible);
    }

    @Test
    void aMobSpawnedOnlyForItsModelGoesWithIt() {
        Mob mob = new Mob();
        DynamicEntity.create(modelId, mob.entity).setBodyOwned(true);
        stopModels();
        assertTrue(mob.removed);
    }

    @Test
    void removingAModelStillRemovesItsMob() {
        Mob mob = new Mob();
        DynamicEntity.create(modelId, mob.entity).remove();
        assertTrue(mob.removed);
        assertEquals(Map.of(), DynamicEntity.getDynamicEntities());
    }

    private static final class Mob {
        final Map<NamespacedKey, Object> data = new HashMap<>();
        boolean shown = true, invisible, removed;
        final LivingEntity entity;

        Mob() {
            PersistentDataContainer container = proxy(PersistentDataContainer.class, (proxy, method, args) ->
                    switch (method.getName()) {
                        case "has" -> data.containsKey((NamespacedKey) args[0]);
                        case "get" -> data.get((NamespacedKey) args[0]);
                        case "set" -> data.put((NamespacedKey) args[0], args[2]);
                        case "remove" -> data.remove((NamespacedKey) args[0]);
                        default -> fallback(method.getReturnType());
                    });
            UUID id = UUID.randomUUID();
            entity = proxy(LivingEntity.class, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getLocation", "getEyeLocation" -> new Location(null, 1, 64, 1);
                case "getPersistentDataContainer" -> container;
                case "getPassengers" -> List.of();
                case "isValid" -> !removed;
                case "isVisibleByDefault" -> shown;
                case "setVisibleByDefault" -> {
                    shown = (boolean) args[0];
                    yield null;
                }
                case "isInvisible" -> invisible;
                case "setInvisible" -> {
                    invisible = (boolean) args[0];
                    yield null;
                }
                case "remove" -> {
                    removed = true;
                    yield null;
                }
                case "equals" -> proxy == args[0];
                case "hashCode" -> id.hashCode();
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

    /** Answers the body yaw. Nothing else native may run. */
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
