package com.magmaguy.freeminecraftmodels.customentity;

import com.google.gson.Gson;
import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.constants.OverridableWanderPriority;
import com.magmaguy.easyminecraftgoals.internal.*;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Evoker;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The clock looks for evoker attacks only on the models listed as on an evoker. Every loaded one must be listed, and
 * nothing may stay listed once it is gone or was never loaded.
 */
class EvokerModelIndexTest {
    @TempDir
    Path directory;
    private final List<EvokerFangs> fangs = new ArrayList<>();
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getEntitiesByClass" -> fangs;
        case "equals" -> proxy == args[0];
        case "hashCode" -> 1;
        default -> fallback(method.getReturnType());
    });
    private Plugin previousPlugin;
    private Field serverField, adapterField, runningField;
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
        runningField = ModeledEntitiesClock.class.getDeclaredField("running");
        runningField.setAccessible(true);
        runningField.set(null, true);
        Path source = directory.resolve("evoker_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "4.5", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 8, 0),
                        "children", List.of())),
                "animations", List.of(Map.of("name", "attack", "loop", "once", "length", 1, "override", false,
                        "animators", Map.of("bone-body", Map.of("name", "body", "type", "bone", "keyframes", List.of(
                                Map.of("channel", "rotation", "time", 0, "interpolation", "linear",
                                        "data_points", List.of(Map.of("x", 5, "y", 0, "z", 0)))))))))));
        modelId = new FileModelConverter(source.toFile()).getID();
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        ModeledEntity.shutdown();
        DynamicEntity.shutdown();
        FileModelConverter.shutdown();
        runningField.set(null, false);
        adapterField.set(null, previousAdapter);
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    private DynamicEntity modelOn(LivingEntity mob) {
        DynamicEntity model = new DynamicEntity(modelId, mob.getLocation());
        model.spawn(mob);
        return model;
    }

    @Test
    void onlyLoadedModelsOnEvokersAreListed() {
        DynamicEntity onEvoker = modelOn(mob(Evoker.class));
        DynamicEntity onZombie = modelOn(mob(Zombie.class));
        assertEquals(Set.of(onEvoker), ModeledEntity.getEvokerModels());
        onZombie.setUnderlyingEntity(mob(Evoker.class));
        assertEquals(Set.of(onEvoker, onZombie), ModeledEntity.getEvokerModels(), "Moved onto an evoker while loaded");
        onEvoker.remove();
        assertEquals(Set.of(onZombie), ModeledEntity.getEvokerModels());
        ModeledEntity.shutdown();
        assertTrue(ModeledEntity.getEvokerModels().isEmpty());
    }

    @Test
    void aModelThatNeverLoadsIsNeverListed() {
        DynamicEntity unspawned = new DynamicEntity(modelId, new Location(world, 1, 64, 1));
        unspawned.setUnderlyingEntity(mob(Evoker.class));
        DynamicEntity probe = new DynamicEntity(modelId, new Location(world, 1, 64, 1));
        probe.warmUpProbe = true;
        probe.spawn(mob(Evoker.class));
        DynamicEntity failing = new DynamicEntity(modelId, new Location(world, 1, 64, 1)) {
            @Override
            protected void onSpawnComplete() {
                throw new IllegalStateException("spawn hook");
            }
        };
        assertThrows(IllegalStateException.class, () -> failing.spawn(mob(Evoker.class)));
        assertTrue(ModeledEntity.getEvokerModels().isEmpty());
    }

    @Test
    void aRemovedModelIsNotListedAgain() {
        DynamicEntity model = modelOn(mob(Evoker.class));
        model.remove();
        model.setUnderlyingEntity(mob(Evoker.class));
        assertTrue(ModeledEntity.getEvokerModels().isEmpty());
    }

    @Test
    void anAttackEndsWithItsFangsAndWhenTheModelLeavesItsEvoker() throws Exception {
        LivingEntity evoker = mob(Evoker.class);
        DynamicEntity model = modelOn(evoker);
        tickEvokers();
        assertFalse(attacking(model));
        fangs.add(proxy(EvokerFangs.class, (proxy, method, args) -> switch (method.getName()) {
            case "getOwner" -> evoker;
            case "getLocation" -> new Location(world, 2, 64, 1);
            default -> fallback(method.getReturnType());
        }));
        tickEvokers();
        assertTrue(attacking(model));
        model.setUnderlyingEntity(mob(Zombie.class));
        tickEvokers();
        assertFalse(attacking(model), "Back on an evoker, its next attack must show");
        model.setUnderlyingEntity(evoker);
        tickEvokers();
        assertTrue(attacking(model));
        fangs.clear();
        tickEvokers();
        assertFalse(attacking(model));
    }

    private static void tickEvokers() throws Exception {
        Method tick = ModeledEntitiesClock.class.getDeclaredMethod("tickEvokerState");
        tick.setAccessible(true);
        tick.invoke(null);
    }

    private static boolean attacking(DynamicEntity model) throws Exception {
        Field attacking = DynamicEntity.class.getDeclaredField("isEvokerAttacking");
        attacking.setAccessible(true);
        return attacking.getBoolean(model);
    }

    private <T extends LivingEntity> T mob(Class<T> type) {
        UUID id = UUID.randomUUID();
        PersistentDataContainer data = proxy(PersistentDataContainer.class,
                (proxy, method, args) -> fallback(method.getReturnType()));
        return proxy(type, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getLocation", "getEyeLocation" -> new Location(world, 1, 64, 1);
            case "getWorld" -> world;
            case "getPersistentDataContainer" -> data;
            case "getPassengers" -> List.of();
            case "isValid", "isVisibleByDefault" -> true;
            case "equals" -> proxy == args[0];
            case "hashCode" -> id.hashCode();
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
