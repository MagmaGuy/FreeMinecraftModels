package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.customentity.DynamicEntity;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** rain_bloom swells a pet from the size it spawned at, and leaves the lift of a rideable pet's saddle alone. */
class PetSwellTest {
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private double base;

    @BeforeEach
    void installServer() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) ->
                method.getName().equals("getName") ? "FreeMinecraftModels" : fallback(method.getReturnType()));
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLogger" -> Logger.getLogger("test");
            case "getUnsafe" -> proxy(UnsafeValues.class, (unsafe, lookup, keys) -> fallback(lookup.getReturnType()));
            case "getRegistry" -> proxy(Registry.class, (registry, lookup, keys) -> lookup.getName().startsWith("get")
                    ? proxy((Class<?>) args[0], (entry, call, ignored) -> fallback(call.getReturnType()))
                    : fallback(lookup.getReturnType()));
            default -> fallback(method.getReturnType());
        }));
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void aPetSwellsFromTheSizeItsStatsGaveItAndShrinksBackToIt() throws Exception {
        base = 1.12;
        PetLuaTable pet = pet(1);
        swell(pet, 1.25);
        assertEquals(1.4, base, 1e-9);
        swell(pet, 1);
        assertEquals(1.12, base, 1e-9);
    }

    @Test
    void theSaddleLiftStaysOnTop() throws Exception {
        base = 2.4;
        PetLuaTable pet = pet(2);
        swell(pet, 1);
        assertEquals(2.4, base, 1e-9);
        swell(pet, 1.25);
        assertEquals(3, base, 1e-9);
    }

    /** A pet whose body's scale is its own size times this saddle lift. */
    private PetLuaTable pet(double lift) throws Exception {
        AttributeInstance scale = proxy(AttributeInstance.class, (proxy, method, args) -> switch (method.getName()) {
            case "getBaseValue", "getValue" -> base;
            case "setBaseValue" -> {
                base = (double) args[0];
                yield null;
            }
            default -> fallback(method.getReturnType());
        });
        PetControl control = new PetControl(null, null, null, "em_pet_jellyfish", false, null);
        set(control, PetControl.class, "body", proxy(LivingEntity.class, (proxy, method, args) ->
                method.getName().equals("getAttribute") ? scale : fallback(method.getReturnType())));
        set(control, PetControl.class, "modeled", new DynamicEntity("swell_probe", new Location(null, 0, 64, 0)) {
            @Override public double currentScale() { return base / lift; }
        });
        // Building the whole table needs a species, which needs a server's registries.
        Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        PetLuaTable pet = (PetLuaTable) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(PetLuaTable.class);
        set(pet, PetLuaTable.class, "control", control);
        set(pet, PetLuaTable.class, "scale", Double.NaN);
        return pet;
    }

    /** The whole way at once. */
    private static void swell(PetLuaTable pet, double target) throws Exception {
        Method method = PetLuaTable.class.getDeclaredMethod("scaleToward", double.class, double.class, int.class, int.class);
        method.setAccessible(true);
        method.invoke(pet, target, 1.25, 60, 60);
    }

    private static void set(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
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
